package com.rfkj.huntingnode.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring Boot 4 默认只自动配置 Jackson 3（tools.jackson）的 JsonMapper，
 * 不再提供 Jackson 2（com.fasterxml.jackson）的 ObjectMapper Bean。
 * MCP SDK 与部分工具代码仍依赖 Jackson 2，这里显式注册一个。
 */
@Configuration(proxyBeanMethods = false)
public class Jackson2Config {

    @Bean
    @ConditionalOnMissingBean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
