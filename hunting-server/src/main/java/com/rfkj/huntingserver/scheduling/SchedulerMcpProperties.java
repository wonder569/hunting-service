package com.rfkj.huntingserver.scheduling;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.LinkedHashMap;
import java.util.Map;

@Data
@Component
@ConfigurationProperties(prefix = "app.scheduler-mcp")
public class SchedulerMcpProperties {
    private Map<String, Server> servers = new LinkedHashMap<>();
    @Data
    public static class Server {
        private String url;
        private String endpoint = "/mcp";
        private int timeoutSeconds = 60;
        private Map<String, String> headers = new LinkedHashMap<>();
    }
}
