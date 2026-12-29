package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.tasks.execution.TaskExecution;
import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real modern SDK dispatcher, serialization, tools adapter and SQLite worker. */
@Timeout(30)
class TasksProtocolTest {
    private static final String OWNER = "owner-a";
    private static final Map<String, Object> TASK_CAPABILITIES = Map.of(
            "extensions", Map.of(TaskResults.EXTENSION, Map.of()));
    private static final Map<String, Object> INPUT_CAPABILITIES = Map.of(
            "extensions", Map.of(TaskResults.EXTENSION, Map.of()), "roots", Map.of());
    private static final Duration WAIT = Duration.ofSeconds(8);

    @TempDir
    Path directory;

    private final McpJsonMapper mapper = McpJsonDefaults.getMapper();
    private final AtomicInteger ids = new AtomicInteger();
    private SqliteTaskStore store;
    private TaskExecutor executor;
    private InMemorySyncToolRepository tools;
    private McpServer server;

    @BeforeEach
    void setUp() {
        startNode(8);
    }

    private void startNode(int concurrency) {
        store = new SqliteTaskStore(directory.resolve("protocol.sqlite"));
        executor = new TaskExecutor(store, null, 10, concurrency, Duration.ofSeconds(20));
        tools = InMemorySyncToolRepository.builder().build();
        server = McpServer.builder()
                .serverInfo(McpSchema.Implementation.builder("tasks-protocol-test", "1.0").build())
                .jsonMapper(mapper)
                .feature(new TaskToolsFeature(tools, mapper, McpJsonDefaults.getSchemaValidator(),
                        0, McpSchema.CacheScope.PRIVATE, executor, Set.of("*")))
                .feature(new TasksFeature(store, executor))
                .build();
    }

    @AfterEach
    void tearDown() {
        try {
            if (executor != null) {
                executor.close();
            }
        } finally {
            if (store != null) {
                store.close();
            }
        }
    }

    @Test
    void discoverAdvertisesTasksExtensionAndRealToolsFeature() {
        addTool("echo", (context, request) -> McpSyncResponse.result(text("hello", false)));
        Map<String, Object> discover = result(rpc("server/discover", Map.of(), Map.of()));
        assertEquals("complete", discover.get("resultType"));
        Map<String, Object> capabilities = object(discover.get("capabilities"));
        assertEquals(Map.of(), object(capabilities.get("extensions")).get(TaskResults.EXTENSION));
        assertTrue(capabilities.containsKey("tools"));
        Map<String, Object> listed = result(rpc("tools/list", Map.of(), Map.of()));
        assertEquals("echo", object(((List<?>) listed.get("tools")).getFirst()).get("name"));
    }

    @Test
    void toolsCallUsesEachRequestsCapabilityAndReturnsFlatTaskFields() {
        AtomicInteger ordinaryCalls = new AtomicInteger();
        addTool("echo", (context, request) -> {
            if (TaskExecution.current() == null) {
                ordinaryCalls.incrementAndGet();
            }
            return McpSyncResponse.result(text("hello", false));
        });

        assertOrdinaryResult(result(call("echo", Map.of())), "hello");
        Map<String, Object> created = result(call("echo", TASK_CAPABILITIES));
        String taskId = taskId(created);
        assertEquals("task", created.get("resultType"));
        assertEquals("working", created.get("status"));
        assertNotNull(Instant.parse((String) created.get("createdAt")));
        assertNotNull(Instant.parse((String) created.get("lastUpdatedAt")));
        assertTrue(created.containsKey("ttlMs"), "An unlimited TTL must be serialized explicitly as null");
        assertNull(created.get("ttlMs"));
        assertEquals(10L, ((Number) created.get("pollIntervalMs")).longValue());
        for (String absent : List.of("task", "result", "error", "inputRequests")) {
            assertFalse(created.containsKey(absent), "Creation must not contain " + absent);
        }
        Map<String, Object> completed = awaitStatus(taskId, "completed");
        assertEquals("complete", completed.get("resultType"));
        assertOrdinaryResult(object(completed.get("result")), "hello");
        assertOrdinaryResult(result(call("echo", Map.of())), "hello");
        assertEquals(2, ordinaryCalls.get(), "Capabilities must not leak between requests");
    }

