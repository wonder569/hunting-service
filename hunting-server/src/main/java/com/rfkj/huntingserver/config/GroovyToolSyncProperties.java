package com.rfkj.huntingserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 服务端向节点推送 Groovy 工具脚本的 Webhook 配置。
 * 节点地址取 t_edge_node.node_url，路径为节点端 hunting.tools.webhook.path。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.groovy-tools.webhook")
public class GroovyToolSyncProperties {

    private boolean enabled = true;

    private String token = "change-me";

    private String path = "/internal/tools/webhook";

    private int connectTimeoutMs = 2000;

    private int readTimeoutMs = 5000;
}
