package com.rfkj.huntingserver.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

@Entity
@Table(name = "t_rocketmq_inbox", uniqueConstraints = @UniqueConstraint(name = "uk_mq_inbox_dedup", columnNames = "dedup_key"))
@Getter
@Setter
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
}
