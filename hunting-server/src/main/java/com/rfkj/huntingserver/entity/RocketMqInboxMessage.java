package com.rfkj.huntingserver.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "t_rocketmq_inbox", uniqueConstraints = @UniqueConstraint(name = "uk_mq_inbox_dedup", columnNames = "dedup_key"))
public class RocketMqInboxMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "dedup_key", nullable = false, length = 64)
    private String dedupKey;
    @Column(nullable = false, length = 256)
    private String messageId;
    @Column(nullable = false)
    private String consumerGroup;
    @Column(nullable = false)
    private String topic;
    private String tag;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String messageKeys;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String messageProperties;
    @Lob
    @Column(columnDefinition = "LONGBLOB", nullable = false)
    private byte[] body;
    private int deliveryAttempt;
    private Instant receivedAt;
    // RECEIVED means durably received, not that recruitment business processing has completed.
    private String status;
    private String eventId;
    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;
    private String taskId;
    private String traceId;
    @Column(length = 1000)
    private String processingNote;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDedupKey() {
        return dedupKey;
    }

    public void setDedupKey(String dedupKey) {
        this.dedupKey = dedupKey;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public String getTag() {
        return tag;
    }

    public void setTag(String tag) {
        this.tag = tag;
    }

    public String getMessageKeys() {
        return messageKeys;
    }

    public void setMessageKeys(String messageKeys) {
        this.messageKeys = messageKeys;
    }

    public String getMessageProperties() {
        return messageProperties;
    }

    public void setMessageProperties(String messageProperties) {
        this.messageProperties = messageProperties;
    }

    public byte[] getBody() {
        return body;
    }

    public void setBody(byte[] body) {
        this.body = body;
    }

    public int getDeliveryAttempt() {
        return deliveryAttempt;
    }

    public void setDeliveryAttempt(int deliveryAttempt) {
        this.deliveryAttempt = deliveryAttempt;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(Instant receivedAt) {
        this.receivedAt = receivedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public Integer getEventVersion() {
        return eventVersion;
    }

    public void setEventVersion(Integer eventVersion) {
        this.eventVersion = eventVersion;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getProcessingNote() {
        return processingNote;
    }

    public void setProcessingNote(String processingNote) {
        this.processingNote = processingNote;
    }
}
