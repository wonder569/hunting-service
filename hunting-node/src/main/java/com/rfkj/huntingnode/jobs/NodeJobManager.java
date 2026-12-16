package com.rfkj.huntingnode.jobs;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 节点唯一的执行槽与异步作业注册表。
 *
 * <p>节点不保存业务任务队列：执行槽已被占用时直接抛出 {@link NodeBusyException}，
 * 由服务端任务队列稍后重试。同步工具调用和异步作业共用这一个执行槽，保证同一个节点
 * 同一时刻只执行一个工具任务。作业控制（查询/取消）不经过本执行槽。</p>
 */
@Component
public class NodeJobManager {

    private static final Logger log = LoggerFactory.getLogger(NodeJobManager.class);
    private static final ThreadLocal<JobState> CURRENT_JOB = new ThreadLocal<>();

    private final ThreadPoolExecutor executor;
    private final Map<String, JobState> jobs = new ConcurrentHashMap<>();
    private final Map<String, String> jobKeys = new ConcurrentHashMap<>();
    private final Object submitLock = new Object();
    private final long resultRetentionMillis;

    public NodeJobManager(@Value("${hunting.jobs.result-retention-minutes:60}") long retentionMinutes) {
        this.resultRetentionMillis = Math.max(1, retentionMinutes) * 60_000L;
        this.executor = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new SynchronousQueue<>(),
                runnable -> {
                    Thread thread = new Thread(runnable, "node-tool-worker");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * 同步工具调用：占用同一执行槽并等待结果。若节点正忙则直接失败，不排队。
     */
    public Object runSync(Callable<Object> action) {
        if (action == null) {
            throw new IllegalArgumentException("工具动作不能为空");
        }
        Future<Object> future;
        try {
            future = executor.submit(action);
        } catch (RejectedExecutionException e) {
            throw new NodeBusyException("节点正在执行其他任务，当前没有空闲执行槽");
        }
        try {
            return future.get();
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待节点执行被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause == null ? "节点执行失败" : cause.getMessage(), cause);
        }
    }

    /**
     * 提交异步作业。jobKey 可选，用于提交超时后的幂等重试；重复的 jobKey 返回已有作业。
     */
    public JobView submit(String jobKey, Callable<Object> action) {
        if (action == null) {
            throw new IllegalArgumentException("作业动作不能为空");
        }
        String key = normalizeKey(jobKey);
        synchronized (submitLock) {
            pruneExpired();
            if (key != null) {
                String existingJobId = jobKeys.get(key);
                if (existingJobId != null) {
                    JobState existing = jobs.get(existingJobId);
                    if (existing != null) {
                        return existing.view();
                    }
                    jobKeys.remove(key, existingJobId);
                }
            }
            String jobId = UUID.randomUUID().toString();
            JobState job = new JobState(jobId, key, action);
            jobs.put(jobId, job);
            if (key != null) {
                jobKeys.put(key, jobId);
            }
            try {
                executor.execute(() -> runJob(job));
            } catch (RejectedExecutionException e) {
                jobs.remove(jobId, job);
                if (key != null) {
                    jobKeys.remove(key, jobId);
                }
                throw new NodeBusyException("节点正在执行其他任务，当前没有空闲执行槽");
            }
            return job.view();
        }
    }

    public JobView find(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return null;
        }
        JobState job = jobs.get(jobId);
        return job == null ? null : job.view();
    }

    public boolean cancel(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return false;
        }
        JobState job = jobs.get(jobId);
        return job != null && job.requestCancel();
    }

    /**
     * 供 Groovy 长任务脚本检查：{@code jobContext.isCancelled()}。
     * 取消是协作式的，节点不会强杀正在操作浏览器的线程。
     */
    public boolean isCancelled() {
        JobState job = CURRENT_JOB.get();
        return job != null && job.cancelRequested;
    }

    private void runJob(JobState job) {
        CURRENT_JOB.set(job);
        try {
            Object result = job.action.call();
            job.complete(result);
        } catch (Throwable e) {
            job.fail(e);
            log.warn("节点异步作业失败 jobId={}", job.jobId, e);
            if (e instanceof VirtualMachineError error) {
                throw error;
            }
        } finally {
            CURRENT_JOB.remove();
        }
    }

    private void pruneExpired() {
        long now = System.currentTimeMillis();
        for (JobState job : jobs.values()) {
            if (job.finishedAt > 0 && now - job.finishedAt > resultRetentionMillis) {
                if (jobs.remove(job.jobId, job) && job.jobKey != null) {
                    jobKeys.remove(job.jobKey, job.jobId);
                }
            }
        }
    }

    private static String normalizeKey(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public record JobView(String jobId,
                          String jobKey,
                          String status,
                          boolean cancelRequested,
                          Object result,
                          String error,
                          long startedAt,
                          long finishedAt) {
    }

    private static final class JobState {

        private static final String RUNNING = "RUNNING";
        private static final String SUCCEEDED = "SUCCEEDED";
        private static final String FAILED = "FAILED";
        private static final String CANCELLED = "CANCELLED";

        private final String jobId;
        private final String jobKey;
        private final Callable<Object> action;
        private final long startedAt;
        private volatile String status = RUNNING;
        private volatile Object result;
        private volatile String error;
        private volatile long finishedAt;
        private volatile boolean cancelRequested;

        private JobState(String jobId, String jobKey, Callable<Object> action) {
            this.jobId = jobId;
            this.jobKey = jobKey;
            this.action = action;
            this.startedAt = System.currentTimeMillis();
        }

        private synchronized void complete(Object result) {
            this.result = result;
            this.status = cancelRequested ? CANCELLED : SUCCEEDED;
            this.finishedAt = System.currentTimeMillis();
        }

        private synchronized void fail(Throwable throwable) {
            String message = throwable == null ? "作业执行失败"
                    : throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
            this.error = message.length() <= 16_000 ? message : message.substring(0, 16_000) + "\n[已截断]";
            this.status = cancelRequested ? CANCELLED : FAILED;
            this.finishedAt = System.currentTimeMillis();
        }

        private synchronized boolean requestCancel() {
            if (!RUNNING.equals(status)) {
                return false;
            }
            cancelRequested = true;
            return true;
        }

        private synchronized JobView view() {
            return new JobView(jobId, jobKey, status, cancelRequested, result, error, startedAt, finishedAt);
        }
    }
}
