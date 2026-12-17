package com.rfkj.huntingserver.scheduling;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.scheduler")
public class GroovySchedulerProperties {

    private int mcpRequestTimeoutSeconds = 600;

    private int mcpInitializationTimeoutSeconds = 10;

    private String nodeMcpEndpoint = "/mcp";

    private int maxOutputChars = 65536;
}
