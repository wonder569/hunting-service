package com.rfkj.huntingnode.ctxprovider;

import com.rfkj.huntingnode.runtime.BrowserManage;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ToolRegistryTest {
    private final ScriptCompiler compiler = new ScriptCompiler(getClass().getClassLoader());
    private final ToolRegistry registry = new ToolRegistry(compiler, null);

    @AfterEach
    void close() { compiler.close(); }

    private DynamicToolDefinition def(String name, String source) {
        return new DynamicToolDefinition(name, "description", Map.of("type", "object"), source,
                ScriptPolicy.DEFAULT, "v1");
    }

    private McpSchema.CallToolResult call(String name) {
        return registry.dispatch(new McpSchema.CallToolRequest(name, Map.of("value", "ok")));
    }

    @Test
    void registrationAndListingNeverCompile() {
        registry.register(def("one", "return args.value"));
        assertEquals(1, registry.listTools().size());
        assertEquals(0, compiler.compilationCount());
        assertEquals(0, registry.compiledCacheSize());
        assertFalse(call("one").isError());
        assertFalse(call("one").isError());
        assertEquals(1, compiler.compilationCount());
    }

    @Test
    void concurrentCallsCompileOnlyOnce() throws Exception {
        registry.register(def("same", "return args.value"));
        var pool = Executors.newFixedThreadPool(16);
        try {
            List<Callable<McpSchema.CallToolResult>> tasks = new ArrayList<>();
            for (int i = 0; i < 100; i++) tasks.add(() -> call("same"));
            for (var future : pool.invokeAll(tasks)) assertFalse(future.get().isError());
            assertEquals(1, compiler.compilationCount());
            assertEquals(1, registry.compileSuccessCount());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void failureCachedAndFixedOnUpdate() {
        registry.register(def("broken", "return ("));
        assertTrue(call("broken").isError());
        assertTrue(call("broken").isError());
        assertEquals(1, compiler.compilationCount());
        registry.register(def("broken", "return args.value"));
        assertFalse(call("broken").isError());
        assertEquals(2, compiler.compilationCount());
    }

    @Test
    void identicalSourceAcrossToolsAndMetadataUpdateReuseClass() {
        registry.register(def("a", "return args.value"));
        registry.register(def("b", "return args.value"));
        assertFalse(call("a").isError());
        assertFalse(call("b").isError());
        registry.register(new DynamicToolDefinition("a", "updated", Map.of("type", "object"),
                "return args.value", ScriptPolicy.DEFAULT, "v2"));
        assertFalse(call("a").isError());
        assertEquals(1, compiler.compilationCount());
        assertEquals("updated", registry.listTools().stream().filter(t -> t.name().equals("a"))
                .findFirst().orElseThrow().description());
    }

    @Test
    void injectsBrowserManageIntoGroovyBinding() {
        BrowserManage browserManage = new BrowserManage();
        ToolRegistry registryWithBrowser = new ToolRegistry(compiler, Map.of("browserManage", browserManage));
        registryWithBrowser.register(def("browser-binding", "return browserManage.getHelloWord(args.value)"));

        McpSchema.CallToolResult result = registryWithBrowser.dispatch(
                new McpSchema.CallToolRequest("browser-binding", Map.of("value", "ok")));
        assertFalse(result.isError());
        assertTrue(result.content().stream()
                .anyMatch(content -> content.toString().contains("Hello, ok!")));
    }

    @Test
    void blockedImportFailsDuringCompilation() {
        registry.register(def("restricted", "import java.io.File\nreturn new File('secret')"));
        assertTrue(call("restricted").isError());
        assertEquals(1, registry.compileFailureCount());
    }

    @Test
    void differentPoliciesMustNotShareCompilation() {
        ScriptPolicy allowed = new ScriptPolicy(0, List.of("java.io.File"), true, 1024);
        String source = "import java.io.File\nreturn 'ok'";
        registry.register(def("denied", source));
        registry.register(new DynamicToolDefinition("allowed", "", Map.of(), source, allowed, "v1"));
        assertTrue(call("denied").isError());
        assertFalse(call("allowed").isError());
        assertEquals(2, compiler.compilationCount());
    }
}
