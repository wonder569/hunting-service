package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.config.GroovyToolSyncProperties;
import com.rfkj.huntingserver.dto.NodeToolSyncResult;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.event.GroovyScriptChangedEvent;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * 把数据库中的工具脚本同步到节点。
 *
 * <p>单脚本增删改/启停使用节点现有 Webhook；事务提交后由单线程队列依次通知所有节点。
 * 节点离线时推送失败只记录日志，管理端可稍后用“同步脚本到节点”做一次全量对账。
 * </p>
 */
@Service
public class GroovyToolSyncService {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolSyncService.class);

    private final EdgeNodeRepo nodes;
    private final GroovyScriptRepo scripts;
    private final GroovyToolSyncProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient;
    private final ExecutorService executor;

    public GroovyToolSyncService(EdgeNodeRepo nodes,
                                 GroovyScriptRepo scripts,
                                 GroovyToolSyncProperties properties) {
        this.nodes = nodes;
        this.scripts = scripts;
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(200, properties.getConnectTimeoutMs())))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "groovy-tool-sync");
            thread.setDaemon(true);
            return thread;
        });
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onScriptChanged(GroovyScriptChangedEvent event) {
        if (!properties.isEnabled() || event == null || event.id() == null) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    notifyAllNodes(event);
                } catch (Exception e) {
                    log.warn("工具脚本推送任务异常 scriptId={}: {}", event.id(), message(e));
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("工具同步线程已停止，忽略脚本变更: id={}", event.id());
        }
    }

    public NodeToolSyncResult syncAllToNode(Integer nodeId) {
        EdgeNode node = nodes.findById(nodeId)
                .orElseThrow(() -> ApiException.notFound("节点不存在，可能已被删除"));
        List<GroovyScript> active = scripts.findAll().stream()
                .filter(script -> "Y".equalsIgnoreCase(script.getActivated()))
                .toList();
        List<Map<String, Object>> payloadScripts = new ArrayList<>();
        for (GroovyScript script : active) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", script.getId());
            item.put("title", script.getTitle());
            item.put("description", script.getDescription());
            item.put("md5", script.getMd5());
            item.put("version", script.getVersion());
            item.put("scriptContent", script.getScriptContent());
            payloadScripts.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", "sync");
        body.put("scripts", payloadScripts);
        body.put("timestamp", System.currentTimeMillis());

        HttpResult result = send(node, body);
        String toolSuffix = result.toolCount() == null
                ? "" : "，节点当前注册 " + result.toolCount() + " 个工具";
        String message = result.success()
                ? "已同步 " + active.size() + " 个激活脚本" + toolSuffix
                : result.message();
        if (result.success()) {
            log.info("工具脚本全量同步成功 node={}, scripts={}, tools={}",
                    node.getNodeName(), active.size(), result.toolCount());
        } else {
            log.warn("工具脚本全量同步失败 node={}, reason={}", node.getNodeName(), result.message());
        }
        return new NodeToolSyncResult(nodeId, node.getNodeName(), result.success(),
                active.size(), result.toolCount(), message);
    }

    private void notifyAllNodes(GroovyScriptChangedEvent event) {
        boolean remove = GroovyScriptChangedEvent.REMOVE.equals(event.action())
                || !"Y".equalsIgnoreCase(event.activated());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", remove ? "remove" : "upsert");
        body.put("id", event.id());
        body.put("title", event.title());
        body.put("description", event.description());
        body.put("md5", event.md5());
        body.put("version", event.version());
        if (!remove) {
            body.put("scriptContent", event.scriptContent());
        }
        body.put("timestamp", System.currentTimeMillis());

        int success = 0;
        int failure = 0;
        for (EdgeNode node : nodes.findAll()) {
            HttpResult result = send(node, body);
            if (result.success()) {
                success++;
            } else {
                failure++;
                log.warn("工具脚本推送失败 node={}, scriptId={}, action={}, reason={}",
                        node.getNodeName(), event.id(), body.get("action"), result.message());
            }
        }
        if (failure > 0) {
            log.warn("工具脚本推送完成: scriptId={}, action={}, success={}, failed={}",
                    event.id(), body.get("action"), success, failure);
        } else {
            log.info("工具脚本推送完成: scriptId={}, action={}, nodes={}",
                    event.id(), body.get("action"), success);
        }
    }

    private HttpResult send(EdgeNode node, Map<String, Object> body) {
        try {
            URI uri = webhookUri(node);
            String json = mapper.writeValueAsString(body);
            String action = String.valueOf(body.get("action"));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(Math.max(200, properties.getReadTimeoutMs())))
                    .header("Content-Type", "application/json")
                    .header("X-Webhook-Token", properties.getToken() == null ? "" : properties.getToken())
                    .header("X-Webhook-Action", action)
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new HttpResult(false, null,
                        "节点 Webhook 返回 HTTP " + response.statusCode() + ": "
                                + limit(response.body(), 300));
            }
            Integer toolCount = null;
            try {
                JsonNode root = mapper.readTree(response.body());
                JsonNode tools = root.path("tools");
                if (tools.isArray()) {
                    toolCount = tools.size();
                }
                JsonNode ok = root.path("ok");
                if (ok.isBoolean() && !ok.asBoolean()) {
                    return new HttpResult(false, toolCount,
                            "节点返回失败: " + limit(root.path("error").asText(""), 300));
                }
            } catch (Exception ignored) {
                // Webhook 的响应体不是 JSON 不影响脚本已经同步；仅无法读取工具数量。
            }
            return new HttpResult(true, toolCount, "ok");
        } catch (Exception e) {
            return new HttpResult(false, null, message(e));
        }
    }

    private URI webhookUri(EdgeNode node) {
        String base = node.getNodeUrl() == null ? "" : node.getNodeUrl().trim();
        if (base.isEmpty()) {
            throw new IllegalArgumentException("节点未配置 URL");
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String path = properties.getPath() == null ? "" : properties.getPath().trim();
        if (path.isEmpty()) {
            path = "/internal/tools/webhook";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return URI.create(base + path);
    }

    private static String message(Throwable throwable) {
        Throwable current = throwable;
        while (current != null && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        if (current == null) {
            return "未知错误";
        }
        String text = current.getMessage();
        return text == null || text.isBlank() ? current.getClass().getSimpleName() : text;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record HttpResult(boolean success, Integer toolCount, String message) {
    }
}
