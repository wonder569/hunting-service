package com.rfkj.huntingnode.runtime.groovy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;
import org.springframework.ai.mcp.modern.McpModernToolUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Groovy Tool 动态注册管理：把数据库同步来的脚本编译到 {@link GroovyCore}，
 * 并同步注册/移除到 MODERN MCP Server 的工具仓库，使 tools/list 与调用实时生效。
 *
 * <p>脚本 id -> 工具名映射用于在脚本改名或删除时移除旧工具；编译失败时保留旧版本。</p>
 *
 * <p>调用出口不走 {@code McpModernToolUtils} 的默认 handler：那条通道只能产出 TextContent，
 * 脚本返回的产物会被压成 JSON 文本。这里按脚本定义的 inputSchema 直接构造现代 Tool，
 * handler 使用 {@link GroovyToolResults}，把产物拆成 resource_link / 内联资源内容。</p>
 *
 * <p>节点本地产物资源模板由 {@code ArtifactResourceConfiguration} 声明为
 * {@code SyncResourceTemplateRegistration} Bean，由自动配置收集到资源仓库。</p>
 */
@Component
public class GroovyToolManager {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolManager.class);

    private final GroovyCore groovyCore;
    private final InMemorySyncToolRepository toolRepository;
    private final GroovyToolDispatcher toolDispatcher;
    private final ObjectMapper mapper = new ObjectMapper();
    /** 轮询共用一个 HttpClient，避免每 30 秒新建连接池与选择器线程；配置注入完成后再构建。 */
    private HttpClient httpClient;

    /** scriptId -> 当前注册的工具名 */
    private final Map<String, String> scriptTools = new ConcurrentHashMap<>();
    private record ScriptRevision(String md5, String title) {}

    private final Map<String, ScriptRevision> scriptRevisions = new HashMap<>();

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

    public GroovyToolManager(GroovyCore groovyCore, InMemorySyncToolRepository toolRepository) {
        this.groovyCore = groovyCore;
        this.toolRepository = toolRepository;
        this.toolDispatcher = new GroovyToolDispatcher(toolRepository);
    }

    @PostConstruct
    void init() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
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

    /** 定时兜底拉取，跳过正文和标题均未变化的脚本。 */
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
        ScriptRevision revision = new ScriptRevision(script.md5(), script.title());
        if (script.md5() != null && revision.equals(scriptRevisions.get(id))) {
            return;
        }
        // 编译失败直接抛出，旧工具与旧映射保持不变
        String newName = groovyCore.compileAndRegister(script.scriptContent());
        String oldName = scriptTools.put(id, newName);
        if (oldName != null && !oldName.equals(newName) && !scriptTools.containsValue(oldName)) {
            groovyCore.remove(oldName);
            removeMcpTool(oldName);
        }
        registerTool(newName, script.title());
        scriptRevisions.put(id, revision);
        log.info("Groovy 工具已注册/更新 scriptId={}, name={}", script.id(), newName);
    }

    public synchronized void removeScript(Integer scriptId) {
        if (scriptId == null) return;
        removeScriptInternal(String.valueOf(scriptId));
    }

    private void removeScriptInternal(String id) {
        String name = scriptTools.remove(id);
        scriptRevisions.remove(id);
        if (name == null || scriptTools.containsValue(name)) return;
        groovyCore.remove(name);
        removeMcpTool(name);
        log.info("Groovy 工具已移除 scriptId={}, name={}", id, name);
    }

    private void registerTool(String toolName, String title) {
        GroovyCore.CompiledTool compiled = groovyCore.requireTool(toolName);
        // 直接按脚本顶层定义构造现代 Tool，handler 自己接管，否则产物只能被序列化成 JSON 文本。
        McpSchema.Tool tool = McpSchema.Tool.builder(compiled.name, compiled.inputSchema)
                .title(title)
                .description(compiled.description == null ? "" : compiled.description)
                .build();
        McpSyncTool syncTool = McpSyncTool.of(tool,
                (ctx, request) -> McpSyncResponse.result(invokeTool(compiled, ctx, request)));
        // 同名工具重复添加时先移除，实现热替换；仓库会向订阅客户端广播 tools/list_changed。
        toolRepository.remove(toolName);
        toolRepository.add(syncTool);
    }

    /**
     * 执行脚本并拆出混合内容。异常一律转成 isError 结果，
     * 与 MCP 工具错误语义一致：不让单个工具失败掀翻整个 MCP 请求。
     */
    private McpSchema.CallToolResult invokeTool(GroovyCore.CompiledTool compiled, McpRequestContext ctx,
                                                McpSchema.CallToolRequest request) {
        String toolName = compiled.name;
        try (var tools = toolDispatcher.open(toolName, ctx)) {
            com.rfkj.huntingnode.tasks.execution.TaskExecution task =
                    com.rfkj.huntingnode.tasks.execution.TaskExecution.current();
            if (task != null) {
                task.checkCancelled();
            }
            Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
            Map<String, Object> context = new HashMap<>();
            if (ctx != null) {
                context.put(McpModernToolUtils.TOOL_CONTEXT_MCP_REQUEST_CONTEXT_KEY, ctx);
            }
            if (task != null) {
                context.put("task", task);
            }
            context.put("tools", tools);
            Object result = groovyCore.invoke(compiled, arguments, context);
            if (task != null) task.checkCancelled();
            return GroovyToolResults.toCallToolResult(result, toolName);
        } catch (io.modelcontextprotocol.modern.McpException | java.util.concurrent.CancellationException e) {
            throw e;
        } catch (Exception e) {
            return GroovyToolResults.errorResult(e, toolName);
        }
    }

    private void removeMcpTool(String toolName) {
        toolRepository.remove(toolName);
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
