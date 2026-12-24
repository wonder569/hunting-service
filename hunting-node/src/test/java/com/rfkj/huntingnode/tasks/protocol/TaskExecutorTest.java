package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.tasks.execution.TaskExecution;
import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class TaskExecutorTest {
    @TempDir
    Path directory;

    @Test
    void synchronousBlockingToolIsInterruptedAtExecutionDeadline() {
        try (SqliteTaskStore store = new SqliteTaskStore(directory.resolve("timeout.sqlite"));
             TaskExecutor executor = new TaskExecutor(store, null, 10, 1, Duration.ofMillis(150))) {
            String id = executor.submit("owner", null, ignored -> Mono.fromCallable(() -> {
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return McpAsyncResponse.result(McpSchema.CallToolResult.builder().build());
            })).taskId();
            SqliteTaskStore.Entry failed = await(store, id, "failed");
            assertEquals(-32603, ((Number) failed.error().get("code")).intValue());
            assertTrue(failed.statusMessage().contains("deadline"));
        }
    }

    @Test
    void cooperativeDeadlineCheckRejectsToolThatSwallowsInterrupt() {
        try (SqliteTaskStore store = new SqliteTaskStore(directory.resolve("checkpoint.sqlite"));
             TaskExecutor executor = new TaskExecutor(store, null, 10, 1, Duration.ofMillis(150))) {
            String id = executor.submit("owner", null, ignored -> Mono.fromCallable(() -> {
                long finish = System.nanoTime() + Duration.ofMillis(250).toNanos();
                while (System.nanoTime() < finish) {
                    Thread.interrupted();
                    Thread.onSpinWait();
                }
                TaskExecution.current().checkCancelled();
                return McpAsyncResponse.result(McpSchema.CallToolResult.builder().build());
            })).taskId();
            assertTrue(await(store, id, "failed").statusMessage().contains("deadline"));
        }
    }

    @Test
    void assertionErrorCannotLeaveTaskWorkingForever() {
        try (SqliteTaskStore store = new SqliteTaskStore(directory.resolve("error.sqlite"));
             TaskExecutor executor = new TaskExecutor(store, null, 10, 1, Duration.ofSeconds(2))) {
            String id = executor.submit("owner", null, ignored -> Mono.fromCallable(() -> {
                throw new AssertionError("Script assertion failed");
            })).taskId();
            assertNotNull(await(store, id, "failed").error());
        }
    }

    @Test
    void capacityIsReservedBeforeCreatingTaskAndReleasedWhenWorkerExits() throws Exception {
        try (SqliteTaskStore store = new SqliteTaskStore(directory.resolve("capacity.sqlite"));
             TaskExecutor executor = new TaskExecutor(store, null, 10, 1, Duration.ofSeconds(5))) {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            String first = executor.submit("owner", null, ignored -> Mono.fromCallable(() -> {
                entered.countDown();
                release.await();
                return McpAsyncResponse.result(McpSchema.CallToolResult.builder().build());
            })).taskId();
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                assertThrows(McpException.class, () -> executor.submit("owner", null,
                        ignored -> Mono.just(McpAsyncResponse.result(McpSchema.CallToolResult.builder().build()))));
            } finally {
                release.countDown();
            }
            await(store, first, "completed");
            long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
            while (true) {
                try {
                    String next = executor.submit("owner", null,
                            ignored -> Mono.just(McpAsyncResponse.result(McpSchema.CallToolResult.builder().build())))
                            .taskId();
                    await(store, next, "completed");
                    break;
                } catch (McpException e) {
                    if (System.nanoTime() >= deadline) {
                        throw e;
                    }
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                }
            }
        }
    }

    private SqliteTaskStore.Entry await(SqliteTaskStore store, String id, String status) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        do {
            SqliteTaskStore.Entry entry = store.get(id, "owner");
            if (status.equals(entry.status())) {
                return entry;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Unexpected task status: " + store.get(id, "owner"));
    }
}
