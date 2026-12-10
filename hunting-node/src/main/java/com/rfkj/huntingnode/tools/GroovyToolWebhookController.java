package com.rfkj.huntingnode.tools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groovy 脚本热更新 Webhook 端点。
 * Git / 配置中心在脚本变更后调用此端点，服务端重扫脚本目录并推送 MCP 工具变更。
 * 路径与 token 由 application.yml 配置。
 */
@RestController
@RequestMapping("${hunting.tools.webhook.path:/internal/tools/webhook}")
@ConditionalOnProperty(prefix = "hunting.tools.webhook", name = "enabled", havingValue = "true")
public class GroovyToolWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolWebhookController.class);

    private final GroovyToolLoader loader;
    private final byte[] expectedToken;

    public GroovyToolWebhookController(GroovyToolLoader loader,
                                       @Value("${hunting.tools.webhook.token:}") String token) {
        this.loader = loader;
        this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> onWebhook(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token) {
        if (!authorized(token)) {
            log.warn("Webhook 鉴权失败");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("ok", false, "error", "invalid token"));
        }

        loader.reload();
        List<String> tools = loader.toolNames();
        log.info("Webhook 触发重载完成，当前工具: {}", tools);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("tools", tools);
        body.put("timestamp", System.currentTimeMillis());
        return ResponseEntity.ok(body);
    }

    private boolean authorized(String token) {
        if (expectedToken.length == 0) {
            return true; // 未配置 token 时不校验，仅建议本地开发
        }
        if (token == null) {
            return false;
        }
        return MessageDigest.isEqual(expectedToken, token.getBytes(StandardCharsets.UTF_8));
    }
}
