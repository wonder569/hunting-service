package com.rfkj.huntingnode.ctxprovider;


import com.rfkj.huntingnode.runtime.BrowserManage;
import com.rfkj.huntingnode.runtime.FileManage;
import io.modelcontextprotocol.server.McpSyncServer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Independent new-tool infrastructure; definitions are supplied explicitly by a future source.
 */
@Configuration
public class DynamicToolConfiguration {


    @Bean
    public ScriptCompiler dynamicScriptCompiler() {
        return new ScriptCompiler(getClass().getClassLoader());
    }

    @Bean
    public ToolRegistry dynamicToolRegistry(ScriptCompiler compiler, BrowserManage browserManage, FileManage fileManage) {
        return new ToolRegistry(compiler, Map.of("browserManage", browserManage, "fileManage", fileManage));
    }

    @Bean
    public DynamicToolCallbackProvider dynamicToolCallbackProvider(ToolRegistry registry) {
        return new DynamicToolCallbackProvider(registry);
    }

    @Bean
    public DynamicMcpToolPublisher dynamicMcpToolPublisher(ObjectProvider<McpSyncServer> server,
                                                           ToolRegistry registry) {
        return new DynamicMcpToolPublisher(server, registry);
    }
}
