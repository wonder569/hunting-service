package com.rfkj.huntingnode.ctxprovider;

import java.util.Map;

public record DynamicToolDefinition(
        String name,                       // 全局唯一
        String description,                // 给 LLM
        Map<String, Object> inputSchema,   // JSON Schema
        String script,                     // Groovy 源码
        ScriptPolicy policy,
        String version                     // 定义版本号,用于缓存失效与审计
) {
    public DynamicToolDefinition {
        if (name == null || name.isBlank() || name.startsWith("node_job_")) {
            throw new IllegalArgumentException("工具名称为空或使用了保留前缀");
        }
        if (script == null || script.isBlank()) {
            throw new IllegalArgumentException("工具源码不能为空");
        }
        description = description == null ? "" : description;
        inputSchema = inputSchema == null ? Map.of("type", "object", "properties", Map.of()) : Map.copyOf(inputSchema);
        policy = policy == null ? ScriptPolicy.DEFAULT : policy;
        version = version == null ? "" : version;
    }
}