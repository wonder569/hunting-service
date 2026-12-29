package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.tasks.execution.TaskExecution;
import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import com.rfkj.huntingnode.tasks.protocol.TaskResults;
import com.rfkj.huntingnode.tasks.protocol.TaskToolsFeature;
import com.rfkj.huntingnode.tasks.protocol.TasksFeature;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.*;
import io.modelcontextprotocol.modern.server.feature.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;

import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class GroovyToolDispatchTest {
    @TempDir Path directory;
    final GroovyCore core = new GroovyCore(null, null);
    final InMemorySyncToolRepository repository = InMemorySyncToolRepository.builder().build();
    final GroovyToolManager manager = new GroovyToolManager(core, repository);
    final Map<String, Object> taskCaps = Map.of("extensions", Map.of(TaskResults.EXTENSION, Map.of()), "roots", Map.of());
    McpServer server = McpServer.builder().serverInfo(McpSchema.Implementation.builder("test", "1").build())
            .feature(ToolsFeature.ofSync(repository)).build();
    int scriptId;

    @AfterEach void close() { core.shutdown(); }

    void script(String name, String body) {
        manager.upsertScript(new GroovyToolManager.ScriptData(++scriptId, name, null, null, null,
                "[name: '" + name + "', inputSchema: [type: 'object'], handler: { args -> " + body + " } ]"));
    }
    void stub(String name, McpSyncTool.Handler handler) {
        repository.add(McpSyncTool.of(McpSchema.Tool.builder(name, Map.of("type", "object")).build(), handler));
    }
    McpSchema.CallToolResult text(String text) {
        return McpSchema.CallToolResult.builder().addContent(McpSchema.TextContent.builder(text).build()).build();
    }
    JSONRPCResponse rpc(String method, Map<String, Object> params, Map<String, Object> caps) {
        Map<String, Object> body = new LinkedHashMap<>(params);
        body.put("_meta", Map.of(McpSchema.MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION,
                McpSchema.MetaKeys.CLIENT_CAPABILITIES, caps, "custom", "retained",
                McpSchema.MetaKeys.CLIENT_INFO, Map.of("name", "caller", "version", "1")));
        var transport = server.handleBlocking(McpTransportContext.create(Map.of(
                TasksFeature.OWNER_CONTEXT_KEY, "owner-a", McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED)),
                new JSONRPCRequest(method, 1, body)).block();
        if (transport instanceof McpTransportResponse.Result result) return result.response();
        return ((McpTransportResponse.Error) transport).response();
    }
    Map<String, Object> result(JSONRPCResponse response) {
        assertNull(response.error(), () -> String.valueOf(response.error()));
        return object(response.result());
    }
    @SuppressWarnings("unchecked") Map<String, Object> object(Object value) { return (Map<String, Object>) value; }
    Map<String, Object> call(String name) { return result(rpc("tools/call", Map.of("name", name, "arguments", Map.of()), Map.of())); }
    String first(Map<String, Object> result) { return (String) object(((List<?>) result.get("content")).getFirst()).get("text"); }
    void error(String name, String message) {
        var result = call(name);
        assertEquals(true, result.get("isError"));
        assertTrue(first(result).contains(message), () -> first(result));
    }

    @Test void toolsListPublishesAndUpdatesScriptTitle() {
        String source = "[name: 'search_candidates', inputSchema: [type: 'object'], handler: { args -> 'ok' }]";
        for (String title : List.of("搜索候选人", "查找候选人")) {
            manager.syncScripts(List.of(new GroovyToolManager.ScriptData(1, title, null, "same-md5", null, source)));
            var listed = (List<?>) result(rpc("tools/list", Map.of(), Map.of())).get("tools");
            assertEquals(1, listed.size());
            var tool = object(listed.getFirst());
            assertEquals("search_candidates", tool.get("name"));
            assertEquals(title, tool.get("title"));
        }
    }

    @Test void compositionAndLosslessResults() {
        var child = McpSchema.CallToolResult.builder().structuredContent(Map.of("answer", 42))
                .addContent(McpSchema.ResourceLink.builder("artifact:///file", "artifact").build())
                .addContent(McpSchema.ImageContent.builder("YWJj", "image/png").build())
                .meta(Map.of("provenance", "child")).build();
        assertSame(child, GroovyToolResults.toCallToolResult(child, "x"));
        stub("builtin", (ctx, req) -> McpSyncResponse.result(child));
        script("B", "tools.call('builtin', [:])");
        script("A", "tools.call('B', [:])");
        var result = call("A");
        assertEquals(child.structuredContent(), result.get("structuredContent"));
        assertEquals("resource_link", object(((List<?>) result.get("content")).getFirst()).get("type"));
        assertEquals(2, ((List<?>) result.get("content")).size());
        assertEquals("child", object(result.get("_meta")).get("provenance"));
        script("twice", "tools.call('B', [:]); tools.call('B', [:])");
        assertFalse(Boolean.TRUE.equals(call("twice").get("isError")));
    }

    @Test void schemaCapabilitiesIdentityAndOutputValidation() {
        AtomicInteger calls = new AtomicInteger();
        repository.add(McpSyncTool.of(McpSchema.Tool.builder("checked", Map.of("type", "object", "required", List.of("x"),
                "properties", Map.of("x", Map.of("type", "integer")))).build(), (ctx, req) -> {
            calls.incrementAndGet(); return McpSyncResponse.result(text("ok"));
        }));
        script("bad", "tools.call('checked', [:])");
        error("bad", "Invalid arguments");
        assertEquals(0, calls.get());
        repository.add(McpSyncTool.of(McpSchema.Tool.builder("caps", Map.of("type", "object")).build(),
                McpSchema.ClientCapabilities.builder().roots().build(), (ctx, req) -> {
                    calls.incrementAndGet();
                    assertEquals("caps", ctx.primitiveName());
                    assertEquals("owner-a", ctx.transportContext().get(TasksFeature.OWNER_CONTEXT_KEY));
                    assertEquals("retained", ctx.meta().get("custom"));
                    assertEquals("caller", ctx.clientInfo().name());
                    assertTrue(ctx.isBlocking());
                    return McpSyncResponse.result(text("ok"));
                }));
        script("outer", "tools.call('caps', [:])");
        error("outer", "-32021");
        assertEquals(0, calls.get());
        var good = result(rpc("tools/call", Map.of("name", "outer"), Map.of("roots", Map.of())));
        assertEquals("ok", first(good));
        assertEquals(1, calls.get());
        repository.add(McpSyncTool.of(McpSchema.Tool.builder("output", Map.of("type", "object"))
                .outputSchema(Map.of("type", "object", "required", List.of("missing"))).build(),
                (ctx, req) -> McpSyncResponse.result(text("invalid"))));
        script("badOutput", "tools.call('output', [:])");
        error("badOutput", "-32603");
    }

    @Test void errorsCyclesDepthAndCleanup() {
        script("unknown", "tools.call('missing', [:])"); error("unknown", "Unknown tool");
        script("direct", "tools.call('direct', [:])"); error("direct", "Recursive");
        script("one", "tools.call('two', [:])"); script("two", "tools.call('one', [:])"); error("one", "Recursive");
        for (int i = 0; i < 17; i++) script("depth" + i, i == 16 ? "'end'" : "tools.call('depth" + (i + 1) + "', [:])");
        error("depth0", "maximum depth 16");
        // Exactly sixteen frames succeed after the failed invocation, on the same thread.
        assertEquals("end", first(call("depth1")));
        assertEquals("end", first(call("depth16")));
        stub("failure", (ctx, req) -> McpSyncResponse.result(McpSchema.CallToolResult.builder().isError(true)
                .addContent(McpSchema.TextContent.builder("broken").build()).build()));
        script("parent", "tools.call('failure', [:]); 'must not reach'"); error("parent", "broken");
        script("healthy", "'ok'"); assertEquals("ok", first(call("healthy")));
    }

    @Test void inputRequiredAndStreamingAreExplicitlyRejectedOutsideTasks() {
        stub("input", (ctx, req) -> McpSyncResponse.result(McpSchema.InputRequiredResult.builder().listRoots("r").build()));
        script("ordinary", "tools.call('input', [:])");
        var input = result(rpc("tools/call", Map.of("name", "ordinary"), Map.of("roots", Map.of())));
        assertEquals(true, input.get("isError")); assertTrue(first(input).contains("requires an outer Task"));
        AtomicBoolean ran = new AtomicBoolean();
        stub("stream", (ctx, req) -> McpSyncResponse.streaming(notifier -> { ran.set(true); return text("no"); }));
        script("streamParent", "tools.call('stream', [:])"); error("streamParent", "streaming"); assertFalse(ran.get());
    }

    @Test void facadeCannotEscapeThreadOrLifetimeAndBrowserScopeCleansUp() throws Exception {
        AtomicReference<GroovyToolDispatcher.Tools> saved = new AtomicReference<>();
        stub("capture", (ctx, req) -> { return McpSyncResponse.result(text("ok")); });
        script("escape", "def facade = tools; def err = new java.util.concurrent.atomic.AtomicReference(); "
                + "def t = Thread.start { try { facade.call('capture', [:]) } catch(Exception e) { err.set(e.message) } }; "
                + "t.join(); return err.get()");
        assertTrue(first(call("escape")).contains("original thread"));
        var dispatcher = new GroovyToolDispatcher(repository);
        var facade = dispatcher.open("root", null); saved.set(facade); facade.close();
        assertThrows(IllegalStateException.class, () -> saved.get().call("capture", Map.of()));
        BrowserCore browser = new BrowserCore();
        var field = BrowserCore.class.getDeclaredField("sessions"); field.setAccessible(true);
        @SuppressWarnings("unchecked") Map<String, BrowserSession> sessions = (Map<String, BrowserSession>) field.get(browser);
        sessions.put("test", new BrowserSession("test", null) { @Override public boolean isClosed() { return false; } });
        assertFalse(BrowserCore.inOperationScope());
        try (var active = dispatcher.open("root", null)) {
            browser.withSession("test", session -> {
                assertTrue(BrowserCore.inOperationScope());
                var e = assertThrows(IllegalStateException.class, () -> active.call("capture", Map.of()));
                assertTrue(e.getMessage().contains("outside browserManage.with"));
                browser.withSession("test", nested -> { assertTrue(BrowserCore.inOperationScope()); return null; });
                assertTrue(BrowserCore.inOperationScope()); return null;
            });
            assertFalse(BrowserCore.inOperationScope());
            assertThrows(IllegalArgumentException.class, () -> browser.withSession("test", session -> { throw new IllegalArgumentException(); }));
            assertFalse(BrowserCore.inOperationScope());
        }
    }

    @Test void groovyVirtualListReadsLazilyAndDeduplicatesAcrossWindows() {
        var op = new BrowserOperate(null);
        var shell = new groovy.lang.GroovyShell(new groovy.lang.Binding(Map.of("op", op)));
        assertEquals(List.of(1, 2, 3), shell.evaluate("""
                def first = [id: 1, name: 'Same']
                def second = [id: 2, name: 'Same']
                def windows = [[first, second], [first, second], [second, [id: 3]]]
                def position = 0
                def reads = 0
                def iterator = op.virtualListIterator(3, 2,
                    { browser -> assert browser.is(op); reads++; windows[position] },
                    { row -> row.id },
                    { round -> assert round == position + 1; position++; true })
                assert reads == 0
                assert iterator.hasNext() && iterator.hasNext() && reads == 1
                def ids = [iterator.next().id, iterator.next().id]
                assert position == 0 && reads == 2
                ids << iterator.next().id
                assert position == 2 && reads == 5
                assert !iterator.hasNext() && reads == 5
                ids
                """));
    }

    @Test void talentSearchExampleCompiles() throws Exception {
        String doc = java.nio.file.Files.readString(Path.of("src", "main", "java", "com", "rfkj", "huntingnode", "前程无忧.md"));
        String marker = "name: 'qcwy_talent_search'";
        int start = doc.lastIndexOf("```groovy", doc.indexOf(marker)) + "```groovy".length();
        int end = doc.indexOf("```", start);
        var definition = assertInstanceOf(Map.class, new groovy.lang.GroovyShell().evaluate(doc.substring(start, end)));
        assertEquals("qcwy_talent_search", definition.get("name"));
    }

    @Test void virtualListStopsCleanlyAtBottomOrAfterStalling() {
        var op = new BrowserOperate(null);
        var rounds = new ArrayList<Integer>();
        var stalled = op.virtualListIterator(5, 2, browser -> List.of("first"), key -> key,
                round -> { rounds.add(round); return true; });
        assertEquals("first", stalled.next());
        assertFalse(stalled.hasNext());
        assertThrows(NoSuchElementException.class, stalled::next);
        assertEquals(List.of(1, 2), rounds);

        var bottom = op.virtualListIterator(5, 2, browser -> List.of(), key -> key, round -> false);
        assertFalse(bottom.hasNext());
        var zero = op.virtualListIterator(0, 2, browser -> fail("must not read"), key -> key,
                round -> fail("must not advance"));
        assertFalse(zero.hasNext());
        op.invalidate();
        assertThrows(IllegalStateException.class, bottom::hasNext);
    }

    @Test void taskInputResumesOnlyChildSharesTaskAndCancels() {
        try (var store = new SqliteTaskStore(directory.resolve("tools.sqlite"));
             var executor = new TaskExecutor(store, null, 10, 8, Duration.ofSeconds(20))) {
            server = McpServer.builder().serverInfo(McpSchema.Implementation.builder("task-test", "1").build())
                    .feature(new TaskToolsFeature(repository, McpJsonDefaults.getMapper(), McpJsonDefaults.getSchemaValidator(),
                            0, McpSchema.CacheScope.PRIVATE, executor, Set.of("*")))
                    .feature(new TasksFeature(store, executor)).build();
            AtomicInteger before = new AtomicInteger(); AtomicInteger childCalls = new AtomicInteger();
            List<String> taskIds = new CopyOnWriteArrayList<>();
            stub("sideEffect", (ctx, req) -> { before.incrementAndGet(); taskIds.add(TaskExecution.current().taskId()); return McpSyncResponse.result(text("before")); });
            stub("interactive", (ctx, req) -> {
                childCalls.incrementAndGet(); taskIds.add(TaskExecution.current().taskId());
                if (req.requestState() == null) return McpSyncResponse.result(McpSchema.InputRequiredResult.builder()
                        .listRoots("r").requestState("child-state").build());
                assertEquals("child-state", req.requestState()); assertEquals(Set.of("r"), req.inputResponses().keySet());
                return McpSyncResponse.result(text("resumed"));
            });
            script("taskParent", "tools.call('sideEffect', [:]); tools.call('interactive', [:])");
            String id = (String) result(rpc("tools/call", Map.of("name", "taskParent"), taskCaps)).get("taskId");
            var waiting = await(id, "input_required");
            String key = object(waiting.get("inputRequests")).keySet().iterator().next();
            result(rpc("tasks/update", Map.of("taskId", id, "inputResponses", Map.of(key, Map.of("roots", List.of()))), taskCaps));
            var done = await(id, "completed"); assertEquals("resumed", first(object(done.get("result"))));
            assertEquals(1, before.get()); assertEquals(2, childCalls.get()); assertEquals(Set.of(id), Set.copyOf(taskIds));
            String cancelled = (String) result(rpc("tools/call", Map.of("name", "taskParent"), taskCaps)).get("taskId");
            await(cancelled, "input_required");
            result(rpc("tasks/cancel", Map.of("taskId", cancelled), taskCaps));
            await(cancelled, "cancelled"); assertEquals(2, before.get()); assertEquals(3, childCalls.get());
        }
    }
    Map<String, Object> await(String id, String status) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            var value = result(rpc("tasks/get", Map.of("taskId", id), taskCaps));
            if (status.equals(value.get("status"))) return value;
            assertFalse(Set.of("failed", "completed", "cancelled").contains(value.get("status")), () -> value.toString());
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out: " + status);
    }
}
