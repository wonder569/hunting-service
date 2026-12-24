package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.HashMap;
import java.util.Map;

/**
 * 把已注册的 Groovy 脚本工具适配为 Spring AI ToolCallback：
 * 工具定义取自脚本顶层的 name/description/inputSchema，调用时解析 JSON 参数并委托 GroovyCore 执行。
 */
public class GroovyToolCallback implements ToolCallback {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final GroovyCore groovyCore;
    private final String toolName;

    public GroovyToolCallback(GroovyCore groovyCore, String toolName) {
        this.groovyCore = groovyCore;
        this.toolName = toolName;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        GroovyCore.CompiledTool tool = groovyCore.requireTool(toolName);
        String schema;
        try {
            schema = MAPPER.writeValueAsString(tool.inputSchema);
        } catch (Exception e) {
            throw new IllegalStateException("序列化工具 inputSchema 失败: " + toolName, e);
        }
        return DefaultToolDefinition.builder()
                .name(tool.name)
                .description(tool.description == null ? "" : tool.description)
                .inputSchema(schema)
                .build();
    }

    @Override
    public String call(String toolInput) {
        return call(toolInput, new ToolContext(Map.of()));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return toJson(callRaw(toolInput, toolContext));
    }

    /**
     * 执行脚本并返回原始结果对象（不做 JSON 字符串化）。
     *
     * <p>MCP 出口需要它：ToolCallback 的 String 通道装不下 {@code resource_link} 等非文本内容，
     * 产物必须由 {@link GroovyToolResults} 按原始 Map 结构拆成"业务 JSON + 资源引用"混合内容。</p>
     */
    public Object callRaw(String toolInput, ToolContext toolContext) {
        Map<String, Object> args = parseArgs(toolInput);
        Map<String, Object> context = new HashMap<>();
        if (toolContext != null && toolContext.getContext() != null) {
            context.putAll(toolContext.getContext());
        }
        return groovyCore.invoke(toolName, args, context);
    }

    private Map<String, Object> parseArgs(String toolInput) {
        if (toolInput == null || toolInput.isBlank()) return new HashMap<>();
        try {
            Map<String, Object> parsed = MAPPER.readValue(toolInput, MAP_TYPE);
            return parsed == null ? new HashMap<>() : parsed;
        } catch (Exception e) {
            throw new IllegalArgumentException("工具参数不是合法 JSON 对象: " + toolName + ", input=" + toolInput, e);
        }
    }

    private String toJson(Object result) {
        return GroovyToolResults.toJson(result, toolName);
    }
}