    @Test
    void concurrentSubmissionsReturnOneTaskEvenAtCapacityAndAcrossRestart() throws Exception {
        tearDown();
        startNode(1);
        AtomicInteger invocations = new AtomicInteger();
        CountDownLatch releaseTool = new CountDownLatch(1);
        addTool("keyed", (context, request) -> {
            invocations.incrementAndGet();
            try {
                assertTrue(releaseTool.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            return McpSyncResponse.result(text("done", false));
        });
        Map<String, Object> params = keyedParams("keyed", " stable-key ");
        String taskId;
        try (var callers = Executors.newFixedThreadPool(8)) {
            CountDownLatch start = new CountDownLatch(1);
            var calls = new ArrayList<java.util.concurrent.Future<JSONRPCResponse>>();
            for (int i = 0; i < 8; i++) {
                calls.add(callers.submit(() -> {
                    start.await();
                    return rpc("tools/call", params, TASK_CAPABILITIES);
                }));
            }
            start.countDown();
            taskId = taskId(result(calls.getFirst().get(WAIT.toMillis(), TimeUnit.MILLISECONDS)));
            for (var call : calls) {
                assertEquals(taskId, taskId(result(call.get(WAIT.toMillis(), TimeUnit.MILLISECONDS))));
            }
            assertError(-32603, rpc("tools/call", keyedParams("keyed", "stable-key"), TASK_CAPABILITIES));
        } finally {
            releaseTool.countDown();
        }
        awaitStatus(taskId, "completed");
        assertEquals(1, invocations.get());

        tearDown();
        startNode(8);
        addTool("keyed", (context, request) -> {
            invocations.incrementAndGet();
            return McpSyncResponse.result(text("other owner", false));
        });
        Map<String, Object> replay = result(rpc("tools/call", keyedParams("removed-tool", " stable-key "),
                TASK_CAPABILITIES));
        assertEquals(taskId, taskId(replay));
        assertEquals("completed", replay.get("status"));
        assertEquals(1, invocations.get());
        String otherTask = taskId(result(rpc("tools/call", params, TASK_CAPABILITIES, "owner-b",
                McpHeaders.builder().header("Mcp-Name", "keyed").build())));
        assertNotEquals(taskId, otherTask);
        var otherResult = result(rpc("tools/call", params, TASK_CAPABILITIES, "owner-b",
                McpHeaders.builder().header("Mcp-Name", "keyed").build()));
        assertEquals(otherTask, taskId(otherResult));
        assertError(-32602, rpc("tasks/get", taskParams(otherTask), TASK_CAPABILITIES));
    }

    @Test
    void interruptedSubmissionsAreNotReplayedAndExpiredKeysStayReservedAfterPurge() {
        // Simulate durable registration followed by interruption before the worker could finish.
        String taskId = store.createOrGetSubmission(OWNER, "interrupted", null, 10).task().taskId();
        store.createOrGetSubmission(OWNER, "expired", 0L, 10);
        assertError(-32602, rpc("tools/call", keyedParams("keyed", "expired"), TASK_CAPABILITIES));
        assertEquals(1, store.purgeExpired());
        tearDown();
        startNode(8);

        AtomicInteger invocations = new AtomicInteger();
        addTool("keyed", (context, request) -> {
            invocations.incrementAndGet();
            return McpSyncResponse.result(text("must not run", false));
        });
        Map<String, Object> replay = result(rpc("tools/call", keyedParams("keyed", "interrupted"), TASK_CAPABILITIES));
        assertEquals(taskId, taskId(replay));
        assertEquals("failed", replay.get("status"));
        assertEquals("failed", get(taskId).get("status"));
        assertError(-32602, rpc("tools/call", keyedParams("keyed", "expired"), TASK_CAPABILITIES));
        assertEquals(0, invocations.get());
    }

    @Test
    void submissionLookupIsReadOnlyAndOwnerScoped() {
        String method = "hunting/tasks/find-submission";
        Map<String, Object> params = Map.of("submissionKey", "stable");
        assertError(-32602, rpc(method, params, TASK_CAPABILITIES, OWNER, McpHeaders.builder().build()));
        var entry = store.createOrGetSubmission(OWNER, "stable", null, 10);
        assertTrue(entry.created());
        assertEquals(entry.task().taskId(), taskId(result(
                rpc(method, params, TASK_CAPABILITIES, OWNER, McpHeaders.builder().build()))));
        assertError(-32602, rpc(method, params, TASK_CAPABILITIES, "owner-b", McpHeaders.builder().build()));
    }

    @Test
    void keyedCallsNeverFallThroughToSynchronousExecution() {
        AtomicInteger invocations = new AtomicInteger();
        McpSyncTool.Handler handler = (context, request) -> {
            invocations.incrementAndGet();
            return McpSyncResponse.result(text("sync", false));
        };
        addTool("health-check", handler);
        addTool("echo", handler);
        assertError(-32602, rpc("tools/call", keyedParams("health-check", "key"), TASK_CAPABILITIES));
        assertError(-32021, rpc("tools/call", keyedParams("echo", "key"), Map.of()));
        for (Object malformed : java.util.Arrays.asList(null, 123, "", "  ")) {
            assertError(-32602, rpc("tools/call", keyedParams("echo", malformed), TASK_CAPABILITIES));
        }
        Map<String, Object> retry = new LinkedHashMap<>(keyedParams("echo", "key"));
        retry.put("inputResponses", Map.of());
        assertError(-32602, rpc("tools/call", retry, TASK_CAPABILITIES));
        assertEquals(0, invocations.get());
        assertOrdinaryResult(result(call("health-check", TASK_CAPABILITIES)), "sync");
        assertOrdinaryResult(result(call("echo", Map.of())), "sync");
        assertEquals(2, invocations.get());
    }

    @Test
    void toolExecutionErrorIsStillACompletedTask() {
        addTool("tool-error", (context, request) -> McpSyncResponse.result(text("expected tool error", true)));
        String taskId = taskId(result(call("tool-error", TASK_CAPABILITIES)));
        Map<String, Object> completed = awaitStatus(taskId, "completed");
        assertEquals(Boolean.TRUE, object(completed.get("result")).get("isError"));
        assertEquals("expected tool error", firstText(object(completed.get("result"))));
        assertFalse(completed.containsKey("error"));
    }

    @Test
    void taskMethodsRequireCapabilityOnEveryRequest() {
        String taskId = completedTask();
        for (String method : List.of("tasks/get", "tasks/update", "tasks/cancel")) {
            Map<String, Object> params = taskParams(taskId);
            assertError(-32021, rpc(method, params, Map.of()));
            // Capability checks precede both task existence and routing checks.
            assertError(-32021, rpc(method, taskParams("unknown"), Map.of()));
        }
        assertEquals("completed", get(taskId).get("status"));
    }

    @Test
    void unknownIdsAndOtherOwnersAreIndistinguishableForAllTaskMethods() {
        String taskId = completedTask();
        for (String method : List.of("tasks/get", "tasks/update", "tasks/cancel")) {
            assertError(-32602, rpc(method, taskParams("unknown"), TASK_CAPABILITIES));
            assertError(-32602, rpc(method, taskParams(taskId), TASK_CAPABILITIES,
                    "owner-b", McpHeaders.builder().header("Mcp-Name", taskId).build()));
        }
        assertEquals("completed", get(taskId).get("status"));
    }

    @Test
    void taskRoutingRequiresMatchingWellFormedMcpName() {
        String taskId = completedTask();
        List<McpHeaders> invalidHeaders = List.of(
                McpHeaders.builder().header("Mcp-Name", "different-task").build(),
                McpHeaders.builder().build(),
                McpHeaders.builder().header("Mcp-Name", null).build(),
                McpHeaders.builder().header("Mcp-Name", taskId).header("mcp-name", taskId).build());
        for (String method : List.of("tasks/get", "tasks/update", "tasks/cancel")) {
            for (McpHeaders headers : invalidHeaders) {
                assertError(-32020, rpc(method, taskParams(taskId), TASK_CAPABILITIES, OWNER, headers));
            }
        }
        assertEquals("completed", result(rpc("tasks/get", taskParams(taskId), TASK_CAPABILITIES,
                OWNER, McpHeaders.builder().header("mcp-name", taskId).build())).get("status"));
        assertEquals("completed", result(rpc("tasks/get", taskParams(taskId), TASK_CAPABILITIES,
                OWNER, McpHeaders.NOT_MIRRORED)).get("status"));
    }

    @Test
    void legacyTaskResultAndListMethodsAreNotRegistered() {
        for (String method : List.of("tasks/result", "tasks/list")) {
            assertError(-32601, rpc(method, taskParams("unknown"), TASK_CAPABILITIES));
        }
    }

    @Test
    void completeResultLargerThan16000CharactersSurvivesSqliteAndWireSerialization() {
        String large = "完整结果中文".repeat(6_000) + "--END--";
        assertTrue(large.length() > 16_000);
        Map<String, Object> structured = Map.of("payload", large, "nested", Map.of("tail", "完整尾部"));
        addTool("large", (context, request) -> McpSyncResponse.result(McpSchema.CallToolResult.builder()
                .addContent(McpSchema.TextContent.builder(large).build())
                .structuredContent(structured).build()));
        String taskId = taskId(result(call("large", TASK_CAPABILITIES)));
        Map<String, Object> completed = awaitStatus(taskId, "completed");
        Map<String, Object> payload = object(completed.get("result"));
        assertEquals(large, firstText(payload));
        assertEquals(structured, payload.get("structuredContent"));
        assertEquals(payload, object(get(taskId).get("result")), "Repeated fetch must not consume the result");
    }

    @Test
    void inputRequiredSupportsPartialDuplicateUnknownResponsesAndUniqueKeysAcrossRounds() {
        AtomicInteger invocations = new AtomicInteger();
        List<Map<String, Object>> received = Collections.synchronizedList(new ArrayList<>());
        addTool("interactive", (context, request) -> {
            assertNotNull(TaskExecution.current());
            assertEquals(Map.of("original", "preserved"), request.arguments());
            invocations.incrementAndGet();
            if (request.requestState() == null) {
                return McpSyncResponse.result(McpSchema.InputRequiredResult.builder()
                        .listRoots("same").listRoots("second").requestState("round-1").build());
            }
            received.add(new LinkedHashMap<>(request.inputResponses()));
            if ("round-1".equals(request.requestState())) {
                return McpSyncResponse.result(McpSchema.InputRequiredResult.builder()
                        .listRoots("same").requestState("round-2").build());
            }
            assertEquals("round-2", request.requestState());
            return McpSyncResponse.result(text("all-inputs-received", false));
        });
        Map<String, Object> created = result(rpc("tools/call",
                Map.of("name", "interactive", "arguments", Map.of("original", "preserved")),
                INPUT_CAPABILITIES));
        String taskId = taskId(created);
        Map<String, Object> first = awaitTask(taskId, value -> "input_required".equals(value.get("status"))
                && object(value.get("inputRequests")).size() == 2);
        assertFalse(first.containsKey("result"));
        Map<String, Object> pending = object(first.get("inputRequests"));
        List<String> firstKeys = new ArrayList<>(pending.keySet());
        assertFalse(firstKeys.contains("same"));
        assertFalse(firstKeys.contains("second"));
        pending.values().forEach(value -> assertEquals("roots/list", object(value).get("method")));
        String answeredKey = firstKeys.getFirst();
        assertError(-32602, update(taskId, Map.of(answeredKey, 42)));
        assertEquals(2, object(get(taskId).get("inputRequests")).size());
        assertAcknowledgement(update(taskId, Map.of("unknown-key", 42)));
        String remainingKey = firstKeys.get(1);
        Map<String, Object> answerA = Map.of("roots", List.of(Map.of("uri", "file:///first")));
        Map<String, Object> answerB = Map.of("roots", List.of(Map.of("uri", "file:///second")));
        assertAcknowledgement(update(taskId, Map.of(answeredKey, answerA, "unknown", Map.of("ignored", true))));
        Map<String, Object> partial = get(taskId);
        assertEquals("input_required", partial.get("status"));
        assertEquals(Set.of(remainingKey), object(partial.get("inputRequests")).keySet());
        assertEquals(1, invocations.get(), "A partial response must not resume the tool");
        assertAcknowledgement(update(taskId, Map.of(answeredKey, Map.of("replacement", true))));
        assertEquals(Set.of(remainingKey), object(get(taskId).get("inputRequests")).keySet());
        assertAcknowledgement(update(taskId, Map.of(remainingKey, answerB)));

        Map<String, Object> second = awaitTask(taskId, value -> {
            if (!"input_required".equals(value.get("status"))) {
                return false;
            }
            Set<String> keys = object(value.get("inputRequests")).keySet();
            return keys.size() == 1 && Collections.disjoint(keys, firstKeys);
        });
        String nextKey = object(second.get("inputRequests")).keySet().iterator().next();
        assertNotEquals("same", nextKey);
        assertFalse(firstKeys.contains(nextKey), "A repeated logical key must get a new public key");
        assertEquals(2, invocations.get());
        assertAcknowledgement(update(taskId, Map.of(answeredKey, answerB, remainingKey, answerA,
                "still-unknown", Map.of())));
        assertEquals(Set.of(nextKey), object(get(taskId).get("inputRequests")).keySet());
        Map<String, Object> answerC = Map.of("roots", List.of());
        assertAcknowledgement(update(taskId, Map.of(nextKey, answerC)));
        Map<String, Object> completed = awaitStatus(taskId, "completed");
        assertEquals("all-inputs-received", firstText(object(completed.get("result"))));
        assertFalse(completed.containsKey("inputRequests"));
        assertEquals(3, invocations.get());
        assertEquals(2, received.size());
        assertEquals(Set.of("same", "second"), received.getFirst().keySet());
        assertEquals(Set.of(answerA, answerB), Set.copyOf(received.getFirst().values()));
        assertEquals(Map.of("same", answerC), received.get(1));
    }

    @Test
    void cancelIsCooperativeAndCancelledTerminalStateCannotBeOverwritten() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch allowCheck = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        addTool("cooperative", (context, request) -> {
            TaskExecution execution = TaskExecution.current();
            assertNotNull(execution);
            entered.countDown();
            try {
                assertTrue(allowCheck.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));
                assertFalse(Thread.currentThread().isInterrupted(), "Cancel must not interrupt the worker");
                execution.checkCancelled();
                fail("The cooperative cancellation check must throw");
                return McpSyncResponse.result(text("must-not-complete", false));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Cancel interrupted a tool", e);
            } finally {
                exited.countDown();
            }
        });
        String taskId = taskId(result(call("cooperative", TASK_CAPABILITIES)));
        try {
            assertTrue(entered.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));
            assertAcknowledgement(rpc("tasks/cancel", taskParams(taskId), TASK_CAPABILITIES));
            assertEquals("working", get(taskId).get("status"), "Cancel acknowledges intent, not completion");
            assertEquals(1L, exited.getCount());
        } finally {
            allowCheck.countDown();
        }
        assertTrue(exited.await(WAIT.toMillis(), TimeUnit.MILLISECONDS));
        Map<String, Object> cancelled = awaitStatus(taskId, "cancelled");
        assertFalse(cancelled.containsKey("result"));
        assertFalse(cancelled.containsKey("error"));
        assertTerminalUnchanged(taskId, cancelled);
    }

    @Test
    void completedAndFailedTerminalStatesCannotBeOverwrittenByCancelOrUpdate() {
        String completed = completedTask();
        assertTerminalUnchanged(completed, get(completed));
        addTool("protocol-error", (context, request) -> {
            throw McpException.invalidParams("deliberate failure");
        });
        String failed = taskId(result(call("protocol-error", TASK_CAPABILITIES)));
        Map<String, Object> failure = awaitStatus(failed, "failed");
        assertEquals(-32602, ((Number) object(failure.get("error")).get("code")).intValue());
        assertFalse(failure.containsKey("result"));
        assertTerminalUnchanged(failed, failure);
    }

    private void assertTerminalUnchanged(String taskId, Map<String, Object> before) {
        for (int attempt = 0; attempt < 2; attempt++) {
            assertAcknowledgement(rpc("tasks/cancel", taskParams(taskId), TASK_CAPABILITIES));
            assertAcknowledgement(update(taskId, Map.of("late-response", Map.of("roots", List.of()))));
            assertEquals(before, get(taskId), "Terminal status, payload and timestamps must be immutable");
        }
    }

    private String completedTask() {
        addTool("complete", (context, request) -> McpSyncResponse.result(text("done", false)));
        String taskId = taskId(result(call("complete", TASK_CAPABILITIES)));
        awaitStatus(taskId, "completed");
        return taskId;
    }

    private void addTool(String name, McpSyncTool.Handler handler) {
        tools.add(McpSyncTool.of(McpSchema.Tool.builder(name,
                Map.of("type", "object", "properties", Map.of())).build(), handler));
    }

    private McpSchema.CallToolResult text(String value, boolean error) {
        return McpSchema.CallToolResult.builder()
                .addContent(McpSchema.TextContent.builder(value).build()).isError(error).build();
    }

    private JSONRPCResponse call(String name, Map<String, Object> capabilities) {
        return rpc("tools/call", Map.of("name", name, "arguments", Map.of()), capabilities);
    }

    private Map<String, Object> keyedParams(String name, Object key) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(TaskToolsFeature.SUBMISSION_KEY, key);
        return Map.of("name", name, "arguments", Map.of(), "_meta", meta);
    }

    private JSONRPCResponse update(String taskId, Map<String, Object> responses) {
        return rpc("tasks/update", Map.of("taskId", taskId, "inputResponses", responses), INPUT_CAPABILITIES);
    }

    private Map<String, Object> taskParams(String taskId) {
        return Map.of("taskId", taskId, "inputResponses", Map.of());
    }

    private JSONRPCResponse rpc(String method, Map<String, Object> params, Map<String, Object> capabilities) {
        Object name = params.containsKey("taskId") ? params.get("taskId") : params.get("name");
        McpHeaders headers = name instanceof String value
                ? McpHeaders.builder().header("Mcp-Name", value).build() : McpHeaders.builder().build();
        return rpc(method, params, capabilities, OWNER, headers);
    }

    private JSONRPCResponse rpc(String method, Map<String, Object> params, Map<String, Object> capabilities,
                                String owner, McpHeaders headers) {
        Map<String, Object> body = new LinkedHashMap<>(params);
        Map<String, Object> meta = new LinkedHashMap<>();
        if (params.get("_meta") instanceof Map<?, ?> extra) {
            extra.forEach((key, value) -> meta.put((String) key, value));
        }
        meta.put(McpSchema.MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION);
        meta.put(McpSchema.MetaKeys.CLIENT_CAPABILITIES, capabilities);
        body.put("_meta", meta);
        int id = ids.incrementAndGet();
        McpTransportContext context = McpTransportContext.create(Map.of(
                TasksFeature.OWNER_CONTEXT_KEY, owner, McpHeaders.TRANSPORT_CONTEXT_KEY, headers));
        McpTransportResponse transport = server.handleBlocking(context, new JSONRPCRequest(method, id, body))
                .block(WAIT);
        JSONRPCResponse response;
        if (transport instanceof McpTransportResponse.Result success) {
            response = success.response();
        } else if (transport instanceof McpTransportResponse.Error error) {
            response = error.response();
        } else {
            throw new AssertionError("Expected a blocking result/error, got " + transport);
        }
        assertEquals(id, response.id());
        return response;
    }

    private Map<String, Object> get(String taskId) {
        return result(rpc("tasks/get", taskParams(taskId), INPUT_CAPABILITIES));
    }

    private Map<String, Object> awaitStatus(String taskId, String status) {
        return awaitTask(taskId, value -> status.equals(value.get("status")));
    }

    private Map<String, Object> awaitTask(String taskId, Predicate<Map<String, Object>> ready) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        Map<String, Object> last;
        do {
            last = get(taskId);
            if (ready.test(last)) {
                return last;
            }
            if (Set.of("completed", "failed", "cancelled").contains(last.get("status"))) {
                fail("Unexpected terminal response while waiting for task " + taskId + ": " + last);
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        } while (System.nanoTime() < deadline && !Thread.currentThread().isInterrupted());
        throw new AssertionError("Timed out waiting for task " + taskId + ": " + last);
    }

    private Map<String, Object> result(JSONRPCResponse response) {
        assertNull(response.error(), () -> "Unexpected JSON-RPC error: " + response.error());
        // Round-trip with the same SDK mapper used by the server: assertions concern wire fields,
        // not Java record accessors (notably resultType, null ttlMs and flat task properties).
        try {
            return object(mapper.readValue(mapper.writeValueAsString(response.result()), Map.class));
        } catch (Exception e) {
            throw new AssertionError("Cannot serialize SDK response", e);
        }
    }

    private void assertAcknowledgement(JSONRPCResponse response) {
        Map<String, Object> value = result(response);
        assertEquals("complete", value.get("resultType"));
        assertFalse(value.containsKey("task"));
        assertFalse(value.containsKey("taskId"));
    }

    private void assertError(int code, JSONRPCResponse response) {
        assertNotNull(response.error(), () -> "Expected JSON-RPC error, got " + response.result());
        assertEquals(code, response.error().code());
        assertNull(response.result());
    }

    private String taskId(Map<String, Object> result) {
        assertEquals("task", result.get("resultType"));
        String taskId = assertInstanceOf(String.class, result.get("taskId"));
        assertFalse(taskId.isBlank());
        return taskId;
    }

    private void assertOrdinaryResult(Map<String, Object> value, String text) {
        assertEquals("complete", value.get("resultType"));
        assertFalse(value.containsKey("taskId"));
        assertEquals(text, firstText(value));
    }

    private String firstText(Map<String, Object> value) {
        return (String) object(((List<?>) value.get("content")).getFirst()).get("text");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> object(Object value) {
        assertInstanceOf(Map.class, value);
        return (Map<String, Object>) value;
    }
}
