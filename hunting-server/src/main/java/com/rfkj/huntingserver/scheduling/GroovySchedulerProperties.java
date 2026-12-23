package com.rfkj.huntingserver.scheduling;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.scheduler")
public class GroovySchedulerProperties {
    private int mcpRequestTimeoutSeconds = 600;
    private int mcpInitializationTimeoutSeconds = 10;
    private String nodeMcpEndpoint = "/mcp";
    private int maxOutputChars = 65536;

    public GroovySchedulerProperties() {
    }

    public int getMcpRequestTimeoutSeconds() {
        return this.mcpRequestTimeoutSeconds;
    }

    public int getMcpInitializationTimeoutSeconds() {
        return this.mcpInitializationTimeoutSeconds;
    }

    public String getNodeMcpEndpoint() {
        return this.nodeMcpEndpoint;
    }

    public int getMaxOutputChars() {
        return this.maxOutputChars;
    }

    public void setMcpRequestTimeoutSeconds(int mcpRequestTimeoutSeconds) {
        this.mcpRequestTimeoutSeconds = mcpRequestTimeoutSeconds;
    }

    public void setMcpInitializationTimeoutSeconds(int mcpInitializationTimeoutSeconds) {
        this.mcpInitializationTimeoutSeconds = mcpInitializationTimeoutSeconds;
    }

    public void setNodeMcpEndpoint(String nodeMcpEndpoint) {
        this.nodeMcpEndpoint = nodeMcpEndpoint;
    }

    public void setMaxOutputChars(int maxOutputChars) {
        this.maxOutputChars = maxOutputChars;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof GroovySchedulerProperties)) return false;
        GroovySchedulerProperties other = (GroovySchedulerProperties) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.getMcpRequestTimeoutSeconds() != other.getMcpRequestTimeoutSeconds()) return false;
        if (this.getMcpInitializationTimeoutSeconds() != other.getMcpInitializationTimeoutSeconds()) return false;
        if (this.getMaxOutputChars() != other.getMaxOutputChars()) return false;
        Object this$nodeMcpEndpoint = this.getNodeMcpEndpoint();
        Object other$nodeMcpEndpoint = other.getNodeMcpEndpoint();
        if (this$nodeMcpEndpoint == null ? other$nodeMcpEndpoint != null : !this$nodeMcpEndpoint.equals(other$nodeMcpEndpoint)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof GroovySchedulerProperties;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        result = result * PRIME + this.getMcpRequestTimeoutSeconds();
        result = result * PRIME + this.getMcpInitializationTimeoutSeconds();
        result = result * PRIME + this.getMaxOutputChars();
        Object $nodeMcpEndpoint = this.getNodeMcpEndpoint();
        result = result * PRIME + ($nodeMcpEndpoint == null ? 43 : $nodeMcpEndpoint.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "GroovySchedulerProperties(mcpRequestTimeoutSeconds=" + this.getMcpRequestTimeoutSeconds() + ", mcpInitializationTimeoutSeconds=" + this.getMcpInitializationTimeoutSeconds() + ", nodeMcpEndpoint=" + this.getNodeMcpEndpoint() + ", maxOutputChars=" + this.getMaxOutputChars() + ")";
    }
}
