package com.rfkj.huntingserver.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.entity.RocketMqInboxMessage;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.RocketMqInboxRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/** Transactionally accept a request; ACK means accepted/rejected durably, not execution completed. */
public class TalentHuntingMessageHandler implements HuntingMessageHandler {
    private final RocketMqInboxRepo inbox;
    private final TaskRepo tasks;
    private final RocketMqProperties properties;
    private final TransactionTemplate transaction;
    private final TalentHuntingEventParser parser = new TalentHuntingEventParser();
    private final ObjectMapper mapper = new ObjectMapper();
    public TalentHuntingMessageHandler(RocketMqInboxRepo inbox, TaskRepo tasks, RocketMqProperties properties, TransactionTemplate transaction) {
        this.inbox = inbox; this.tasks = tasks; this.properties = properties; this.transaction = transaction;
    }
    @Override public void handle(HuntingMessage message) throws Exception {
        TalentHuntingEventParser.Event event = null;
        String rejection = null;
        try { event = parser.parse(message.body()); }
        catch (IllegalArgumentException e) { rejection = e.getMessage(); }
        String key = event == null ? hash("broker", properties.getConsumerGroup(), message.topic(), message.messageId())
                : hash("event", properties.getConsumerGroup(), event.source(), event.eventId());
        var parsed = event; var reason = rejection;
        try {
            transaction.executeWithoutResult(status -> {
                if (inbox.existsByDedupKey(key)) return;
                var receipt = receipt(message, key);
                if (parsed == null) {
                    receipt.setStatus("REJECTED"); receipt.setProcessingNote(reason);
                } else {
                    receipt.setEventId(parsed.eventId()); receipt.setEventType(parsed.eventType());
                    receipt.setEventVersion(parsed.version()); receipt.setOccurredAt(parsed.occurredAt());
                    receipt.setTaskId(parsed.taskId()); receipt.setTraceId(parsed.traceId());
                    if (!"talent.hunting.requested".equals(parsed.eventType())) {
                        receipt.setStatus("IGNORED"); receipt.setProcessingNote("不支持的事件类型，已保留原文");
                    } else {
                        String requestKey = hash("task", parsed.source(), parsed.taskId());
                        if (tasks.existsByMqRequestKey(requestKey) || tasks.existsByTaskId(parsed.taskId())) {
                            receipt.setStatus("DUPLICATE"); receipt.setProcessingNote("任务已存在，不覆盖状态或重新执行");
                        } else {
                            Task task = new Task();
                            task.setTaskId(parsed.taskId()); task.setTraceId(parsed.traceId());
                            task.setJdId(parsed.jdId()); task.setOwnerId(parsed.ownerId()); task.setSource(parsed.source());
                            task.setEventId(parsed.eventId()); task.setMqRequestKey(requestKey); task.setIdempotencyKey(parsed.eventId());
                            task.setTaskType("COLLECT"); task.setTaskStatus("PENDING"); task.setTargetCount(parsed.recruitmentMax());
                            task.setFoundCount(0); task.setUploadedCount(0); task.setParamsPayload(parsed.envelope().toString());
                            tasks.saveAndFlush(task); receipt.setStatus("ACCEPTED");
                        }
                    }
                }
                inbox.saveAndFlush(receipt);
            });
        } catch (DataIntegrityViolationException e) {
            // Check after rollback. Concurrent same-event delivery can safely ACK;
            // a same-task/new-event race retries and becomes DUPLICATE on redelivery.
            if (!inbox.existsByDedupKey(key)) throw e;
        }
    }
    private RocketMqInboxMessage receipt(HuntingMessage message, String key) {
        var receipt = new RocketMqInboxMessage(); receipt.setDedupKey(key); receipt.setMessageId(message.messageId());
        receipt.setConsumerGroup(properties.getConsumerGroup()); receipt.setTopic(message.topic()); receipt.setTag(message.tag());
        receipt.setBody(message.body()); receipt.setDeliveryAttempt(message.deliveryAttempt()); receipt.setReceivedAt(Instant.now());
        try { receipt.setMessageKeys(mapper.writeValueAsString(message.keys())); receipt.setMessageProperties(mapper.writeValueAsString(message.properties())); }
        catch (Exception e) { throw new IllegalArgumentException("消息属性序列化失败", e); }
        return receipt;
    }
    private String hash(String... values) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(values))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
