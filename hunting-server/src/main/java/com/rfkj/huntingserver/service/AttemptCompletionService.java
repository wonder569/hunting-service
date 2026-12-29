package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** Commits the attempt, its candidates and the parent rollup together. */
@Service
public class AttemptCompletionService {
    private final TaskAttemptRepo attempts;
    private final TaskRepo tasks;
    private final CandidateResultIngestor candidateResults;
    private final TaskQueueService taskQueue;

    public AttemptCompletionService(TaskAttemptRepo attempts, TaskRepo tasks,
                                    CandidateResultIngestor candidateResults, TaskQueueService taskQueue) {
        this.attempts = attempts;
        this.tasks = tasks;
        this.candidateResults = candidateResults;
        this.taskQueue = taskQueue;
    }

    /** Returns false when the attempt is absent or another transition won. Persistence failures propagate. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean finish(Long attemptId, String status, String resultPayload, String errorCode, String reason,
                          Object rawResult) {
        // Read only to identify the parent; the conditional update, not this snapshot, decides the winner.
        TaskAttempt before = attempts.findById(attemptId).orElse(null);
        if (before == null) {
            return false;
        }
        // MQ cancellation and enqueue lock task -> attempt. The database lock survives the CAS's JPA clear.
        // READ_COMMITTED prevents this preliminary read from freezing the later rollup at an older snapshot.
        var task = tasks.lockByTaskId(before.getTaskId());
        if (TaskAttemptStatus.SUCCEEDED.equals(status) && TaskCancelService.requested(task)) {
            // The node has stopped, but cancellation won the parent lock before the result could be committed.
            status = TaskAttemptStatus.CANCELLED;
            resultPayload = null;
            errorCode = "TASK_CANCELLED";
            reason = TaskCancelService.CANCEL_REASON;
        }
        if (attempts.finishIfActive(attemptId, status, resultPayload, errorCode, reason, Instant.now()) == 0) {
            return false;
        }
        TaskAttempt finished = attempts.findById(attemptId)
                .orElseThrow(() -> new IllegalStateException("Missing attempt after completion: " + attemptId));
        if (TaskAttemptStatus.SUCCEEDED.equals(status)) {
            candidateResults.ingestAttempt(finished, rawResult);
        }
        taskQueue.rollupTaskStatus(finished.getTaskId());
        return true;
    }
}
