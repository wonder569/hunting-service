package com.rfkj.huntingserver.utils;

import org.springframework.beans.factory.annotation.Qualifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

@Slf4j
@Component
public class ThreadPoolTaskUtil {

    private final ThreadPoolTaskExecutor executor;

    public ThreadPoolTaskUtil(
            @Qualifier("huntingTaskExecutor") ThreadPoolTaskExecutor executor) {
        this.executor = executor;
    }

    /**
     * Run all tasks concurrently and return results in the same order as the input tasks.
     * If submission or execution fails, outstanding tasks are cancelled and the failure is surfaced.
     */
    public <T> List<T> invokeAll(Collection<? extends Callable<T>> tasks) throws InterruptedException {
        Objects.requireNonNull(tasks, "tasks must not be null");
        List<? extends Callable<T>> taskList = List.copyOf(tasks);
        List<Future<T>> futures = new ArrayList<>(taskList.size());

        try {
            for (Callable<T> task : taskList) {
                futures.add(executor.submit(task));
            }

            List<T> results = new ArrayList<>(futures.size());
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } catch (InterruptedException error) {
            cancelAll(futures);
            Thread.currentThread().interrupt();
            throw error;
        } catch (ExecutionException error) {
            cancelAll(futures);
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error taskError) {
                throw taskError;
            }
            throw new IllegalStateException("Hunting task failed", cause);
        } catch (RuntimeException error) {
            cancelAll(futures);
            throw error;
        }
    }

    public void executeAll(Collection<? extends Runnable> tasks) {
        Objects.requireNonNull(tasks, "tasks must not be null");
        List<? extends Runnable> taskList = List.copyOf(tasks);
        List<Future<?>> futures = new ArrayList<>(taskList.size());

        try {
            for (Runnable task : taskList) {
                futures.add(executor.submit(() -> {
                    try {
                        task.run();
                    } catch (RuntimeException | Error error) {
                        log.error("Asynchronous hunting task failed", error);
                        throw error;
                    }
                }));
            }
        } catch (RuntimeException error) {
            cancelAll(futures);
            throw error;
        }
    }

    private static void cancelAll(List<? extends Future<?>> futures) {
        for (Future<?> future : futures) {
            future.cancel(true);
        }
    }
}
