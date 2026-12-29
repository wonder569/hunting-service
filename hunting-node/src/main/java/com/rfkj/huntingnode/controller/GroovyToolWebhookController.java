package com.rfkj.huntingnode.controller;

import com.rfkj.huntingnode.runtime.groovy.GroovyToolManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Groovy 脚本热更新 Webhook 端点：接收 hunting-server 推送的同步/更新/删除动作。 */
@RestController
@RequestMapping("${hunting.tools.webhook.path:/internal/tools/webhook}")
@ConditionalOnProperty(prefix = "hunting.tools.webhook", name = "enabled", havingValue = "true", matchIfMissing = true)
public class GroovyToolWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolWebhookController.class);

    private final byte[] expectedToken;
    private final GroovyToolManager toolManager;

    public GroovyToolWebhookController(@Value("${hunting.tools.webhook.token:}") String token,
                                       GroovyToolManager toolManager) {
        this.expectedToken = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
        this.toolManager = toolManager;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> onWebhook(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token,
            @RequestBody(required = false) WebhookRequest request) {
        if (!authorized(token)) {
            log.warn("Groovy 工具 Webhook 鉴权失败");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("ok", false, "error", "invalid token"));
        }
        if (request == null) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "request body is required"));
        }
        try {
            apply(request);
        } catch (IllegalArgumentException e) {
            log.warn("Groovy 工具 Webhook 参数错误: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Groovy 工具 Webhook 处理失败", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("ok", false, "error", e.getMessage() == null ? "tool update failed" : e.getMessage()));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("timestamp", System.currentTimeMillis());
        body.put("tools", toolManager.registeredTools());
        return ResponseEntity.ok(body);
    }

    private void apply(WebhookRequest request) {
        String action = request.action() == null ? "" : request.action().trim().toLowerCase();
        log.info("Groovy 工具 Webhook action={}, scriptId={}", action, request.id());
        if ("sync".equals(action)) {
            List<GroovyToolManager.ScriptData> scripts = new ArrayList<>();
            if (request.scripts() != null) {
                for (WebhookScript script : request.scripts()) {
                    if (script == null) continue;
                    scripts.add(new GroovyToolManager.ScriptData(script.id(), script.title(), script.description(),
                            script.md5(), script.version(), script.scriptContent()));
                }
            }
            toolManager.syncScripts(scripts);
        } else if ("upsert".equals(action)) {
            if (request.id() == null) {
                throw new IllegalArgumentException("upsert 缺少脚本 id");
            }
            toolManager.upsertScript(new GroovyToolManager.ScriptData(request.id(), request.title(),
                    request.description(), request.md5(), request.version(), request.scriptContent()));
        } else if ("remove".equals(action)) {
            if (request.id() == null) {
                throw new IllegalArgumentException("remove 缺少脚本 id");
            }
            toolManager.removeScript(request.id());
        } else {
            throw new IllegalArgumentException("不支持的 Webhook action: " + request.action());
        }
    }

    private boolean authorized(String token) {
        if (expectedToken.length == 0) return true;
        if (token == null) return false;
        return MessageDigest.isEqual(expectedToken, token.getBytes(StandardCharsets.UTF_8));
    }

    private record WebhookRequest(String action, Integer id, String title, String description, String md5,
                                  String version, String scriptContent, Long timestamp,
                                  List<WebhookScript> scripts) {
    }

    private record WebhookScript(Integer id, String title, String description, String md5, String version,
                                 String scriptContent) {
    }
}
