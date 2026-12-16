package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.config.GroovyToolSyncProperties;
import com.rfkj.huntingserver.entity.GroovyScript;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/** 节点启动时拉取全部已启用 Groovy 工具的内部接口。 */
@RestController
@RequestMapping("/internal/groovy-tools")
public class GroovyToolPullController {

    private final GroovyScriptRepo scripts;
    private final byte[] expectedToken;

    public GroovyToolPullController(GroovyScriptRepo scripts, GroovyToolSyncProperties properties) {
        this.scripts = scripts;
        String token = properties.getToken() == null ? "" : properties.getToken();
        this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping
    public ResponseEntity<?> list(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token) {
        if (!authorized(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("ok", false, "error", "invalid token"));
        }
        List<ToolScriptView> active = scripts.findAll().stream()
                .filter(script -> "Y".equalsIgnoreCase(script.getActivated()))
                .map(ToolScriptView::of)
                .toList();
        return ResponseEntity.ok(Map.of("scripts", active, "timestamp", System.currentTimeMillis()));
    }

    private boolean authorized(String token) {
        if (expectedToken.length == 0) {
            return true;
        }
        return token != null
                && MessageDigest.isEqual(expectedToken, token.getBytes(StandardCharsets.UTF_8));
    }

    private record ToolScriptView(Integer id, String title, String description, String md5,
                                  String version, String scriptContent) {
        private static ToolScriptView of(GroovyScript script) {
            return new ToolScriptView(script.getId(), script.getTitle(), script.getDescription(), script.getMd5(),
                    script.getVersion(), script.getScriptContent());
        }
    }
}
