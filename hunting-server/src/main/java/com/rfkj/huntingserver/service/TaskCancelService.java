package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** Durable cancellation intent. MQ has no dependency on the node or platform network paths. */
@Service
public class TaskCancelService {
    public static final String CANCEL_REASON = "用户手动终止智能寻人";
    public static final String TARGET_REACHED_REASON = "已达到目标数量";
    public static final String EXPIRED_REASON = "任务到期，未达到目标数量";
    private final TaskRepo tasks;
    private final TaskAttemptRepo attempts;

    public TaskCancelService(TaskRepo tasks, TaskAttemptRepo attempts) {
        this.tasks = tasks;
        this.attempts = attempts;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordRequest(String taskId, String source, String requestKey, String eventId, String traceId) {
        Task task = tasks.lockByTaskId(taskId);
        if (task == null) {
            // Use the same unique business key and task ID as requested, so simultaneous inserts
            // cannot commit independently. Keep this stub out of the fulfillment scan until hydrated.
            task = new Task();
            task.setTaskId(taskId);
            task.setSource(source);
            task.setMqRequestKey(requestKey);
            task.setEventId(eventId);
            task.setTraceId(traceId);
            task.setTaskType("COLLECT");
            task.setTaskStatus("CANCELLED_BEFORE_REQUEST");
            task.setTargetCount(0);
            task.setFoundCount(0);
            task.setUploadedCount(0);
            task.setCancelRequested(true);
            tasks.saveAndFlush(task);
            return true;
        }
        if (!managed(task) || !source.equals(task.getSource()) || !requestKey.equals(task.getMqRequestKey())) {
            return false;
        }
        if (Boolean.TRUE.equals(task.getCancelRequested())) {
            return true;
        }
        if (!("PENDING".equals(task.getTaskStatus()) || "RUNNING".equals(task.getTaskStatus()))
                || "completed".equals(task.getCallbackStatus()) || "failed".equals(task.getCallbackStatus())) {
            return false;
        }
        task.setCancelRequested(true);
        attempts.cancelNotStarted(taskId, CANCEL_REASON, Instant.now());
        return true;
    }

    public Task findTask(String taskId) {
        return tasks.findByTaskId(taskId);
    }

    /** Queue/dispatcher pre-start guard; only requested(task) authorizes user cancellation of running work. */
    public static String notStartedStopReason(Task task, Instant now) {
        if (!managed(task)) {
            return null;
        }
        if (requested(task)) {
            return CANCEL_REASON;
        }
        if (task.getTargetCount() != null && task.getTargetCount() > 0 && task.getUploadedCount() != null
                && task.getUploadedCount() >= task.getTargetCount()) {
            return TARGET_REACHED_REASON;
        }
        return task.getTaskEndTime() != null && !task.getTaskEndTime().isAfter(now) ? EXPIRED_REASON : null;
    }

    public static boolean requested(Task task) {
        return managed(task) && Boolean.TRUE.equals(task.getCancelRequested());
    }

    public static boolean managed(Task task) {
        return task != null && "COLLECT".equals(task.getTaskType()) && task.getMqRequestKey() != null;
    }
}
