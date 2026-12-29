package com.rfkj.huntingnode.tasks.execution;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.tasks.protocol.TaskResults;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpAsyncNotifier;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

public final class TaskExecutor implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(TaskExecutor.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final SqliteTaskStore store;
    private final Long ttlMs;
    private final long pollIntervalMs;
    private final Duration executionTimeout;
    private final Semaphore capacity;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final java.util.concurrent.ScheduledExecutorService deadlines =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("task-deadlines").factory());
    private final Map<String, FutureTask<Void>> running = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public TaskExecutor(SqliteTaskStore store, Long ttlMs, long pollIntervalMs, int maxConcurrent,
                        Duration executionTimeout) {
        this.store = store;
        this.ttlMs = ttlMs;
        this.pollIntervalMs = pollIntervalMs;
        this.capacity = new Semaphore(maxConcurrent);
        this.executionTimeout = executionTimeout;
        store.failInterrupted();
    }

    /** A replay does not reserve worker capacity. */
    public TaskResults.TaskResult replaySubmission(String owner, String key) {
        SqliteTaskStore.Submission prior = store.findSubmission(owner, key);
        return prior == null ? null : submissionResult(prior);
    }

    public TaskResults.TaskResult submit(String owner, McpRequestContext context,
            Function<Map<String, Object>, Mono<? extends McpAsyncResponse<? extends McpSchema.Result>>> operation) {
        return submit(owner, context, null, operation);
    }

    public synchronized TaskResults.TaskResult submit(String owner, McpRequestContext context, String key,
            Function<Map<String, Object>, Mono<? extends McpAsyncResponse<? extends McpSchema.Result>>> operation) {
        if (key != null) {
            // Recheck under the submit lock: a concurrent call may have registered the key.
            TaskResults.TaskResult prior = replaySubmission(owner, key);
            if (prior != null) {
                return prior;
            }
        }
        if (closed || !capacity.tryAcquire()) {
            throw new McpException(-32603, "Node task execution capacity unavailable");
        }
        SqliteTaskStore.Entry entry;
        try {
            if (key == null) {
                entry = store.create(owner, ttlMs, pollIntervalMs);
            } else {
                SqliteTaskStore.Submission submission = store.createOrGetSubmission(owner, key, ttlMs, pollIntervalMs);
                if (!submission.created()) {
                    TaskResults.TaskResult prior = submissionResult(submission);
                    capacity.release();
                    return prior;
                }
                entry = submission.task();
            }
        } catch (RuntimeException e) {
            capacity.release();
            throw e;
        }
        FutureTask<Void> work = new FutureTask<>(() -> {
            run(entry.taskId(), owner, context, operation);
            return null;
        });
        running.put(entry.taskId(), work);
        try {
            workers.execute(work);
        } catch (RuntimeException e) {
            running.remove(entry.taskId());
            capacity.release();
            store.fail(entry.taskId(), Map.of("code", -32603, "message", "Task executor unavailable"),
                    "Task executor unavailable");
            throw e;
        }
        return TaskResults.created(entry);
    }

    private static TaskResults.TaskResult submissionResult(SqliteTaskStore.Submission submission) {
        if (submission.task() == null) {
            throw McpException.invalidParams("Task for hunting/submissionKey has expired");
        }
        return TaskResults.created(submission.task());
    }

    private void run(String taskId, String owner, McpRequestContext context,
            Function<Map<String, Object>, Mono<? extends McpAsyncResponse<? extends McpSchema.Result>>> operation) {
        long deadline = System.nanoTime() + executionTimeout.toNanos();
        TaskExecution execution = new TaskExecution(taskId, owner, store, context, deadline);
        Thread worker = Thread.currentThread();
        java.util.concurrent.ScheduledFuture<?> timeout = deadlines.schedule(() -> {
            try {
                store.fail(taskId, Map.of("code", -32603, "message", "Task execution deadline exceeded"),
                        "Task execution deadline exceeded; external side effects may have occurred");
            } finally {
                worker.interrupt();
            }
        }, executionTimeout.toNanos(), TimeUnit.NANOSECONDS);
        TaskExecution.bind(execution);
        try {
            Map<String, Object> continuation = Map.of();
            while (true) {
                execution.checkCancelled();
                Duration remaining = Duration.ofNanos(Math.max(1, deadline - System.nanoTime()));
                McpAsyncResponse<? extends McpSchema.Result> response = operation.apply(continuation).block(remaining);
                McpSchema.Result result;
                if (response instanceof McpAsyncResponse.Result<?> immediate) {
                    result = (McpSchema.Result) immediate.result();
                } else if (response instanceof McpAsyncResponse.Streaming<?> streaming) {
                    result = (McpSchema.Result) streaming.body().run(new McpAsyncNotifier() {
                        @Override
                        public Mono<Void> progress(double progress, Double total, String message) {
                            return Mono.empty();
                        }
                        @Override
                        public Mono<Void> notify(String method, Object params) {
                            return Mono.error(new McpException(-32603,
                                    "Request-scoped notifications are not supported on tasks"));
                        }
                    }).block(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
                } else {
                    throw new McpException(-32603, "Task handler returned no response");
                }
                execution.checkCancelled();
                if (result instanceof McpSchema.InputRequired input) {
                    Map<String, Object> responses = execution.requestInput(input.inputRequests());
                    Map<String, Object> next = new java.util.LinkedHashMap<>();
                    next.put("inputResponses", responses);
                    next.put("requestState", input.requestState());
                    continuation = next;
                    continue;
                }
                if (!(result instanceof McpSchema.CallToolResult)) {
                    throw new McpException(-32603, "Task handler returned an invalid tool result");
                }
                store.complete(taskId, JSON.convertValue(result, new TypeReference<Map<String, Object>>() {}));
                break;
            }
        } catch (Throwable e) {
            Thread.interrupted();
            if (closed) {
                return;
            }
            if (System.nanoTime() >= deadline) {
                store.fail(taskId, Map.of("code", -32603, "message", "Task execution deadline exceeded"),
                        "Task execution deadline exceeded; external side effects may have occurred");
            } else if (e instanceof CancellationException || store.isCancelRequested(taskId)) {
                store.cancel(taskId);
            } else if (e instanceof McpException protocol) {
                store.fail(taskId, JSON.convertValue(protocol.error(), new TypeReference<Map<String, Object>>() {}),
                        protocol.getMessage());
            } else {
                log.error("Task execution failed: {}", taskId, e);
                store.fail(taskId, Map.of("code", -32603, "message", "Internal task execution error"),
                        "Internal task execution error");
            }
        } finally {
            timeout.cancel(false);
            TaskExecution.clear();
            running.remove(taskId);
            capacity.release();
        }
    }

    /** A deadline can mark SQLite terminal before the tool worker finishes unwinding. */
    public boolean isExecuting(String taskId) {
        return running.containsKey(taskId);
    }

    public void cancel(String taskId, String owner) {
        if (!store.requestCancel(taskId, owner)) {
            throw McpException.invalidParams("Task not found or expired");
        }
    }

    public void maintain() {
        store.purgeExpired();
    }

    @Override
    public synchronized void close() {
        closed = true;
        workers.shutdown();
        boolean interrupted = false;
        try {
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                workers.shutdownNow();
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    log.warn("Task workers did not terminate; unfinished tasks will fail on next startup");
                }
            }
        } catch (InterruptedException e) {
            interrupted = true;
            workers.shutdownNow();
        }
        deadlines.shutdownNow();
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
