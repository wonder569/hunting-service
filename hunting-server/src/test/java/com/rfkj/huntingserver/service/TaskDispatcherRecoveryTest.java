package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.TaskQueueProperties;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.mcpclient.NodeTransportException;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.scheduling.TaskDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskDispatcherRecoveryTest {
    private final TaskAttemptRepo attempts = mock(TaskAttemptRepo.class);
    private final NodeMcpClients node = mock(NodeMcpClients.class);
    private final AttemptCompletionService completion = mock(AttemptCompletionService.class);
    private final TaskCancelService cancellations = mock(TaskCancelService.class);
    private final TaskQueueProperties properties = new TaskQueueProperties();
    private final TaskDispatcher dispatcher = new TaskDispatcher(attempts, mock(AccountRepo.class),
            mock(EdgeNodeRepo.class), node, mock(TaskQueueService.class), properties, cancellations, completion);

    @Test
    void restartFindsOriginalSubmissionWithoutCallingToolAgain() {
        var attempt = running("submit:stable-key");
        managed();
        when(node.findSubmittedTask(7, "stable-key")).thenReturn(new NodeMcpClients.NodeTask("node-task", null));
        when(attempts.bindNodeTask(1L, "submit:stable-key", "node-task")).thenReturn(1);
        when(node.getTask(7, "node-task")).thenReturn(new NodeMcpClients.NodeTaskStatus("failed", "clear failure", null, false));
        ReflectionTestUtils.invokeMethod(dispatcher, "runAttempt", attempt.getId());
        verify(node, never()).submitTask(anyInt(), anyInt(), anyString(), anyMap(), any());
        verify(completion).finish(1L, "FAILED", null, "TOOL_FAILED", "clear failure", null);
    }

    @Test
    void unavailableNodePastConfirmationDeadlineGoesToReview() {
        var attempt = running("node-task");
        attempt.setStartedAt(Instant.now().minusSeconds(600));
        properties.setMaxJobSeconds(1);
        properties.setNodeConfirmationSeconds(1);
        managed();
        when(node.getTask(7, "node-task")).thenThrow(new NodeTransportException("unavailable", null));
        ReflectionTestUtils.invokeMethod(dispatcher, "runAttempt", attempt.getId());
        verify(node).getTask(7, "node-task");
        verify(completion).finish(eq(1L), eq("NEEDS_REVIEW"), isNull(), eq("OUTCOME_UNKNOWN"), anyString(), isNull());
    }

    @Test
    void persistedUnknownChatResultIsNotSuccessfulOrReplayed() {
        var attempt = running(null);
        attempt.setToolName("qcwy_chat_start");
        attempt.setErrorCode("RESULT_PENDING");
        attempt.setResultPayload("{\"code\":504,\"status\":\"SUBMISSION_UNKNOWN\"}");
        ReflectionTestUtils.invokeMethod(dispatcher, "runAttempt", attempt.getId());
        verifyNoInteractions(node);
        verify(completion).finish(eq(1L), eq("NEEDS_REVIEW"), contains("SUBMISSION_UNKNOWN"),
                eq("SUBMISSION_UNKNOWN"), anyString(), isNull());
    }

    @Test
    void ordinaryTransportFailureDoesNotRequeueSideEffects() {
        var attempt = running(null);
        attempt.setStatus(TaskAttemptStatus.SUBMITTED);
        when(attempts.markRunning(eq(1L), any())).thenReturn(1);
        when(node.callToolForAccount(7, 2, "collect", Map.of())).thenThrow(new NodeTransportException("lost", null));
        ReflectionTestUtils.invokeMethod(dispatcher, "runAttempt", attempt.getId());
        verify(attempts, never()).requeueIfActive(anyLong(), anyString(), any());
        verify(completion).finish(eq(1L), eq("NEEDS_REVIEW"), isNull(), eq("OUTCOME_UNKNOWN"), anyString(), isNull());
    }

    private void managed() {
        Task task = new Task();
        task.setTaskType("COLLECT");
        task.setTaskStatus("RUNNING");
        task.setMqRequestKey("mq");
        when(cancellations.findTask("business")).thenReturn(task);
    }

    private TaskAttempt running(String jobId) {
        var attempt = new TaskAttempt();
        attempt.setId(1L);
        attempt.setTaskId("business");
        attempt.setNodeId(7);
        attempt.setAccountId(2);
        attempt.setStatus(TaskAttemptStatus.RUNNING);
        attempt.setToolName("collect");
        attempt.setStartedAt(Instant.now());
        attempt.setJobId(jobId);
        when(attempts.findById(1L)).thenReturn(Optional.of(attempt));
        return attempt;
    }
}
