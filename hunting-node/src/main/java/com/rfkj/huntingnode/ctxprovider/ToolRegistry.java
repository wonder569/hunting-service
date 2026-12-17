package com.rfkj.huntingnode.ctxprovider;

import groovy.lang.Closure;
import groovy.lang.Script;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class ToolRegistry {
    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);
    private final ScriptCompiler compiler;
    private final Object services;
    private final ToolInvoker invoker = ToolRegistry::invokeClosure;
    private final ConcurrentHashMap<String, Slot> definitions = new ConcurrentHashMap<>();
    private final AtomicLong compileSuccess = new AtomicLong();
    private final AtomicLong compileFailure = new AtomicLong();

    public ToolRegistry(ScriptCompiler compiler, Object services) {
        this.compiler = Objects.requireNonNull(compiler);
        this.services = services;
    }

    public void register(DynamicToolDefinition def) {
        Objects.requireNonNull(def);
        definitions.put(def.name(), new Slot(def));
    }

    public void unregister(String name) {
        definitions.remove(name);
    }

    public DynamicToolDefinition definition(String name) {
        Slot slot = definitions.get(name);
        return slot == null ? null : slot.definition;
    }

    /** Pure metadata read: no Script or Groovy class is loaded here. */
    public List<McpSchema.Tool> listTools() {
        return definitions.values().stream().map(slot -> toTool(slot.definition)).toList();
    }

    public McpSchema.CallToolResult dispatch(McpSchema.CallToolRequest request) {
        Slot slot = definitions.get(request.name());
        if (slot == null) {
            return error("UNKNOWN_TOOL: " + request.name());
        }
        CompiledEntry entry = slot.entry.computeIfAbsent("compiled", ignored -> compile(slot.definition));
        if (entry instanceof CompiledFailure failure) {
            return error("工具编译失败: " + failure.message());
        }
        return ((CompiledOk) entry).adapter().call(request, invoker);
    }

    public long compileSuccessCount() { return compileSuccess.get(); }
    public long compileFailureCount() { return compileFailure.get(); }
    public long compiledCacheSize() {
        return definitions.values().stream().filter(slot -> !slot.entry.isEmpty()).count();
    }

    private CompiledEntry compile(DynamicToolDefinition def) {
        String hash = ScriptCompiler.hash(def.script());
        long start = System.nanoTime();
        log.info("lazy_compile_triggered tool={} version={} hash={}", def.name(), def.version(), hash);
        try {
            Class<? extends Script> clazz = compiler.compile(def.script(), def.policy());
            compileSuccess.incrementAndGet();
            log.info("compile_ok tool={} version={} hash={} durationMs={}", def.name(), def.version(), hash,
                    (System.nanoTime() - start) / 1_000_000);
            return new CompiledOk(new McpToolAdapter(def, clazz, services), hash);
        } catch (RuntimeException e) {
            compileFailure.incrementAndGet();
            log.warn("compile_fail tool={} version={} hash={} durationMs={}", def.name(), def.version(), hash,
                    (System.nanoTime() - start) / 1_000_000, e);
            return new CompiledFailure(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), hash);
        }
    }

    private static McpSchema.Tool toTool(DynamicToolDefinition def) {
        return McpSchema.Tool.builder(def.name()).description(def.description()).inputSchema(def.inputSchema()).build();
    }

    private static McpSchema.CallToolResult invokeClosure(Closure<?> closure, McpSchema.CallToolRequest request) {
        try {
            Object value = closure.call(request.arguments() == null ? Map.of() : request.arguments());
            if (value instanceof McpSchema.CallToolResult result) {
                return result;
            }
            return McpSchema.CallToolResult.builder()
                    .addTextContent(value == null ? "null" : String.valueOf(value))
                    .build();
        } catch (Exception e) {
            Throwable current = e;
            while (current.getCause() != null && current.getCause() != current) {
                current = current.getCause();
            }
            String message = current.getMessage();
            return error("工具执行失败: " + (message == null || message.isBlank()
                    ? current.getClass().getSimpleName() : message));
        }
    }

    private static McpSchema.CallToolResult error(String message) {
        return McpSchema.CallToolResult.builder().addTextContent(message).isError(true).build();
    }

    private static final class Slot {
        final DynamicToolDefinition definition;
        final Map<String, CompiledEntry> entry = new ConcurrentHashMap<>();
        Slot(DynamicToolDefinition definition) { this.definition = definition; }
    }

    private sealed interface CompiledEntry permits CompiledOk, CompiledFailure {}
    private record CompiledOk(McpToolAdapter adapter, String scriptHash) implements CompiledEntry {}
    private record CompiledFailure(String message, String scriptHash) implements CompiledEntry {}
}
