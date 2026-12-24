package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "t_task")
@Getter
@Setter
public class Task {
    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    // traceId
    private String traceId;
    // 任务ID
    private String taskId;
    private String idempotencyKey;
    // 任务参数
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String paramsPayload;
    // Nullable for historical/manual tasks. Unique MQ business key prevents concurrent duplicate requests.
    @Column(unique = true, length = 64)
    private String mqRequestKey;
    private String jdId;
    private String ownerId;
    private String source;
    private String eventId;
    // 任务结果
    private String resultPayload;
    // 任务类型
    private String taskType;
    // 任务状态
    private String taskStatus;
    // 目标上传数量
    private Integer targetCount;
    // 已经找到数量
    private Integer foundCount;
    // 已经上传数量
    private Integer uploadedCount;

    public Task() {
    }
}
