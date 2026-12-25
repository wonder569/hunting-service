package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_task")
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

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getParamsPayload() {
        return paramsPayload;
    }

    public void setParamsPayload(String paramsPayload) {
        this.paramsPayload = paramsPayload;
    }

    public String getMqRequestKey() {
        return mqRequestKey;
    }

    public void setMqRequestKey(String mqRequestKey) {
        this.mqRequestKey = mqRequestKey;
    }

    public String getJdId() {
        return jdId;
    }

    public void setJdId(String jdId) {
        this.jdId = jdId;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getResultPayload() {
        return resultPayload;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public String getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public Integer getTargetCount() {
        return targetCount;
    }

    public void setTargetCount(Integer targetCount) {
        this.targetCount = targetCount;
    }

    public Integer getFoundCount() {
        return foundCount;
    }

    public void setFoundCount(Integer foundCount) {
        this.foundCount = foundCount;
    }

    public Integer getUploadedCount() {
        return uploadedCount;
    }

    public void setUploadedCount(Integer uploadedCount) {
        this.uploadedCount = uploadedCount;
    }
}
