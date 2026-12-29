package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.TaskQueueProperties;
import com.rfkj.huntingserver.entity.ScheduledTask;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.mcpclient.McpClient;
import com.rfkj.huntingserver.mcpclient.McpClientManage;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.ScheduledTaskLogRepo;
import com.rfkj.huntingserver.repo.ScheduledTaskRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.scheduling.GroovyEngine;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import com.rfkj.huntingserver.scheduling.GroovyTaskServices;
import com.rfkj.huntingserver.scheduling.ScheduledTaskExecutor;
import com.rfkj.huntingserver.scheduling.TaskDispatcher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CandidateResultWiringTest {
    @Test
    void dispatcherPassesRawResultWithTruncatedDisplayPayloadToCompletionService() {
        var attempts = mock(TaskAttemptRepo.class);
        var clients = mock(NodeMcpClients.class);
        var completion = mock(AttemptCompletionService.class);
        var dispatcher = new TaskDispatcher(attempts, mock(AccountRepo.class), mock(EdgeNodeRepo.class),
                clients, mock(TaskQueueService.class), new TaskQueueProperties(), mock(TaskCancelService.class), completion);
        var attempt = new TaskAttempt();
        attempt.setId(1L);
        attempt.setStatus(TaskAttemptStatus.SUBMITTED);
        attempt.setToolName("collect");
        attempt.setAccountId(2);
        attempt.setTaskId("queued");
        var result = Map.of("candidates", List.of(Map.of("candidateName", "candidate", "candidateDescription", "x".repeat(18000))));
        when(attempts.findById(1L)).thenReturn(Optional.of(attempt));
        when(attempts.markRunning(eq(1L), any())).thenReturn(1);
        when(attempts.stageResult(eq(1L), contains("candidateDescription"))).thenReturn(1);
        when(clients.callToolForAccount(null, 2, "collect", Map.of())).thenReturn(result);

        ReflectionTestUtils.invokeMethod(dispatcher, "runAttempt", 1L);

        verify(completion).finish(eq(1L), eq(TaskAttemptStatus.SUCCEEDED), contains("truncated"),
                isNull(), isNull(), same(result));
        verify(attempts, never()).finishIfActive(any(), any(), any(), any(), any(), any());
    }

    @Test
    void scheduledExecutorPassesRawResultAndItsPersistedRunId() throws Exception {
        var tasks = mock(ScheduledTaskRepo.class);
        var engine = mock(GroovyEngine.class);
        var taskService = mock(TaskService.class);
        var ingestor = mock(CandidateResultIngestor.class);
        var executor = new ScheduledTaskExecutor(tasks, mock(ScheduledTaskLogRepo.class), engine,
                mock(GroovyTaskServices.class), new GroovySchedulerProperties(), taskService, mock(McpClient.class),
                mock(McpClientManage.class), mock(NodeMcpClients.class), mock(TaskQueueService.class), ingestor);
        var task = new ScheduledTask();
        task.setEnabled(true);
        task.setId(1);
        var result = Map.of("candidates", List.of(Map.of("candidateName", "candidate")));
        when(tasks.findById(1)).thenReturn(Optional.of(task));
        when(engine.execute(eq(task), anyMap(), any())).thenReturn(result);
        executor.execute(1, false);
        var capture = ArgumentCaptor.forClass(Task.class);
        var inOrder = inOrder(taskService, ingestor);
        inOrder.verify(taskService).create(capture.capture());
        assertNotNull(capture.getValue().getTaskId());
        inOrder.verify(ingestor).ingestScheduled(eq(capture.getValue().getTaskId()), same(result));
    }
}
