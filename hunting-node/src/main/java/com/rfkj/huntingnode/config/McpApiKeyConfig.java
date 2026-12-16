package com.rfkj.huntingnode.config;

import com.rfkj.huntingnode.security.McpApiKeyFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpApiKeyConfig {

    @Bean
    FilterRegistrationBean<McpApiKeyFilter> mcpApiKeyFilter(
            @Value("${hunting.mcp.api-key:}") String apiKey,
            @Value("${spring.ai.mcp.server.streamable-http.mcp-endpoint:/mcp}") String endpoint) {
        McpApiKeyFilter filter = new McpApiKeyFilter(apiKey);
        FilterRegistrationBean<McpApiKeyFilter> registration = new FilterRegistrationBean<>(filter);
        String path = normalizeEndpoint(endpoint);
        registration.addUrlPatterns(path, path + "/*");
        registration.setName("mcpApiKeyFilter");
        return registration;
    }

    private static String normalizeEndpoint(String endpoint) {
        String value = endpoint == null || endpoint.isBlank() ? "/mcp" : endpoint.trim();
        if (!value.startsWith("/")) {
            value = "/" + value;
        }
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
