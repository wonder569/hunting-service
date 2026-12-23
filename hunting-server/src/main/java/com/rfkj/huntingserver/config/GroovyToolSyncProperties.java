package com.rfkj.huntingserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 服务端向节点推送 Groovy 工具脚本的 Webhook 配置。
 * 节点地址取 t_edge_node.node_url，路径为节点端 hunting.tools.webhook.path。
 */
@Component
@ConfigurationProperties(prefix = "app.groovy-tools.webhook")
public class GroovyToolSyncProperties {
    private boolean enabled = true;
    private String token = "change-me";
    private String path = "/internal/tools/webhook";
    private int connectTimeoutMs = 2000;
    private int readTimeoutMs = 5000;

    public GroovyToolSyncProperties() {
    }

    public boolean isEnabled() {
        return this.enabled;
    }

    public String getToken() {
        return this.token;
    }

    public String getPath() {
        return this.path;
    }

    public int getConnectTimeoutMs() {
        return this.connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return this.readTimeoutMs;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof GroovyToolSyncProperties)) return false;
        GroovyToolSyncProperties other = (GroovyToolSyncProperties) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.isEnabled() != other.isEnabled()) return false;
        if (this.getConnectTimeoutMs() != other.getConnectTimeoutMs()) return false;
        if (this.getReadTimeoutMs() != other.getReadTimeoutMs()) return false;
        Object this$token = this.getToken();
        Object other$token = other.getToken();
        if (this$token == null ? other$token != null : !this$token.equals(other$token)) return false;
        Object this$path = this.getPath();
        Object other$path = other.getPath();
        if (this$path == null ? other$path != null : !this$path.equals(other$path)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof GroovyToolSyncProperties;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        result = result * PRIME + (this.isEnabled() ? 79 : 97);
        result = result * PRIME + this.getConnectTimeoutMs();
        result = result * PRIME + this.getReadTimeoutMs();
        Object $token = this.getToken();
        result = result * PRIME + ($token == null ? 43 : $token.hashCode());
        Object $path = this.getPath();
        result = result * PRIME + ($path == null ? 43 : $path.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "GroovyToolSyncProperties(enabled=" + this.isEnabled() + ", token=" + this.getToken() + ", path=" + this.getPath() + ", connectTimeoutMs=" + this.getConnectTimeoutMs() + ", readTimeoutMs=" + this.getReadTimeoutMs() + ")";
    }
}
