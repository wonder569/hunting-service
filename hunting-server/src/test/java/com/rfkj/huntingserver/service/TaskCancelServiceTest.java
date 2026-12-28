package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.mq.HuntingMessage;
import com.rfkj.huntingserver.mq.RocketMqProperties;
import com.rfkj.huntingserver.mq.TalentHuntingMessageHandler;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.RocketMqInboxRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskCancelServiceTest {
    private final TaskRepo tasks = mock(TaskRepo.class);
    private final TaskAttemptRepo attempts = mock(TaskAttemptRepo.class);
    private final TaskCancelService service = new TaskCancelService(tasks, attempts);

    @Test
    void earlyCancelHydratesWithRealTargetWithoutClearingCancelFlag() throws Exception {
        var row = new AtomicReference<Task>();
        when(tasks.lockByTaskId("upstream-1")).thenAnswer(call -> row.get());
        when(tasks.saveAndFlush(any(Task.class))).thenAnswer(call -> {
            Task task = call.getArgument(0);
            row.set(task);
            return task;
        });
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        var properties = new RocketMqProperties();
        properties.setConsumerGroup("test-group");
        assertEquals("requested || cancelled", properties.subscriptionTags());
        var handler = new TalentHuntingMessageHandler(mock(RocketMqInboxRepo.class), tasks, properties,
                new TransactionTemplate(manager), service);
        handler.handle(event("cancelled", "c-1", "{\"task_id\":\"upstream-1\"}"));
        assertTrue(row.get().getCancelRequested());
        assertEquals("CANCELLED_BEFORE_REQUEST", row.get().getTaskStatus());
        assertNull(row.get().getParamsPayload());
        handler.handle(event("requested", "r-1", """
                {"task_id":"upstream-1","jd_id":"jd-1","owner_id":"owner-1",
                 "hunting_condition":{"metaData":{"recruitmentMax":10,"taskEndTime":"2030-01-01"}}}
                """));
        assertTrue(row.get().getCancelRequested());
        assertEquals(10, row.get().getTargetCount());
        assertEquals("r-1", row.get().getEventId());
        assertEquals(LocalDate.of(2030, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant(), row.get().getTaskEndTime());
        assertThrows(com.rfkj.huntingserver.web.ApiException.class, () -> new TaskQueueService(attempts, tasks, mock(ChannelRepo.class))
                .enqueue(new com.rfkj.huntingserver.dto.TaskAttemptRequest("upstream-1", 1, "collect", Map.of(), null, null)));
        verifyNoInteractions(attempts);
        verify(manager, times(2)).commit(any());
    }

    @Test
    void cancellationDoesNotTouchOtherSourcesOrNonMqCollectTasks() {
        Task row = task(null);
        when(tasks.lockByTaskId("upstream-1")).thenReturn(row);
        assertFalse(service.recordRequest("upstream-1", "platform", "key", "e", "trace"));
        row.setMqRequestKey("other-key");
        assertFalse(service.recordRequest("upstream-1", "platform", "key", "e", "trace"));
        assertFalse(row.getCancelRequested());
        verifyNoInteractions(attempts);
        row.setMqRequestKey("key");
        row.setSource("platform");
        assertTrue(service.recordRequest("upstream-1", "platform", "key", "e", "trace"));
        assertTrue(service.recordRequest("upstream-1", "platform", "key", "e2", "trace"));
        assertTrue(row.getCancelRequested());
        verify(attempts, times(1)).cancelNotStarted(eq("upstream-1"), eq(TaskCancelService.CANCEL_REASON), any());
    }

    @Test
    void rollupLeavesMqStatusToOrchestratorButStillRollsUpOrdinaryAttempts() {
        Task row = task("key");
        when(tasks.lockByTaskId("upstream-1")).thenReturn(row);
        var done = new TaskAttempt();
        done.setStatus(TaskAttemptStatus.SUCCEEDED);
        when(attempts.findByTaskIdOrderByIdAsc("upstream-1")).thenReturn(List.of(done));
        var queue = new TaskQueueService(attempts, tasks, mock(ChannelRepo.class));
        queue.rollupTaskStatus("upstream-1");
        assertEquals("PENDING", row.getTaskStatus());
        verifyNoInteractions(attempts);
        row.setMqRequestKey(null);
        queue.rollupTaskStatus("upstream-1");
        assertEquals("SUCCESS", row.getTaskStatus());
    }

    private static Task task(String key) {
        var task = new Task();
        task.setTaskId("upstream-1");
        task.setTaskType("COLLECT");
        task.setTaskStatus("PENDING");
        task.setMqRequestKey(key);
        return task;
    }

    private static HuntingMessage event(String type, String eventId, String payload) {
        String body = """
                {"source":"agent-platform","version":1,"event_id":"%s","event_type":"talent.hunting.%s",
                 "occurred_at":"2026-11-03T01:44:59.374532Z","payload":%s}
                """.formatted(eventId, type, payload);
        return new HuntingMessage(eventId, "talent-hunting", type, List.of(), Map.of(),
                body.getBytes(StandardCharsets.UTF_8), 1);
    }
}
