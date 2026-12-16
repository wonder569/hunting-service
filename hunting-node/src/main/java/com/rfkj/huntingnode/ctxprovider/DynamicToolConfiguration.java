package com.rfkj.huntingnode.ctxprovider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.jobs.NodeJobManager;
import io.modelcontextprotocol.server.McpSyncServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Independent new-tool infrastructure; definitions are supplied explicitly by a future source. */
@Configuration
public class DynamicToolConfiguration {
    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper dynamicToolObjectMapper() {
        return new ObjectMapper();
    }

    @Bean
    public ScriptCompiler dynamicScriptCompiler() {
        return new ScriptCompiler(getClass().getClassLoader());
    }

    @Bean
    public ToolRegistry dynamicToolRegistry(ScriptCompiler compiler, NodeJobManager jobs, ObjectMapper mapper) {
        return new ToolRegistry(compiler, new NodeToolInvoker(jobs, mapper), null);
    }

    @Bean
    public DynamicToolCallbackProvider dynamicToolCallbackProvider(ToolRegistry registry, ObjectMapper mapper) {
        return new DynamicToolCallbackProvider(registry, mapper);
    }

    @Bean
    public DynamicMcpToolPublisher dynamicMcpToolPublisher(ObjectProvider<McpSyncServer> server,
                                                             ToolRegistry registry) {
        return new DynamicMcpToolPublisher(server, registry);
    }
}
