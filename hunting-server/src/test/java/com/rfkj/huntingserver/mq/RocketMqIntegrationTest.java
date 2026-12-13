package com.rfkj.huntingserver.mq;

import org.junit.jupiter.api.Test;
import org.apache.rocketmq.client.apis.*;
import org.apache.rocketmq.client.apis.consumer.*;
import org.apache.rocketmq.client.apis.message.*;
import org.apache.rocketmq.client.apis.producer.*;
import org.springframework.dao.DataIntegrityViolationException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RocketMqIntegrationTest {
    RocketMqProperties properties() {
        var p = new RocketMqProperties(); p.setEndpoints("193.112.24.251:8081");
        p.setTopic("talent-hunting"); p.setConsumerGroup("server-agent-hunting"); return p;
    }
    MessageView message() {
        var m = mock(MessageView.class); var id = mock(MessageId.class); when(id.toString()).thenReturn("message-1");
        when(m.getMessageId()).thenReturn(id); when(m.getTopic()).thenReturn("talent-hunting");
        when(m.getBody()).thenReturn(ByteBuffer.wrap("中文".getBytes(StandardCharsets.UTF_8)).asReadOnlyBuffer());
        when(m.getTag()).thenReturn(Optional.of("test")); when(m.getKeys()).thenReturn(List.of("key-1"));
        when(m.getProperties()).thenReturn(Map.of("traceId", "trace-1")); when(m.getDeliveryAttempt()).thenReturn(1); return m;
    }
    @Test void listenerAcknowledgesOnlyAfterHandlerSucceeds() throws Exception {
        var handler = mock(HuntingMessageHandler.class); var listener = new HuntingMessageListener(handler);
        assertEquals(ConsumeResult.SUCCESS, listener.consume(message())); verify(handler).handle(any());
        doThrow(new IllegalStateException("database unavailable")).when(handler).handle(any());
        assertEquals(ConsumeResult.FAILURE, listener.consume(message()));
    }
    @Test void payloadIsCopiedWithoutChangingSdkBuffer() {
        var view = message(); var buffer = view.getBody(); var result = HuntingMessage.from(view);
        assertEquals(0, buffer.position()); assertEquals("中文", new String(result.body(), StandardCharsets.UTF_8));
        byte[] copy = result.body(); copy[0] = 0; assertNotEquals(copy[0], result.body()[0]);
    }
    @Test void inboxPersistsBinaryPayloadAndMetadata() throws Exception {
        var repo = mock(RocketMqInboxRepo.class); var handler = new InboxHuntingMessageHandler(repo, properties());
        handler.handle(HuntingMessage.from(message()));
        var captor = org.mockito.ArgumentCaptor.forClass(RocketMqInboxMessage.class); verify(repo).saveAndFlush(captor.capture());
        var entity = captor.getValue(); assertEquals("RECEIVED", entity.getStatus());
        assertEquals(64, entity.getDedupKey().length()); assertEquals("server-agent-hunting", entity.getConsumerGroup());
        assertEquals("中文", new String(entity.getBody(), StandardCharsets.UTF_8));
        assertTrue(entity.getMessageProperties().contains("trace-1"));
    }
    @Test void duplicateMessageDoesNotInsertAgain() throws Exception {
        var repo = mock(RocketMqInboxRepo.class); when(repo.existsByDedupKey(anyString())).thenReturn(true);
        new InboxHuntingMessageHandler(repo, properties()).handle(HuntingMessage.from(message()));
        verify(repo, never()).saveAndFlush(any());
    }
    @Test void concurrentDuplicateIsAcknowledgedButOtherConstraintFailuresPropagate() throws Exception {
        var repo = mock(RocketMqInboxRepo.class); when(repo.existsByDedupKey(anyString())).thenReturn(false, true);
        when(repo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));
        var handler = new InboxHuntingMessageHandler(repo, properties());
        assertDoesNotThrow(() -> handler.handle(HuntingMessage.from(message())));
        when(repo.existsByDedupKey(anyString())).thenReturn(false);
        assertThrows(DataIntegrityViolationException.class, () -> handler.handle(HuntingMessage.from(message())));
    }
    @Test void invalidPropertiesFailEarly() {
        var p = properties(); p.setConsumptionThreadCount(0); assertThrows(IllegalArgumentException.class, p::validate);
        p.setConsumptionThreadCount(5); p.setAccessKey("key"); assertThrows(IllegalArgumentException.class, p::validate);
    }
    @Test void grpcConsumerUsesYamlSettingsAndClosesResources() throws Exception {
        var provider = mock(ClientServiceProvider.class);
        var builder = mock(PushConsumerBuilder.class, RETURNS_SELF); var consumer = mock(PushConsumer.class);
        when(provider.newPushConsumerBuilder()).thenReturn(builder); when(builder.build()).thenReturn(consumer);
        var pb = mock(ProducerBuilder.class, RETURNS_SELF); var producer = mock(Producer.class);
        when(provider.newProducerBuilder()).thenReturn(pb); when(pb.build()).thenReturn(producer);
        var mb = mock(MessageBuilder.class, RETURNS_SELF); var msg = mock(Message.class);
        when(provider.newMessageBuilder()).thenReturn(mb); when(mb.build()).thenReturn(msg);
        var client = new RocketMqGrpcClient(properties(), m -> {}, provider);
        client.start(); client.start(); assertTrue(client.isRunning());
        verify(builder).setConsumerGroup("server-agent-hunting"); verify(builder).setConsumptionThreadCount(5);
        verify(builder, times(1)).build();
        client.send("body".getBytes(StandardCharsets.UTF_8), "test", "key-1");
        verify(pb).setTopics("talent-hunting"); verify(mb).setTag("test"); verify(mb).setKeys("key-1"); verify(producer).send(msg);
        client.stop(); assertFalse(client.isRunning()); verify(consumer).close(); verify(producer).close();
        assertThrows(IllegalStateException.class, () -> client.send(new byte[]{1}, null, null));
    }
}
