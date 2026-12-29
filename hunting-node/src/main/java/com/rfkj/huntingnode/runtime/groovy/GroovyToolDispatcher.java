package com.rfkj.huntingnode.runtime.groovy;

import com.rfkj.huntingnode.runtime.browser.BrowserCore;
import com.rfkj.huntingnode.tasks.execution.TaskExecution;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;

/** Same-thread, non-HTTP MCP dispatch; never invokes repository handlers directly. */
final class GroovyToolDispatcher {
    static final int MAX_DEPTH = 16;
    private final McpJsonMapper mapper = McpJsonDefaults.getMapper();
    private final McpServer server;
    private final ThreadLocal<Deque<String>> stack = new ThreadLocal<>();

    GroovyToolDispatcher(InMemorySyncToolRepository repository) {
        server = McpServer.builder()
                .serverInfo(McpSchema.Implementation.builder("groovy-internal-tools", "1.0").build())
                .feature(ToolsFeature.ofSync(repository)).build();
    }

    Tools open(String name, McpRequestContext context) {
        Deque<String> calls = stack.get();
        boolean root = calls == null;
        if (root) {
            calls = new ArrayDeque<>();
            calls.addLast(name);
            stack.set(calls);
        }
        return new Tools(context, root);
    }

    public final class Tools implements AutoCloseable {
        private final McpRequestContext context;
        private final Thread thread = Thread.currentThread();
        private final boolean root;
        private boolean closed;

        private Tools(McpRequestContext context, boolean root) {
            this.context = context;
            this.root = root;
        }

        public McpSchema.CallToolResult call(String name, Map<String, Object> args) {
            if (Thread.currentThread() != thread || closed) {
                throw new IllegalStateException("tools.call is only valid on its original thread during the tool invocation");
            }
            if (BrowserCore.inOperationScope()) {
                throw new IllegalStateException("tools.call is forbidden inside a browser operation; compose tools outside browserManage.with");
            }
            if (context == null) {
                throw new IllegalStateException("tools.call requires an MCP request context");
            }
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("tools.call requires a non-empty tool name");
            }
            Deque<String> calls = stack.get();
            if (calls.contains(name)) {
                throw new IllegalStateException("Recursive tools.call: " + calls + " -> " + name);
            }
            if (calls.size() >= MAX_DEPTH) {
                throw new IllegalStateException("tools.call maximum depth " + MAX_DEPTH + " exceeded: " + calls);
            }
            TaskExecution task = TaskExecution.current();
            calls.addLast(name);
            try {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("name", name);
                params.put("arguments", args == null ? Map.of() : args);
                Map<String, Object> meta = new LinkedHashMap<>(context.meta());
                meta.put(McpSchema.MetaKeys.PROTOCOL_VERSION, context.protocolVersion());
                meta.put(McpSchema.MetaKeys.CLIENT_CAPABILITIES, context.clientCapabilities());
                if (context.clientInfo() != null) {
                    meta.put(McpSchema.MetaKeys.CLIENT_INFO, context.clientInfo());
                }
                params.put("_meta", meta);
                // This transport has no HTTP headers. Overlay only the header marker; all
                // identity/owner and other transport values still resolve in the original context.
                var transport = context.transportContext().putAll(
                        Map.of(McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED));
                while (true) {
                    if (task != null) task.checkCancelled();
                    McpTransportResponse response = server.handleBlocking(transport,
                            new JSONRPCRequest("tools/call", context.requestId(), params)).block();
                    if (task != null) task.checkCancelled();
                    if (response instanceof McpTransportResponse.Error error) {
                        throw new IllegalStateException("tools.call " + name + " failed: " + error.response().error());
                    }
                    if (response instanceof McpTransportResponse.Streaming) {
                        throw new IllegalStateException("tools.call does not support streaming tools: " + name);
                    }
                    if (!(response instanceof McpTransportResponse.Result result)
                            || !(result.response().result() instanceof Map<?, ?> value)) {
                        throw new IllegalStateException("tools.call returned no tool result: " + name);
                    }
                    if ("input_required".equals(value.get("resultType"))) {
                        if (task == null) {
                            throw new IllegalStateException("tools.call InputRequired requires an outer Task: " + name);
                        }
                        var input = mapper.convertValue(value, McpSchema.InputRequiredResult.class);
                        params.put("inputResponses", task.requestInput(input.inputRequests()));
                        if (input.requestState() != null) params.put("requestState", input.requestState());
                        else params.remove("requestState");
                        continue;
                    }
                    if (!"complete".equals(value.get("resultType")) || !value.containsKey("content")) {
                        throw new IllegalStateException("tools.call returned an invalid CallToolResult: " + name);
                    }
                    var output = mapper.convertValue(value, McpSchema.CallToolResult.class);
                    if (Boolean.TRUE.equals(output.isError())) {
                        throw new IllegalStateException("tools.call " + name + " returned isError: " + output.content());
                    }
                    return output;
                }
            } finally {
                calls.removeLast();
                if (task != null) task.checkCancelled();
            }
        }

        @Override
        public void close() {
            if (Thread.currentThread() != thread) {
                throw new IllegalStateException("tools facade must close on its original thread");
            }
            closed = true;
            if (root) stack.remove();
        }
    }
}
