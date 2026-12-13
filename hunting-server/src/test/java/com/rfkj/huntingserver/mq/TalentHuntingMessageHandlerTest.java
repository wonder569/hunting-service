package com.rfkj.huntingserver.mq;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TalentHuntingMessageHandlerTest {
    private final RocketMqInboxRepo inbox = mock(RocketMqInboxRepo.class);
    private final TaskRepo tasks = mock(TaskRepo.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final RocketMqProperties properties = new RocketMqProperties();
    private final String body = """
            {"source":"agent-platform","version":1,"event_id":"event-1",
             "event_type":"talent.hunting.requested","trace_id":"-","occurred_at":"2026-11-03T01:44:59.374532Z",
             "payload":{"jd_id":"jd-1","task_id":"task-1","owner_id":"owner-1",
               "hunting_condition":{"ageMax":null,"skills":["Office","Axure"],"industry":["证券"],
                 "metaData":{"trace_id":"jd-1","recruitmentMax":10,"requirements":"产品经理\\n"},
                 "workYearMin":3,"expectedWork":["产品经理"]}}}
            """;
    TalentHuntingMessageHandler handler() {
        properties.setConsumerGroup("server-agent-hunting");
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(mock(TransactionStatus.class));
        return new TalentHuntingMessageHandler(inbox, tasks, properties, new TransactionTemplate(manager));
    }
    HuntingMessage message(String json) { return new HuntingMessage("msg-1", "talent-hunting", null, List.of(), Map.of(), json.getBytes(StandardCharsets.UTF_8), 1); }
    @Test void mapsRequestAndCommitsReceiptAndTask() throws Exception {
        handler().handle(message(body));
        var task = org.mockito.ArgumentCaptor.forClass(Task.class); verify(tasks).saveAndFlush(task.capture());
        assertEquals("task-1", task.getValue().getTaskId()); assertEquals("jd-1", task.getValue().getTraceId());
        assertEquals("owner-1", task.getValue().getOwnerId()); assertEquals(10, task.getValue().getTargetCount());
        assertEquals("PENDING", task.getValue().getTaskStatus()); assertEquals("COLLECT", task.getValue().getTaskType());
        assertTrue(task.getValue().getParamsPayload().contains("Axure")); assertTrue(task.getValue().getParamsPayload().contains("ageMax"));
        var receipt = org.mockito.ArgumentCaptor.forClass(RocketMqInboxMessage.class); verify(inbox).saveAndFlush(receipt.capture());
        assertEquals("ACCEPTED", receipt.getValue().getStatus()); verify(manager).commit(any());
    }
    @Test void repeatedEventDoesNotCreateTask() throws Exception {
        when(inbox.existsByDedupKey(anyString())).thenReturn(true); handler().handle(message(body));
        verify(tasks, never()).saveAndFlush(any()); verify(inbox, never()).saveAndFlush(any());
    }
    @Test void differentEventForExistingTaskDoesNotResetIt() throws Exception {
        when(tasks.existsByTaskId("task-1")).thenReturn(true); handler().handle(message(body));
        verify(tasks, never()).saveAndFlush(any());
        var receipt = org.mockito.ArgumentCaptor.forClass(RocketMqInboxMessage.class); verify(inbox).saveAndFlush(receipt.capture());
        assertEquals("DUPLICATE", receipt.getValue().getStatus());
    }
    @Test void invalidMessageIsDurablyRejected() throws Exception {
        handler().handle(message("not-json"));
        var receipt = org.mockito.ArgumentCaptor.forClass(RocketMqInboxMessage.class); verify(inbox).saveAndFlush(receipt.capture());
        assertEquals("REJECTED", receipt.getValue().getStatus()); verifyNoInteractions(tasks);
    }
    @Test void unknownEventIsIgnoredAndRetained() throws Exception {
        handler().handle(message(body.replace("talent.hunting.requested", "talent.other")));
        var receipt = org.mockito.ArgumentCaptor.forClass(RocketMqInboxMessage.class); verify(inbox).saveAndFlush(receipt.capture());
        assertEquals("IGNORED", receipt.getValue().getStatus()); verifyNoInteractions(tasks);
    }
    @Test void persistenceFailureRollsBackAndPropagatesForRetry() {
        when(tasks.saveAndFlush(any())).thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class, () -> handler().handle(message(body)));
        verify(manager).rollback(any()); verify(inbox, never()).saveAndFlush(any());
    }
    @Test void parserRejectsWrongVersionAndInvalidTarget() {
        var parser = new TalentHuntingEventParser();
        assertThrows(IllegalArgumentException.class, () -> parser.parse(body.replace("\"version\":1", "\"version\":2").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(body.replace("\"recruitmentMax\":10", "\"recruitmentMax\":-1").getBytes(StandardCharsets.UTF_8)));
    }
}
