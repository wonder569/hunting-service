package com.rfkj.huntingnode.provider;

import com.rfkj.huntingnode.service.CoreToolService;
import com.rfkj.huntingnode.service.DomProbeService;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 节点内置工具的暴露配置：把 {@link CoreToolService}、{@link DomProbeService} 上的
 * {@code @Tool} 注解方法包装成 Spring AI 的 ToolCallbackProvider，由 MCP Server 自动收集。
 *
 * <p>脚本工具走另一条路径：GroovyToolManager 按 GroovyCore 注册表动态注册到现代工具仓库。
 * 本类只负责编译期就固定的内置工具，因此是纯配置类，不是组件。</p>
 */
@Configuration(proxyBeanMethods = false)
public class BuiltinToolConfiguration {

    @Bean
    public MethodToolCallbackProvider builtinToolProvider(CoreToolService coreToolService,
                                                          DomProbeService domProbeService) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(coreToolService, domProbeService)
                .build();
    }
}