package com.rfkj.huntingserver.mq;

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
        return this.id;
    }

    public String getDedupKey() {
        return this.dedupKey;
    }

    public String getMessageId() {
        return this.messageId;
    }

    public String getConsumerGroup() {
        return this.consumerGroup;
    }

    public String getTopic() {
        return this.topic;
    }

    public String getTag() {
        return this.tag;
    }

    public String getMessageKeys() {
        return this.messageKeys;
    }

    public String getMessageProperties() {
        return this.messageProperties;
    }

    public byte[] getBody() {
        return this.body;
    }

    public int getDeliveryAttempt() {
        return this.deliveryAttempt;
    }

    public Instant getReceivedAt() {
        return this.receivedAt;
    }

    public String getStatus() {
        return this.status;
    }

    public String getEventId() {
        return this.eventId;
    }

    public String getEventType() {
        return this.eventType;
    }

    public Integer getEventVersion() {
        return this.eventVersion;
    }

    public Instant getOccurredAt() {
        return this.occurredAt;
    }

    public String getTaskId() {
        return this.taskId;
    }

    public String getTraceId() {
        return this.traceId;
    }

    public String getProcessingNote() {
        return this.processingNote;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setDedupKey(String dedupKey) {
        this.dedupKey = dedupKey;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public void setTag(String tag) {
        this.tag = tag;
    }

    public void setMessageKeys(String messageKeys) {
        this.messageKeys = messageKeys;
    }

    public void setMessageProperties(String messageProperties) {
        this.messageProperties = messageProperties;
    }

    public void setBody(byte[] body) {
        this.body = body;
    }

    public void setDeliveryAttempt(int deliveryAttempt) {
        this.deliveryAttempt = deliveryAttempt;
    }

    public void setReceivedAt(Instant receivedAt) {
        this.receivedAt = receivedAt;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public void setEventVersion(Integer eventVersion) {
        this.eventVersion = eventVersion;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public void setProcessingNote(String processingNote) {
        this.processingNote = processingNote;
    }
}
