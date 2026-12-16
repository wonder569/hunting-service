package com.rfkj.huntingnode.ctxprovider;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.Map;

/** Optional Spring AI callback facade; instantiate with the new registry when needed. */
public class DynamicToolCallbackProvider implements ToolCallbackProvider {
    private final ToolRegistry registry;
    private final ObjectMapper mapper;

    public DynamicToolCallbackProvider(ToolRegistry registry, ObjectMapper mapper) {
        this.registry = registry;
        this.mapper = mapper;
    }

    @Override
    public ToolCallback[] getToolCallbacks() {
        return registry.listTools().stream().map(tool -> new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name(tool.name()).description(tool.description())
                        .inputSchema(toJson(tool.inputSchema())).build();
            }

            @Override
            public String call(String input) {
                try {
                    Map<String, Object> args = mapper.readValue(input, new TypeReference<>() {});
                    McpSchema.CallToolResult result = registry.dispatch(new McpSchema.CallToolRequest(tool.name(), args));
                    return mapper.writeValueAsString(result);
                } catch (Exception e) {
                    throw new IllegalArgumentException("工具输入不是有效 JSON 或工具调用失败", e);
                }
            }
        }).toArray(ToolCallback[]::new);
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("工具输入 Schema 无法序列化", e);
        }
    }
}
