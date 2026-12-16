package com.rfkj.huntingnode.ctxprovider;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import org.springframework.beans.factory.ObjectProvider;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.HashSet;
import java.util.Set;

/** Publishes definition metadata without compiling source; call handlers delegate to the registry. */
public class DynamicMcpToolPublisher {
    private final ObjectProvider<McpSyncServer> serverProvider;
    private final ToolRegistry registry;
    private final Set<String> owned = new HashSet<>();

    public DynamicMcpToolPublisher(ObjectProvider<McpSyncServer> serverProvider, ToolRegistry registry) {
        this.serverProvider = serverProvider;
        this.registry = registry;
    }

    private McpSyncServer server() {
        return serverProvider.getObject();
    }

    public synchronized void register(DynamicToolDefinition definition) {
        String name = definition.name();
        DynamicToolDefinition previous = registry.definition(name);
        if (!owned.contains(name) && server().listTools().stream().anyMatch(tool -> name.equals(tool.name()))) {
            throw new IllegalArgumentException("MCP 工具名已被其他提供方占用: " + name);
        }
        if (owned.contains(name)) server().removeTool(name);
        registry.register(definition);
        try {
            server().addTool(specification(definition));
            owned.add(name);
        } catch (RuntimeException e) {
            if (previous == null) registry.unregister(name);
            else registry.register(previous);
            if (owned.contains(name) && previous != null) server().addTool(specification(previous));
            throw e;
        }
    }

    public synchronized void unregister(String name) {
        if (owned.remove(name)) server().removeTool(name);
        registry.unregister(name);
    }

    private McpServerFeatures.SyncToolSpecification specification(DynamicToolDefinition definition) {
        McpSchema.Tool tool = McpSchema.Tool.builder(definition.name())
                .description(definition.description()).inputSchema(definition.inputSchema()).build();
        return McpServerFeatures.SyncToolSpecification.builder().tool(tool)
                .callHandler((exchange, request) -> registry.dispatch(request)).build();
    }
}
