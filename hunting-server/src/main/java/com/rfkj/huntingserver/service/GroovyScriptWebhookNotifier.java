package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.event.GroovyScriptChangedEvent;
import com.rfkj.huntingserver.repo.GroovyScriptRepo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Groovy 脚本新增 / 编辑 / 删除后，事务提交完成再通知第三方 Webhook。
 * 第三方接口：POST /internal/tools/webhook，Header X-Webhook-Token。
 */
@Component
@Slf4j
public class GroovyScriptWebhookNotifier {

    private final boolean enabled;
    private final String token;
    private final RestClient restClient;
    private final GroovyScriptRepo groovyScriptRepo;

    public GroovyScriptWebhookNotifier(
            @Value("${app.groovy-tools.webhook.enabled:true}") boolean enabled,
            @Value("${app.groovy-tools.webhook.url:http://127.0.0.1:9011/internal/tools/webhook}") String url,
            @Value("${app.groovy-tools.webhook.token:change-me}") String token,
            GroovyScriptRepo groovyScriptRepo) {
        this.enabled = enabled;
        this.token = token;
        this.groovyScriptRepo = groovyScriptRepo;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        this.restClient = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChanged(GroovyScriptChangedEvent event) {
        if (!enabled) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", event.action());
        body.put("id", event.id());
        body.put("title", event.title());
        body.put("md5", event.md5());
        if (!GroovyScriptChangedEvent.REMOVE.equals(event.action())) {
            groovyScriptRepo.findById(event.id()).ifPresent(script ->
                    body.put("scriptContent", script.getScriptContent()));
        }
        body.put("timestamp", System.currentTimeMillis());

        try {
            restClient.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Webhook-Token", token)
                    .header("X-Webhook-Action", event.action())
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Groovy 脚本 Webhook 已发送: action={}, id={}", event.action(), event.id());
        } catch (Exception e) {
            // Webhook 失败不回滚已提交的业务数据
            log.warn("Groovy 脚本 Webhook 发送失败: action={}, id={}, error={}",
                    event.action(), event.id(), e.getMessage());
        }
    }
}
