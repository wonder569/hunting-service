package com.rfkj.huntingnode.tasks.store;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Single-process, durable SEP-2663 task storage. Recovery is explicitly invoked by failInterrupted(). */
public final class SqliteTaskStore implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final String NON_TERMINAL = "status IN ('working', 'input_required')";
    private static final String RESTART_MESSAGE =
            "节点已重启，执行结果不确定；任务不会自动重放。Node restarted; execution outcome is uncertain; no automatic replay.";

    private Connection connection;
    private FileChannel lockChannel;
    private FileLock fileLock;
    private boolean closed;

    public record Entry(String taskId, String owner, String status, String statusMessage,
                        String createdAt, String lastUpdatedAt, Long ttlMs, long pollIntervalMs,
                        Map<String, Object> result, Map<String, Object> error,
                        Map<String, Object> inputRequests, boolean cancelRequested) { }

    /** A null task denotes a retained key whose original task expired. */
    public record Submission(Entry task, boolean created) { }

    public SqliteTaskStore(Path database) {
        try {
            Path path = Objects.requireNonNull(database, "database").toAbsolutePath().normalize();
            Files.createDirectories(path.getParent());
            path = Files.exists(path) ? path.toRealPath()
                    : path.getParent().toRealPath().resolve(path.getFileName());
            // Keep the sidecar after close: unlinking a lock file can allow two different lock inodes.
            lockChannel = FileChannel.open(path.resolveSibling(path.getFileName() + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            fileLock = lockChannel.tryLock();
            if (fileLock == null) {
                throw new IllegalStateException("Task database is already locked: " + path);
            }
            connection = DriverManager.getConnection("jdbc:sqlite:" + path);
            initialize();
        } catch (Exception e) {
            try {
                close();
            } catch (Exception cleanup) {
                e.addSuppressed(cleanup);
            }
            throw new IllegalStateException("Cannot open SQLite task store", e);
        }
    }

    private void initialize() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=5000");
            int version;
            try (ResultSet rows = statement.executeQuery("PRAGMA user_version")) {
                version = rows.next() ? rows.getInt(1) : -1;
            }
            if (version < 0 || version > 2) {
                throw new IllegalStateException("Unsupported task schema version: " + version);
            }
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA synchronous=FULL");
            statement.execute("PRAGMA foreign_keys=ON");
            if (version == 0) {
                transaction(() -> {
                    try (Statement ddl = connection.createStatement()) {
                        ddl.execute("""
                                CREATE TABLE tasks (
                                    task_id TEXT PRIMARY KEY,
                                    owner TEXT NOT NULL,
                                    status TEXT NOT NULL,
                                    status_message TEXT,
                                    created_at TEXT NOT NULL,
                                    last_updated_at TEXT NOT NULL,
                                    created_at_ms INTEGER NOT NULL,
                                    ttl_ms INTEGER,
                                    poll_interval_ms INTEGER NOT NULL,
                                    result_json TEXT,
                                    error_json TEXT,
                                    cancel_requested INTEGER NOT NULL DEFAULT 0
                                )
                                """);
                        ddl.execute("""
                                CREATE TABLE task_inputs (
                                    task_id TEXT NOT NULL REFERENCES tasks(task_id) ON DELETE CASCADE,
                                    key TEXT NOT NULL,
                                    request_json TEXT NOT NULL,
                                    response_json TEXT,
                                    answered INTEGER NOT NULL DEFAULT 0,
                                    delivered INTEGER NOT NULL DEFAULT 0,
                                    PRIMARY KEY (task_id, key)
                                )
                                """);
                        ddl.execute("PRAGMA user_version=1");
                    }
                    return null;
                });
            }
            if (version < 2) {
                transaction(() -> {
                    try (Statement ddl = connection.createStatement()) {
                        // No cascading foreign key: purging a task must never release its submission key.
                        ddl.execute("""
                                CREATE TABLE task_submissions (
                                    owner TEXT NOT NULL,
                                    submission_key TEXT NOT NULL,
                                    task_id TEXT NOT NULL,
                                    PRIMARY KEY (owner, submission_key)
                                ) WITHOUT ROWID
                                """);
                        ddl.execute("PRAGMA user_version=2");
                    }
                    return null;
                });
            }
            // Fail at open, rather than treating an incompatible/corrupt schema as not found.
            try (ResultSet ignored = statement.executeQuery(
                    "SELECT owner, submission_key, task_id FROM task_submissions LIMIT 0")) {
                // Schema validation only.
            }
            try (ResultSet ignored = statement.executeQuery("SELECT task_id, owner, status, status_message, "
                    + "created_at, last_updated_at, created_at_ms, ttl_ms, poll_interval_ms, result_json, "
                    + "error_json, cancel_requested FROM tasks LIMIT 0")) {
                // Schema validation only.
            }
            try (ResultSet ignored = statement.executeQuery("SELECT task_id, key, request_json, "
                    + "response_json, answered, delivered FROM task_inputs LIMIT 0")) {
                // Schema validation only.
            }
        }
    }

    public synchronized Entry create(String owner, Long ttlMs, long pollIntervalMs) {
        return operation(() -> insertTask(owner, ttlMs, pollIntervalMs));
    }

    /** Returns null for an unused key, distinct from an expired submission. */
    public synchronized Submission findSubmission(String owner, String key) {
        return operation(() -> lookupSubmission(owner, key));
    }

    public synchronized Submission createOrGetSubmission(String owner, String key, Long ttlMs, long pollIntervalMs) {
        return operation(() -> transaction(() -> {
            Submission prior = lookupSubmission(owner, key);
            if (prior != null) {
                return prior;
            }
            Entry entry = insertTask(owner, ttlMs, pollIntervalMs);
            update("INSERT INTO task_submissions(owner, submission_key, task_id) VALUES (?, ?, ?)",
                    owner, key, entry.taskId());
            return new Submission(entry, true);
        }));
    }

    private Submission lookupSubmission(String owner, String key) throws SQLException {
        try (PreparedStatement query = prepare("""
                SELECT t.task_id, t.status, t.status_message, t.created_at, t.last_updated_at,
                       t.created_at_ms, t.ttl_ms, t.poll_interval_ms, t.cancel_requested
                FROM task_submissions s LEFT JOIN tasks t ON t.task_id=s.task_id AND t.owner=s.owner
                WHERE s.owner=? AND s.submission_key=?
                """, owner, key);
             ResultSet rows = query.executeQuery()) {
            if (!rows.next()) {
                return null;
            }
            String taskId = rows.getString("task_id");
            if (taskId == null || expired(rows, System.currentTimeMillis())) {
                return new Submission(null, false);
            }
            long ttl = rows.getLong("ttl_ms");
            Long nullableTtl = rows.wasNull() ? null : ttl;
            return new Submission(new Entry(taskId, owner, rows.getString("status"), rows.getString("status_message"),
                    rows.getString("created_at"), rows.getString("last_updated_at"), nullableTtl,
                    rows.getLong("poll_interval_ms"), null, null, Map.of(), rows.getBoolean("cancel_requested")), false);
        }
    }

    private Entry insertTask(String owner, Long ttlMs, long pollIntervalMs) throws SQLException {
        if (owner == null || (ttlMs != null && ttlMs < 0) || pollIntervalMs < 0) {
            throw new IllegalStateException("Owner is required; TTL and poll interval must be non-negative");
        }
        String taskId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        String timestamp = now.toString();
        update("INSERT INTO tasks(task_id, owner, status, created_at, last_updated_at, "
                        + "created_at_ms, ttl_ms, poll_interval_ms) VALUES (?, ?, 'working', ?, ?, ?, ?, ?)",
                taskId, owner, timestamp, timestamp, now.toEpochMilli(), ttlMs, pollIntervalMs);
        return new Entry(taskId, owner, "working", null, timestamp, timestamp, ttlMs,
                pollIntervalMs, null, null, new LinkedHashMap<>(), false);
    }

    public synchronized Entry get(String taskId, String owner) {
        return operation(() -> {
            Entry entry;
            try (PreparedStatement query = prepare("SELECT * FROM tasks WHERE task_id=? AND owner=?", taskId, owner);
                 ResultSet rows = query.executeQuery()) {
                if (!rows.next() || expired(rows, System.currentTimeMillis())) {
                    return null;
                }
                long ttl = rows.getLong("ttl_ms");
                Long nullableTtl = rows.wasNull() ? null : ttl;
                entry = new Entry(rows.getString("task_id"), rows.getString("owner"),
                        rows.getString("status"), rows.getString("status_message"),
                        rows.getString("created_at"), rows.getString("last_updated_at"), nullableTtl,
                        rows.getLong("poll_interval_ms"), decodeMap(rows.getString("result_json")),
                        decodeMap(rows.getString("error_json")), null, rows.getBoolean("cancel_requested"));
            }
            Map<String, Object> pending = new LinkedHashMap<>();
            try (PreparedStatement query = prepare(
                    "SELECT key, request_json FROM task_inputs WHERE task_id=? AND answered=0 ORDER BY rowid", taskId);
                 ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    pending.put(rows.getString(1), JSON.readValue(rows.getString(2), Object.class));
                }
            }
            return new Entry(entry.taskId(), entry.owner(), entry.status(), entry.statusMessage(),
                    entry.createdAt(), entry.lastUpdatedAt(), entry.ttlMs(), entry.pollIntervalMs(),
                    entry.result(), entry.error(), pending, entry.cancelRequested());
        });
    }

    public synchronized boolean complete(String taskId, Map<String, Object> result) {
        return operation(() -> transition(taskId, "completed", result, null, null));
    }

    public synchronized boolean fail(String taskId, Map<String, Object> error, String message) {
        return operation(() -> transition(taskId, "failed", null, error, message));
    }

    public synchronized boolean cancel(String taskId) {
        return operation(() -> transition(taskId, "cancelled", null, null, null));
    }

    private boolean transition(String taskId, String status, Map<String, Object> result,
                               Map<String, Object> error, String message) throws Exception {
        if (!isLive(taskId, null, false, true)) {
            return false;
        }
        return update("UPDATE tasks SET status=?, result_json=?, error_json=?, status_message=?, "
                        + "last_updated_at=? WHERE task_id=? AND " + NON_TERMINAL,
                status, encodeMap(result), encodeMap(error), message, Instant.now().toString(), taskId) == 1;
    }

    public synchronized boolean requestCancel(String taskId, String owner) {
        return operation(() -> {
            if (!isLive(taskId, owner, true, false)) {
                return false;
            }
            update("UPDATE tasks SET cancel_requested=1, last_updated_at=? WHERE task_id=? AND owner=? AND "
                    + NON_TERMINAL + " AND cancel_requested=0", Instant.now().toString(), taskId, owner);
            return true;
        });
    }

    /** An entire batch is rejected if any key has ever been used for this task. */
    public synchronized boolean setInputRequests(String taskId, Map<String, Object> requests) {
        return operation(() -> transaction(() -> {
            if (!isLive(taskId, null, false, true)) {
                return false;
            }
            Objects.requireNonNull(requests, "requests");
            Map<String, String> serialized = new LinkedHashMap<>();
            for (Map.Entry<String, Object> request : requests.entrySet()) {
                String key = Objects.requireNonNull(request.getKey(), "input key");
                try (PreparedStatement query = prepare("SELECT 1 FROM task_inputs WHERE task_id=? AND key=?", taskId, key);
                     ResultSet rows = query.executeQuery()) {
                    if (rows.next()) {
                        return false;
                    }
                }
                serialized.put(key, JSON.writeValueAsString(request.getValue()));
            }
            for (Map.Entry<String, String> request : serialized.entrySet()) {
                update("INSERT INTO task_inputs(task_id, key, request_json) VALUES (?, ?, ?)",
                        taskId, request.getKey(), request.getValue());
            }
            if (!serialized.isEmpty()) {
                update("UPDATE tasks SET status='input_required', last_updated_at=? WHERE task_id=? AND "
                        + NON_TERMINAL, Instant.now().toString(), taskId);
            }
            return true;
        }));
    }

    public synchronized void acceptInputResponses(String taskId, String owner, Map<String, Object> responses) {
        operation(() -> transaction(() -> {
            if (!isLive(taskId, owner, true, true)) {
                return null;
            }
            Objects.requireNonNull(responses, "responses");
            int changed = 0;
            for (Map.Entry<String, Object> response : responses.entrySet()) {
                // Check before serialization: even unserializable unknown/duplicate values are ignored.
                try (PreparedStatement query = prepare(
                        "SELECT 1 FROM task_inputs WHERE task_id=? AND key=? AND answered=0", taskId, response.getKey());
                     ResultSet rows = query.executeQuery()) {
                    if (!rows.next()) {
                        continue;
                    }
                }
                changed += update("UPDATE task_inputs SET response_json=?, answered=1 "
                                + "WHERE task_id=? AND key=? AND answered=0",
                        JSON.writeValueAsString(response.getValue()), taskId, response.getKey());
            }
            if (changed > 0) {
                update("UPDATE tasks SET last_updated_at=? WHERE task_id=?", Instant.now().toString(), taskId);
            }
            return null;
        }));
    }

    /** Delivers each answer once; answered rows remain as durable deduplication history. */
    public synchronized Map<String, Object> takeInputResponses(String taskId) {
        return operation(() -> transaction(() -> {
            Map<String, Object> responses = new LinkedHashMap<>();
            if (!isLive(taskId, null, false, true)) {
                return responses;
            }
            try (PreparedStatement query = prepare("SELECT key, response_json FROM task_inputs "
                    + "WHERE task_id=? AND answered=1 AND delivered=0 ORDER BY rowid", taskId);
                 ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    responses.put(rows.getString(1), JSON.readValue(rows.getString(2), Object.class));
                }
            }
            int changed = update("UPDATE task_inputs SET delivered=1 WHERE task_id=? AND answered=1 AND delivered=0", taskId);
            int resumed = update("UPDATE tasks SET status='working', last_updated_at=? WHERE task_id=? "
                            + "AND status='input_required' AND NOT EXISTS "
                            + "(SELECT 1 FROM task_inputs WHERE task_id=? AND answered=0)",
                    Instant.now().toString(), taskId, taskId);
            if (changed > 0 && resumed == 0) {
                update("UPDATE tasks SET last_updated_at=? WHERE task_id=?", Instant.now().toString(), taskId);
            }
            return responses;
        }));
    }

    public synchronized boolean isCancelRequested(String taskId) {
        return operation(() -> {
            try (PreparedStatement query = prepare("SELECT * FROM tasks WHERE task_id=?", taskId);
                 ResultSet rows = query.executeQuery()) {
                return rows.next() && !expired(rows, System.currentTimeMillis()) && rows.getBoolean("cancel_requested");
            }
        });
    }

    public synchronized int failInterrupted() {
        return operation(() -> update("UPDATE tasks SET status='failed', error_json=?, status_message=?, "
                        + "last_updated_at=? WHERE " + NON_TERMINAL,
                encodeMap(Map.of("code", -32603, "message", RESTART_MESSAGE)),
                RESTART_MESSAGE, Instant.now().toString()));
    }

    public synchronized int purgeExpired() {
        return operation(() -> transaction(() -> {
            long now = System.currentTimeMillis();
            return update("DELETE FROM tasks WHERE ttl_ms IS NOT NULL AND created_at_ms<=? "
                    + "AND ttl_ms<=?-created_at_ms", now, now);
        }));
    }

    private boolean isLive(String taskId, String owner, boolean checkOwner, boolean requireNonTerminal) throws SQLException {
        try (PreparedStatement query = prepare("SELECT * FROM tasks WHERE task_id=?"
                + (checkOwner ? " AND owner=?" : ""), checkOwner ? new Object[]{taskId, owner} : new Object[]{taskId});
             ResultSet rows = query.executeQuery()) {
            if (!rows.next() || expired(rows, System.currentTimeMillis())) {
                return false;
            }
            String status = rows.getString("status");
            return !requireNonTerminal || "working".equals(status) || "input_required".equals(status);
        }
    }

    private boolean expired(ResultSet rows, long now) throws SQLException {
        long ttl = rows.getLong("ttl_ms");
        if (rows.wasNull()) {
            return false;
        }
        long created = rows.getLong("created_at_ms");
        return now >= created && now - created >= ttl;
    }

    private String encodeMap(Map<String, Object> map) throws Exception {
        return map == null ? null : JSON.writeValueAsString(map);
    }

    private Map<String, Object> decodeMap(String json) throws Exception {
        return json == null ? null : JSON.readValue(json, MAP_TYPE);
    }

    private PreparedStatement prepare(String sql, Object... values) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            return statement;
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
    }

    private int update(String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(sql, values)) {
            return statement.executeUpdate();
        }
    }

    @FunctionalInterface
    private interface Work<T> {
        T run() throws Exception;
    }

    private <T> T operation(Work<T> work) {
        if (closed) {
            throw new IllegalStateException("Task store is closed");
        }
        try {
            return work.run();
        } catch (Exception e) {
            throw new IllegalStateException("SQLite task store operation failed", e);
        }
    }

    private <T> T transaction(Work<T> work) throws Exception {
        connection.setAutoCommit(false);
        Throwable failure = null;
        try {
            T result = work.run();
            connection.commit();
            return result;
        } catch (Exception | Error e) {
            failure = e;
            try {
                connection.rollback();
            } catch (SQLException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException restore) {
                if (failure != null) {
                    failure.addSuppressed(restore);
                } else {
                    throw restore;
                }
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        Exception failure = null;
        AutoCloseable[] resources = {connection, fileLock, lockChannel};
        for (AutoCloseable resource : resources) {
            if (resource != null) {
                try {
                    resource.close();
                } catch (Exception e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
        }
        if (failure != null) {
            throw new IllegalStateException("Cannot close SQLite task store", failure);
        }
    }
}
