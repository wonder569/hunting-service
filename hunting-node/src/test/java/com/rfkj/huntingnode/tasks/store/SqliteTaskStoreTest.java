package com.rfkj.huntingnode.tasks.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class SqliteTaskStoreTest {
    @TempDir
    Path directory;

    private Path database() {
        return directory.resolve("nested/tasks.db");
    }

    @Test
    void durableReopenPreservesFullJsonAndMetadata() throws Exception {
        Path database = database();
        String taskId;
        SqliteTaskStore.Entry created;
        String payload = "完整结果\n\"quoted\"\\".repeat(100_000);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", payload);
        result.put("nested", Map.of("list", Arrays.asList(1, true, null, "value")));
        result.put("nullable", null);
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            created = store.create("owner' OR 1=1 --", null, 1200);
            taskId = created.taskId();
            assertEquals(taskId, UUID.fromString(taskId).toString());
            assertEquals("working", created.status());
            assertEquals(created.createdAt(), created.lastUpdatedAt());
            assertDoesNotThrow(() -> Instant.parse(created.createdAt()));
            assertTrue(store.complete(taskId, result));
        }
        assertTrue(Files.isRegularFile(database));
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            SqliteTaskStore.Entry entry = store.get(taskId, created.owner());
            assertNotNull(entry);
            assertEquals("completed", entry.status());
            assertEquals(result, entry.result());
            assertEquals(created.createdAt(), entry.createdAt());
            assertNull(entry.ttlMs());
            assertEquals(1200, entry.pollIntervalMs());
            assertFalse(entry.cancelRequested());
            assertEquals(0, store.failInterrupted());
            String updated = entry.lastUpdatedAt();
            assertEquals(updated, store.get(taskId, created.owner()).lastUpdatedAt());
        }
    }

    @Test
    void restartFailsOnlyInterruptedTasksAndNeverReplays() {
        Path database = database();
        String working;
        String waiting;
        String completed;
        String failed;
        String cancelled;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            working = store.create("alice", null, 10).taskId();
            waiting = store.create("alice", null, 10).taskId();
            assertTrue(store.setInputRequests(waiting, Map.of("approval", Map.of("prompt", "Allow?"))));
            completed = store.create("alice", null, 10).taskId();
            assertTrue(store.complete(completed, Map.of("ok", true)));
            failed = store.create("alice", null, 10).taskId();
            assertTrue(store.fail(failed, Map.of("code", 42), "original failure"));
            cancelled = store.create("alice", null, 10).taskId();
            assertTrue(store.cancel(cancelled));
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            // Opening is non-destructive; the startup caller explicitly initiates recovery.
            assertEquals("working", store.get(working, "alice").status());
            assertEquals(2, store.failInterrupted());
            for (String id : List.of(working, waiting)) {
                SqliteTaskStore.Entry entry = store.get(id, "alice");
                assertEquals("failed", entry.status());
                assertEquals(-32603, entry.error().get("code"));
                assertTrue(entry.error().get("message").toString().contains("结果不确定"));
                assertTrue(entry.statusMessage().contains("不会自动重放"));
                assertFalse(store.complete(id, Map.of("late", true)));
            }
            assertEquals("completed", store.get(completed, "alice").status());
            assertEquals("original failure", store.get(failed, "alice").statusMessage());
            assertEquals("cancelled", store.get(cancelled, "alice").status());
            assertEquals(0, store.failInterrupted());
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertEquals("failed", store.get(working, "alice").status());
            assertEquals(0, store.failInterrupted());
        }
    }

    @Test
    void terminalCasCannotBeOverwrittenFromEitherNonTerminalState() {
        try (SqliteTaskStore store = new SqliteTaskStore(database())) {
            for (boolean waiting : List.of(false, true)) {
                for (String terminal : List.of("completed", "failed", "cancelled")) {
                    String id = store.create("alice", null, 1).taskId();
                    if (waiting) {
                        assertTrue(store.setInputRequests(id, Map.of("q", "question")));
                    }
                    boolean changed = switch (terminal) {
                        case "completed" -> store.complete(id, Map.of("answer", 42));
                        case "failed" -> store.fail(id, Map.of("code", 7), "failure");
                        default -> store.cancel(id);
                    };
                    assertTrue(changed);
                    SqliteTaskStore.Entry entry = store.get(id, "alice");
                    assertFalse(store.complete(id, Map.of()));
                    assertFalse(store.fail(id, Map.of(), "late"));
                    assertFalse(store.cancel(id));
                    assertFalse(store.setInputRequests(id, Map.of("new", "question")));
                    store.acceptInputResponses(id, "alice", Map.of("q", "late answer"));
                    assertTrue(store.takeInputResponses(id).isEmpty());
                    assertTrue(store.requestCancel(id, "alice"));
                    assertFalse(store.isCancelRequested(id));
                    assertEquals(entry, store.get(id, "alice"));
                }
            }
            assertFalse(store.complete("missing", Map.of()));
            assertFalse(store.fail("missing", Map.of(), "failure"));
            assertFalse(store.cancel("missing"));
            assertFalse(store.setInputRequests("missing", Map.of("q", "?")));
        }
    }

    @Test
    void concurrentTerminalWritersHaveExactlyOneWinner() throws Exception {
        try (SqliteTaskStore store = new SqliteTaskStore(database());
             ExecutorService executor = Executors.newFixedThreadPool(3)) {
            String id = store.create("alice", null, 1).taskId();
            CountDownLatch start = new CountDownLatch(1);
            Future<Boolean> complete = executor.submit(() -> {
                start.await();
                return store.complete(id, Map.of("ok", true));
            });
            Future<Boolean> fail = executor.submit(() -> {
                start.await();
                return store.fail(id, Map.of("code", 1), "failure");
            });
            Future<Boolean> cancel = executor.submit(() -> {
                start.await();
                return store.cancel(id);
            });
            start.countDown();
            int winners = (complete.get() ? 1 : 0) + (fail.get() ? 1 : 0) + (cancel.get() ? 1 : 0);
            assertEquals(1, winners);
        }
    }

    @Test
    void ownerIsolationAndCancellationIntentAreDurable() {
        Path database = database();
        String id;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            id = store.create("alice", null, 10).taskId();
            assertNull(store.get(id, "bob"));
            assertNull(store.get(id, "alice' OR 1=1 --"));
            assertNull(store.get("missing", "alice"));
            assertFalse(store.requestCancel(id, "bob"));
            assertFalse(store.requestCancel("missing", "alice"));
            assertFalse(store.isCancelRequested("missing"));
            assertTrue(store.setInputRequests(id, Map.of("secret", "prompt")));
            store.acceptInputResponses(id, "bob", Map.of("secret", "intrusion"));
            assertEquals(Map.of("secret", "prompt"), store.get(id, "alice").inputRequests());
            assertTrue(store.requestCancel(id, "alice"));
            String updated = store.get(id, "alice").lastUpdatedAt();
            assertTrue(store.requestCancel(id, "alice"));
            assertEquals(updated, store.get(id, "alice").lastUpdatedAt());
            assertEquals("input_required", store.get(id, "alice").status());
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertTrue(store.isCancelRequested(id));
            assertTrue(store.cancel(id));
            assertTrue(store.isCancelRequested(id));
            assertTrue(store.requestCancel(id, "alice"));
            assertFalse(store.requestCancel(id, "bob"));
        }
    }

    @Test
    void partialInputsAreDeliveredOnceAndHistorySurvivesReopen() {
        Path database = database();
        String id;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            id = store.create("alice", null, 10).taskId();
            assertTrue(store.setInputRequests(id, Map.of("a", Map.of("prompt", "First"), "b", "Second")));
            assertEquals("input_required", store.get(id, "alice").status());
            store.acceptInputResponses(id, "alice", Map.of("unknown", new Object(), "a", Map.of("value", 1)));
            assertEquals(Map.of("b", "Second"), store.get(id, "alice").inputRequests());
            assertEquals(Map.of("a", Map.of("value", 1)), store.takeInputResponses(id));
            assertTrue(store.takeInputResponses(id).isEmpty());
            assertEquals("input_required", store.get(id, "alice").status());
            store.acceptInputResponses(id, "alice", Map.of("a", new Object()));
            Map<String, Object> nullAnswer = new LinkedHashMap<>();
            nullAnswer.put("b", null);
            store.acceptInputResponses(id, "alice", nullAnswer);
            assertTrue(store.get(id, "alice").inputRequests().isEmpty());
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            Map<String, Object> answer = store.takeInputResponses(id);
            assertTrue(answer.containsKey("b"));
            assertNull(answer.get("b"));
            assertEquals("working", store.get(id, "alice").status());
            assertTrue(store.takeInputResponses(id).isEmpty());
            Map<String, Object> reused = new LinkedHashMap<>();
            reused.put("c", "Must not be inserted");
            reused.put("a", "Reused");
            assertFalse(store.setInputRequests(id, reused));
            assertTrue(store.get(id, "alice").inputRequests().isEmpty());
            assertTrue(store.setInputRequests(id, Map.of("c", "New round")));
            assertFalse(store.setInputRequests(id, Map.of("c", "Duplicate pending")));
            store.acceptInputResponses(id, "alice", Map.of("a", "ignored", "c", false));
            assertEquals(Map.of("c", false), store.takeInputResponses(id));
            assertEquals("working", store.get(id, "alice").status());
        }
    }

    @Test
    void serializationFailureRollsBackWholeInputBatch() {
        try (SqliteTaskStore store = new SqliteTaskStore(database())) {
            String id = store.create("alice", null, 1).taskId();
            Map<String, Object> requests = new LinkedHashMap<>();
            requests.put("a", "valid");
            requests.put("b", new Object());
            assertThrows(IllegalStateException.class, () -> store.setInputRequests(id, requests));
            assertEquals("working", store.get(id, "alice").status());
            assertTrue(store.get(id, "alice").inputRequests().isEmpty());
            assertTrue(store.setInputRequests(id, Map.of("a", "First", "b", "Second")));
            Map<String, Object> responses = new LinkedHashMap<>();
            responses.put("a", "answer");
            responses.put("b", new Object());
            assertThrows(IllegalStateException.class, () -> store.acceptInputResponses(id, "alice", responses));
            assertEquals(2, store.get(id, "alice").inputRequests().size());
            assertTrue(store.takeInputResponses(id).isEmpty());
            assertThrows(IllegalStateException.class, () -> store.complete(id, Map.of("bad", new Object())));
            assertEquals("input_required", store.get(id, "alice").status());
        }
    }

    @Test
    void ttlIsMeasuredFromCreationAndPurgeCascadesInputs() throws Exception {
        Path database = database();
        String expired;
        String immortal;
        String huge;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            expired = store.create("alice", 60_000L, 1).taskId();
            assertTrue(store.setInputRequests(expired, Map.of("q", "question")));
            immortal = store.create("alice", null, 1).taskId();
            huge = store.create("alice", Long.MAX_VALUE, 1).taskId();
            String zero = store.create("alice", 0L, 1).taskId();
            assertNull(store.get(zero, "alice"));
            assertEquals(1, store.purgeExpired());
        }
        // Deterministic expiration without sleeps; last_updated_at is deliberately left recent.
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement update = connection.prepareStatement("UPDATE tasks SET created_at_ms=? WHERE task_id=?")) {
            update.setLong(1, System.currentTimeMillis() - 120_000);
            update.setString(2, expired);
            assertEquals(1, update.executeUpdate());
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertNull(store.get(expired, "alice"));
            assertFalse(store.requestCancel(expired, "alice"));
            assertFalse(store.isCancelRequested(expired));
            assertFalse(store.complete(expired, Map.of()));
            assertFalse(store.fail(expired, Map.of(), "late"));
            assertFalse(store.cancel(expired));
            assertFalse(store.setInputRequests(expired, Map.of("new", "late")));
            store.acceptInputResponses(expired, "alice", Map.of("q", "late"));
            assertTrue(store.takeInputResponses(expired).isEmpty());
            assertNotNull(store.get(immortal, "alice"));
            assertNotNull(store.get(huge, "alice"));
            assertEquals(1, store.purgeExpired());
            assertEquals(0, store.purgeExpired());
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement query = connection.createStatement();
             ResultSet rows = query.executeQuery("SELECT count(*) FROM task_inputs")) {
            assertTrue(rows.next());
            assertEquals(0, rows.getInt(1));
        }
    }

    @Test
    void secondInstanceIsRejectedAndCloseReleasesLock() {
        Path database = database();
        SqliteTaskStore first = new SqliteTaskStore(database);
        String id;
        try {
            id = first.create("alice", null, 1).taskId();
            assertThrows(IllegalStateException.class, () -> new SqliteTaskStore(database));
            assertThrows(IllegalStateException.class, () -> new SqliteTaskStore(database.resolveSibling("./tasks.db")));
            assertNotNull(first.get(id, "alice"));
        } finally {
            first.close();
        }
        assertDoesNotThrow(first::close);
        assertThrows(IllegalStateException.class, () -> first.get("missing", "alice"));
        assertThrows(IllegalStateException.class, () -> first.requestCancel("missing", "alice"));
        assertThrows(IllegalStateException.class, first::purgeExpired);
        try (SqliteTaskStore reopened = new SqliteTaskStore(database)) {
            assertNotNull(reopened.get(id, "alice"));
        }
    }

    @Test
    void v1MigrationPreservesTasksAndKeyedSubmissionsRollBackAtomically() throws Exception {
        Path database = database();
        String legacy;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            legacy = store.create("alice", null, 10).taskId();
            assertTrue(store.complete(legacy, Map.of("legacy", true)));
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE task_submissions");
            statement.execute("PRAGMA user_version=1");
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertEquals(Map.of("legacy", true), store.get(legacy, "alice").result());
            assertThrows(IllegalStateException.class, () -> store.createOrGetSubmission("alice", null, null, 10));
            // A failed key insert must not leave an unpaired working task.
            assertEquals(0, store.failInterrupted());
            assertTrue(store.createOrGetSubmission("alice", "new", null, 10).created());
        }
    }

    @Test
    void unknownSchemaVersionIsRejectedWithoutLeakingLock() throws Exception {
        Path database = directory.resolve("future.db");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA user_version=3");
        }
        assertThrows(IllegalStateException.class, () -> new SqliteTaskStore(database));
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            try (ResultSet rows = statement.executeQuery("PRAGMA user_version")) {
                assertTrue(rows.next());
                assertEquals(3, rows.getInt(1));
            }
            statement.execute("PRAGMA user_version=0");
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertNotNull(store.create("alice", null, 1));
        }
    }

    @Test
    void schemaAndConnectionSettingsAreDurable() throws Exception {
        Path database = database();
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertNotNull(store.create("alice", null, 1));
            // Inspect this store's connection because these pragmas are connection-local.
            var field = SqliteTaskStore.class.getDeclaredField("connection");
            field.setAccessible(true);
            Connection connection = (Connection) field.get(store);
            try (Statement statement = connection.createStatement()) {
                for (Map.Entry<String, String> setting : Map.of("user_version", "2", "journal_mode", "wal",
                        "busy_timeout", "5000", "synchronous", "2", "foreign_keys", "1").entrySet()) {
                    try (ResultSet rows = statement.executeQuery("PRAGMA " + setting.getKey())) {
                        assertTrue(rows.next());
                        assertEquals(setting.getValue(), rows.getString(1));
                    }
                }
            }
        }
    }

    @Test
    void corruptJsonIsAnErrorNotTaskNotFound() throws Exception {
        Path database = database();
        String id;
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            id = store.create("alice", null, 1).taskId();
            assertTrue(store.complete(id, Map.of("ok", true)));
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement("UPDATE tasks SET result_json=? WHERE task_id=?")) {
            statement.setString(1, "{invalid json");
            statement.setString(2, id);
            statement.executeUpdate();
        }
        try (SqliteTaskStore store = new SqliteTaskStore(database)) {
            assertThrows(IllegalStateException.class, () -> store.get(id, "alice"));
            assertNull(store.get(id, "bob"));
        }
    }
}
