package com.rfkj.huntingserver.config;


import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    @Value("${app.ai-base-url}")
    public String aiBaseUrl;

    @Value("${app.ai-env-name}")
    public String aiEnvName;

    @Value("${app.ai-model-name}")
    public String aiModelName;

}
