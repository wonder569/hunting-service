package com.rfkj.huntingnode.provider;

import com.rfkj.huntingnode.service.CoreToolService;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

@Component
public class ToolCallbackProvider {

    @Bean
    public MethodToolCallbackProvider taskToolProvider(CoreToolService coreToolService) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(coreToolService)
                .build();
    }
}
