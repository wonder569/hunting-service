package com.rfkj.huntingnode.controller;

import com.rfkj.huntingnode.runtime.ToolsManage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Groovy 脚本热更新 Webhook 端点。 */
@RestController
@RequestMapping("${hunting.tools.webhook.path:/internal/tools/webhook}")
@ConditionalOnProperty(prefix = "hunting.tools.webhook", name = "enabled", havingValue = "true")
public class GroovyToolWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolWebhookController.class);

    private final byte[] expectedToken;
    private final ToolsManage toolsManage;

    public GroovyToolWebhookController(@Value("${hunting.tools.webhook.token:}") String token,
                                       ToolsManage toolsManage) {
        this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
        this.toolsManage = toolsManage;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> onWebhook(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token,
            @RequestBody(required = false) WebhookRequest request) {
        if (!authorized(token)) {
            log.warn("Webhook 鉴权失败");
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
                    .body(Map.of("ok", false, "error", "tool update failed"));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("timestamp", System.currentTimeMillis());
        return ResponseEntity.ok(body);
    }

    private void apply(WebhookRequest request) {
        String action = request.action().trim().toLowerCase();
        // 只处理 sync  remove 两种方式
        log.info("Groovy <UNK> Webhook <UNK>: {}", action);
        if ("sync".equals(action)) {
            List<ToolsManage.ToolScript> scripts = request.scripts() == null
                    ? List.of()
                    : request.scripts().stream().map(WebhookScript::toToolScript).toList();
            toolsManage.sync(scripts);
        } else if ("remove".equals(action)) {
            toolsManage.remove(request.md5);
        } else {
            throw new IllegalArgumentException("同步参数错误");
        }
    }

    private boolean authorized(String token) {
        if (expectedToken.length == 0) {
            return true;
        }
        if (token == null) {
            return false;
        }
        return MessageDigest.isEqual(expectedToken, token.getBytes(StandardCharsets.UTF_8));
    }

    private record WebhookRequest(String action, Integer id, String title, String description, String md5,
                                  String version, String scriptContent, Long timestamp,
                                  List<WebhookScript> scripts) {
    }

    private record WebhookScript(Integer id, String title, String description, String md5, String version,
                                 String scriptContent) {
        private ToolsManage.ToolScript toToolScript() {
            return new ToolsManage.ToolScript(id, title, description, md5, version, scriptContent);
        }
    }
}
