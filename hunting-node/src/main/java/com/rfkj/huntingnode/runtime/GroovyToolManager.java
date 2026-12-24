package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * 并同步注册/移除到 MCP Server，使 tools/list 与调用实时生效。
 *
 * <p>脚本 id -> 工具名映射用于在脚本改名或删除时移除旧工具；编译失败时保留旧版本。</p>
 */
@Component
public class GroovyToolManager {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolManager.class);

    private final GroovyCore groovyCore;
    private final McpStatelessSyncServer mcpServer;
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

    public GroovyToolManager(GroovyCore groovyCore, McpStatelessSyncServer mcpServer) {
        this.groovyCore = groovyCore;
        this.mcpServer = mcpServer;
    }

    @PostConstruct
    void initHttpClient() {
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
        var spec = McpToolUtils.toStatelessSyncToolSpecification(callback, MimeTypeUtils.APPLICATION_JSON);
        // 同名工具重复添加时先移除，实现热替换
        removeMcpTool(toolName);
        mcpServer.addTool(spec);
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
