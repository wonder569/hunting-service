package com.rfkj.huntingnode.ctxprovider;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.Script;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** An immutable adapter; invocation-local Binding and Script never escape the closure. */
public class McpToolAdapter {
    private final DynamicToolDefinition def;
    private final Class<? extends Script> scriptClass;
    private final Object services;

    public McpToolAdapter(DynamicToolDefinition def, Class<? extends Script> scriptClass, Object services) {
        this.def = def;
        this.scriptClass = scriptClass;
        this.services = services;
    }

    public McpSchema.CallToolResult call(McpSchema.CallToolRequest req, ToolInvoker invoker) {
        Closure<?> closure = new Closure<Object>(this) {
            @Override
            public Object call(Object... arguments) {
                Map<String, Object> args = arguments.length > 0 && arguments[0] instanceof Map<?, ?> map
                        ? (Map<String, Object>) map : Map.of();
                Binding binding = new Binding();
                // binding 注入上下文
                binding.setVariable("args", args);
                for (Map.Entry<String, Object> entry : args.entrySet()) {
                    binding.setVariable(entry.getKey(), entry.getValue());
                }
                if (services != null) {
                    binding.setVariable("services", services);
                    if (services instanceof Map<?, ?> serviceBindings) {
                        serviceBindings.forEach((name, service) -> {
                            if (name != null) {
                                binding.setVariable(String.valueOf(name), service);
                            }
                        });
                    }
                }
                binding.setVariable("log", LoggerFactory.getLogger(def.name()));
                try {
                    Script instance = scriptClass.getDeclaredConstructor().newInstance();
                    instance.setBinding(binding);
                    Object result = instance.run();
                    // 兼容现有工具脚本约定：脚本返回包含元数据和 handler 的 Map。
                    if (result instanceof Map<?, ?> definition
                            && definition.get("handler") instanceof Closure<?> handler) {
                        return handler.call(args);
                    }
                    return result;
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("实例化脚本失败", e);
                }
            }
        };
        return invoker.invoke(closure, req);
    }
}
