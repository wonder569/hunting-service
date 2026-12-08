package com.rfkj.huntingserver.thirdplatfom;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

public final class McpCallChain<T> {

    private final McpSyncClient client;
    private final String taskId;
    private final String lastToolName;
    private final T context;

    private McpCallChain(McpSyncClient client, String taskId, String lastToolName, T context) {
        this.client = client;
        this.taskId = taskId;
        this.lastToolName = lastToolName;
        this.context = context;
    }

    public static McpCallChain<Void> start(McpSyncClient client, String taskId) {
        return new McpCallChain<>(
                Objects.requireNonNull(client, "client must not be null"),
                Objects.requireNonNull(taskId, "taskId must not be null"),
                null,
                null);
    }

    public CallStep<T> call(String toolName, Map<String, Object> arguments) {
        return call(toolName, ignored -> arguments);
    }

    public CallStep<T> call(
            String toolName,
            Function<? super T, ? extends Map<String, Object>> argumentsFactory) {
        if (toolName == null || toolName.isBlank()) {
            throw new McpCallException(taskId, toolName, "MCP tool name must not be blank");
        }

        Map<String, Object> arguments;
        try {
            arguments = Objects.requireNonNull(
                    argumentsFactory.apply(context), "MCP tool arguments must not be null");
        } catch (RuntimeException error) {
            throw new McpCallException(taskId, toolName, "Could not create MCP tool arguments", error);
        }

        McpSchema.CallToolResult response;
        try {
            McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder(toolName)
                    .arguments(arguments)
                    .build();
            response = client.callTool(request);
        } catch (RuntimeException error) {
            throw new McpCallException(taskId, toolName, "MCP tool invocation failed", error);
        }

        Map<?, ?> content = requireToolSuccess(response, toolName);
        ToolResult toolResult = new ToolResult(taskId, toolName, content);
        return new CallStep<>(this, toolName, toolResult);
    }

    public <R> R end(Function<? super T, ? extends R> handler) {
        if (lastToolName == null) {
            throw new McpCallException(taskId, null, "MCP call chain has no tool calls");
        }
        try {
            return handler.apply(context);
        } catch (RuntimeException error) {
            throw new McpCallException(taskId, lastToolName, "MCP call chain end handler failed", error);
        }
    }

    private Map<?, ?> requireToolSuccess(McpSchema.CallToolResult response, String toolName) {
        if (response == null || Boolean.TRUE.equals(response.isError())) {
            throw new McpCallException(taskId, toolName, "MCP tool returned an error");
        }
        if (!(response.structuredContent() instanceof Map<?, ?> content)
                || !(content.get("code") instanceof Number code)
                || code.intValue() != 200) {
            throw new McpCallException(taskId, toolName, "MCP tool returned an unsuccessful result");
        }
        return content;
    }

    public static final class CallStep<T> {
        private final McpCallChain<T> previous;
        private final String toolName;
        private final ToolResult result;

        private CallStep(McpCallChain<T> previous, String toolName, ToolResult result) {
            this.previous = previous;
            this.toolName = toolName;
            this.result = result;
        }

        public <R> McpCallChain<R> with(Function<? super ToolResult, ? extends R> handler) {
            return next(handle(() -> handler.apply(result)));
        }

        public <R> McpCallChain<R> with(
                BiFunction<? super T, ? super ToolResult, ? extends R> handler) {
            return next(handle(() -> handler.apply(previous.context, result)));
        }

        private <R> McpCallChain<R> next(R nextContext) {
            return new McpCallChain<>(
                    previous.client, previous.taskId, toolName, nextContext);
        }

        private <R> R handle(Supplier<R> handler) {
            try {
                return handler.get();
            } catch (McpCallException error) {
                throw error;
            } catch (RuntimeException error) {
                throw new McpCallException(
                        previous.taskId, toolName, "MCP response handler failed", error);
            }
        }
    }

    public static final class ToolResult {
        private final String taskId;
        private final String toolName;
        private final Map<?, ?> content;

        private ToolResult(String taskId, String toolName, Map<?, ?> content) {
            this.taskId = taskId;
            this.toolName = toolName;
            this.content = content;
        }

        public Object valueAt(String... path) {
            if (path == null || path.length == 0) {
                throw invalidResult("A result path is required");
            }

            Object value = content;
            for (String key : path) {
                if (!(value instanceof Map<?, ?> map)) {
                    throw invalidResult("Expected an object at " + String.join(".", path));
                }
                value = map.get(key);
            }
            return value;
        }

        public String requireString(String... path) {
            Object value = valueAt(path);
            if (value instanceof String stringValue && !stringValue.isBlank()) {
                return stringValue;
            }
            throw invalidResult("Expected a non-empty string at " + String.join(".", path));
        }

        public Map<?, ?> requireMap(String... path) {
            Object value = valueAt(path);
            if (value instanceof Map<?, ?> map) {
                return map;
            }
            throw invalidResult("Expected an object at " + String.join(".", path));
        }

        public List<?> requireList(String... path) {
            Object value = valueAt(path);
            if (value instanceof List<?> list) {
                return list;
            }
            throw invalidResult("Expected a list at " + String.join(".", path));
        }

        public Map<?, ?> content() {
            return content;
        }

        private McpCallException invalidResult(String reason) {
            return new McpCallException(taskId, toolName, reason);
        }
    }
}
