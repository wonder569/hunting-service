package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Groovy Tool 动态注册管理：把数据库同步来的脚本编译到 {@link GroovyCore}，
 * 并同步注册/移除到 MCP Server，使 tools/list 与调用实时生效。
 *
 * <p>脚本 id -> 工具名映射用于在脚本改名或删除时移除旧工具；编译失败时保留旧版本。</p>
 *
 * <p>调用出口不走 {@code McpToolUtils} 的默认 handler：那条通道只能产出 TextContent，
 * 脚本返回的产物会被压成 JSON 文本。这里只借用它生成的 Tool 定义，handler 换成
 * {@link GroovyToolResults}，把产物拆成 resource_link / 内联资源内容。</p>
 *
 * <p>同时注册节点本地产物资源模板 {@code hunting-artifact:///{fileName}}，
 * 供服务端在上传失败或需要就地取材时通过 resources/read 拉取原始字节。</p>
 */
@Component
public class GroovyToolManager {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolManager.class);

    /** 节点本地产物的 URI 模板，与 {@link ArtifactStore#localUri(String)} 生成的 URI 对应。 */
    private static final String ARTIFACT_URI_TEMPLATE = ArtifactStore.LOCAL_URI_SCHEME + ":///{fileName}";

    private final GroovyCore groovyCore;
    private final McpStatelessSyncServer mcpServer;
    private final ArtifactStore artifactStore;
    private final ObjectMapper mapper = new ObjectMapper();
    /** 轮询共用一个 HttpClient，避免每 30 秒新建连接池与选择器线程；配置注入完成后再构建。 */
    private HttpClient httpClient;

    /** scriptId -> 当前注册的工具名 */
    private final Map<String, String> scriptTools = new ConcurrentHashMap<>();
    /** scriptId -> md5，用于轮询时跳过未变更脚本 */
    private final Map<String, String> scriptMd5s = new ConcurrentHashMap<>();

    @Value("${hunting.tools.source.enabled:true}")
    private boolean pullEnabled = true;

    @Value("${hunting.tools.source.url:http://127.0.0.1:18080/internal/groovy-tools}")
    private String pullUrl = "http://127.0.0.1:18080/internal/groovy-tools";

    @Value("${hunting.tools.source.token:12345678}")
    private String pullToken = "12345678";

    @Value("${hunting.tools.source.connect-timeout-ms:2000}")
    private long connectTimeoutMs = 2000;

    @Value("${hunting.tools.source.read-timeout-ms:5000}")
    private long readTimeoutMs = 5000;

    @Value("${hunting.tools.poll.enabled:true}")
    private boolean pollEnabled = true;

    public GroovyToolManager(GroovyCore groovyCore, McpStatelessSyncServer mcpServer, ArtifactStore artifactStore) {
        this.groovyCore = groovyCore;
        this.mcpServer = mcpServer;
        this.artifactStore = artifactStore;
    }

    @PostConstruct
    void init() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        registerArtifactResourceTemplate();
    }

    @PreDestroy
    void closeHttpClient() {
        if (httpClient != null) {
            httpClient.close();
        }
    }

    /** 启动完成后从 hunting-server 拉取全部启用脚本。 */
    @EventListener(ApplicationReadyEvent.class)
    public void pullOnStartup() {
        if (!pullEnabled) {
            log.info("启动 Groovy 工具拉取已禁用");
            return;
        }
        try {
            int count = pull();
            log.info("启动拉取 Groovy 工具完成: {} 个脚本", count);
        } catch (Exception e) {
            log.warn("启动拉取 Groovy 工具失败: {}", describe(e));
        }
    }

    /** 定时兜底拉取，仅在脚本 md5 变化时重新编译注册。 */
    @org.springframework.scheduling.annotation.Scheduled(
            fixedDelayString = "${hunting.tools.poll.interval-ms:30000}",
            initialDelayString = "${hunting.tools.poll.interval-ms:30000}")
    public void scheduledPull() {
        if (!pollEnabled || !pullEnabled) {
            return;
        }
        try {
            pull();
        } catch (Exception e) {
            log.debug("轮询拉取 Groovy 工具失败: {}", describe(e));
        }
    }

    private int pull() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(pullUrl))
                .timeout(Duration.ofMillis(Math.max(100, readTimeoutMs)))
                .header("X-Webhook-Token", pullToken == null ? "" : pullToken)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("拉取脚本返回 HTTP " + response.statusCode());
        }
        JsonNode root = mapper.readTree(response.body());
        JsonNode scriptsNode = root.path("scripts");
        List<ScriptData> scripts = new ArrayList<>();
        if (scriptsNode.isArray()) {
            for (JsonNode node : scriptsNode) {
                scripts.add(new ScriptData(
                        node.path("id").isMissingNode() || node.path("id").isNull() ? null : node.path("id").asInt(),
                        text(node, "title"),
                        text(node, "description"),
                        text(node, "md5"),
                        text(node, "version"),
                        text(node, "scriptContent")));
            }
        }
        return syncScripts(scripts);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    /** 全量同步：注册/更新所有脚本，并移除本次清单中已不存在的脚本。 */
    public synchronized int syncScripts(List<ScriptData> scripts) {
        List<ScriptData> list = scripts == null ? List.of() : scripts;
        Set<String> activeIds = new HashSet<>();
        for (ScriptData script : list) {
            if (script == null || script.id() == null) continue;
            activeIds.add(String.valueOf(script.id()));
            upsertScript(script);
        }
        for (String id : new ArrayList<>(scriptTools.keySet())) {
            if (!activeIds.contains(id)) {
                removeScriptInternal(id);
            }
        }
        return list.size();
    }

    public synchronized void upsertScript(ScriptData script) {
        if (script == null || script.id() == null) {
            throw new IllegalArgumentException("脚本 id 不能为空");
        }
        if (script.scriptContent() == null || script.scriptContent().isBlank()) {
            throw new IllegalArgumentException("Groovy 脚本正文不能为空");
        }
        String id = String.valueOf(script.id());
        if (script.md5() != null && script.md5().equals(scriptMd5s.get(id))) {
            return;
        }
        // 编译失败直接抛出，旧工具与旧映射保持不变
        String newName = groovyCore.compileAndRegister(script.scriptContent());
        String oldName = scriptTools.put(id, newName);
        if (script.md5() != null) {
            scriptMd5s.put(id, script.md5());
        }
        if (oldName != null && !oldName.equals(newName) && !scriptTools.containsValue(oldName)) {
            groovyCore.remove(oldName);
            removeMcpTool(oldName);
        }
        registerTool(newName);
        log.info("Groovy 工具已注册/更新 scriptId={}, name={}", script.id(), newName);
    }

    public synchronized void removeScript(Integer scriptId) {
        if (scriptId == null) return;
        removeScriptInternal(String.valueOf(scriptId));
    }

    private void removeScriptInternal(String id) {
        String name = scriptTools.remove(id);
        scriptMd5s.remove(id);
        if (name == null || scriptTools.containsValue(name)) return;
        groovyCore.remove(name);
        removeMcpTool(name);
        log.info("Groovy 工具已移除 scriptId={}, name={}", id, name);
    }

    private void registerTool(String toolName) {
        GroovyToolCallback callback = new GroovyToolCallback(groovyCore, toolName);
        // 只借用 Spring AI 生成的 Tool 定义（name/description/规范化后的 inputSchema），
        // 调用 handler 自己接管，否则产物只能被序列化成 JSON 文本。
        McpSchema.Tool tool = McpToolUtils
                .toStatelessSyncToolSpecification(callback, MimeTypeUtils.APPLICATION_JSON)
                .tool();
        var spec = McpStatelessServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((ctx, request) -> invokeTool(callback, toolName, ctx, request))
                .build();
        // 同名工具重复添加时先移除，实现热替换
        removeMcpTool(toolName);
        mcpServer.addTool(spec);
    }

    /**
     * 执行脚本并拆出混合内容。异常一律转成 isError 结果，
     * 与 McpToolUtils 的语义一致：不让单个工具失败掀翻整个 MCP 请求。
     */
    private McpSchema.CallToolResult invokeTool(GroovyToolCallback callback, String toolName,
                                                McpTransportContext ctx, McpSchema.CallToolRequest request) {
        try {
            Map<String, Object> arguments = request.arguments();
            String input = arguments == null ? "{}" : mapper.writeValueAsString(arguments);
            // 保留 McpToolUtils 原有的 exchange 键，脚本里 context.exchange 的用法不变
            ToolContext toolContext = ctx == null
                    ? new ToolContext(Map.of())
                    : new ToolContext(Map.of(McpToolUtils.TOOL_CONTEXT_MCP_EXCHANGE_KEY, ctx));
            return GroovyToolResults.toCallToolResult(callback.callRaw(input, toolContext), toolName);
        } catch (Exception e) {
            return GroovyToolResults.errorResult(e, toolName);
        }
    }

    /**
     * 注册节点本地产物资源模板。STATELESS 协议下 resources/list 与 resources/read 都是普通请求响应，
     * 可以正常使用；只是没有 subscribe / listChanged 通知，客户端需要主动读取。
     */
    private void registerArtifactResourceTemplate() {
        McpSchema.ResourceTemplate template = McpSchema.ResourceTemplate
                .builder(ARTIFACT_URI_TEMPLATE, "hunting-node-artifact")
                .title("节点本地产物")
                .description("按内容寻址文件名读取节点本地缓存的截图/下载产物。"
                        + "工具返回的 uri 若是 http(s) 地址应优先直接访问，本模板用于上传失败时的兜底取件。")
                .build();
        var spec = new McpStatelessServerFeatures.SyncResourceTemplateSpecification(
                template, (ctx, request) -> readArtifact(request.uri()));
        try {
            mcpServer.addResourceTemplate(spec);
            log.info("已注册节点产物资源模板: {}", ARTIFACT_URI_TEMPLATE);
        } catch (RuntimeException e) {
            // resources 能力被配置关闭时只降级，不影响工具注册
            log.warn("注册节点产物资源模板失败: {}", describe(e));
        }
    }

    /** 读取本地产物原始字节，以 base64 blob 返回；URI 非法或文件缺失按资源不存在报错。 */
    private McpSchema.ReadResourceResult readArtifact(String uri) {
        String fileName = artifactStore.fileNameFromUri(uri);
        Path file = fileName == null ? null : artifactStore.resolve(fileName);
        if (file == null) {
            throw McpError.RESOURCE_NOT_FOUND.apply(uri);
        }
        try {
            long size = Files.size(file);
            if (size > artifactStore.maxBytes()) {
                throw new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS,
                        "产物超过单次读取上限: " + fileName + ", size=" + size));
            }
            String blob = Base64.getEncoder().encodeToString(Files.readAllBytes(file));
            return new McpSchema.ReadResourceResult(List.of(
                    McpSchema.BlobResourceContents.builder(uri, blob)
                            .mimeType(artifactStore.contentType(fileName))
                            .build()));
        } catch (McpError e) {
            throw e;
        } catch (Exception e) {
            throw new McpError(new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INTERNAL_ERROR,
                    "读取节点产物失败: " + fileName + ", " + describe(e)));
        }
    }

    private void removeMcpTool(String toolName) {
        boolean exists = mcpServer.listTools().stream().anyMatch(tool -> toolName.equals(tool.name()));
        if (exists) {
            mcpServer.removeTool(toolName);
        }
    }

    /** 当前节点已注册的脚本工具（供 Webhook 响应返回）。 */
    public List<Map<String, Object>> registeredTools() {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (GroovyCore.CompiledTool tool : groovyCore.getTools().values()) {
            Map<String, Object> item = new HashMap<>();
            item.put("name", tool.name);
            item.put("description", tool.description);
            tools.add(item);
        }
        return tools;
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    public record ScriptData(Integer id, String title, String description,
                             String md5, String version, String scriptContent) {
    }
}
