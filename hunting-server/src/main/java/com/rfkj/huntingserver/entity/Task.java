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
        return this.id;
    }

    public String getTraceId() {
        return this.traceId;
    }

    public String getTaskId() {
        return this.taskId;
    }

    public String getIdempotencyKey() {
        return this.idempotencyKey;
    }

    public String getParamsPayload() {
        return this.paramsPayload;
    }

    public String getMqRequestKey() {
        return this.mqRequestKey;
    }

    public String getJdId() {
        return this.jdId;
    }

    public String getOwnerId() {
        return this.ownerId;
    }

    public String getSource() {
        return this.source;
    }

    public String getEventId() {
        return this.eventId;
    }

    public String getResultPayload() {
        return this.resultPayload;
    }

    public String getTaskType() {
        return this.taskType;
    }

    public String getTaskStatus() {
        return this.taskStatus;
    }

    public Integer getTargetCount() {
        return this.targetCount;
    }

    public Integer getFoundCount() {
        return this.foundCount;
    }

    public Integer getUploadedCount() {
        return this.uploadedCount;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public void setParamsPayload(String paramsPayload) {
        this.paramsPayload = paramsPayload;
    }

    public void setMqRequestKey(String mqRequestKey) {
        this.mqRequestKey = mqRequestKey;
    }

    public void setJdId(String jdId) {
        this.jdId = jdId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public void setTargetCount(Integer targetCount) {
        this.targetCount = targetCount;
    }

    public void setFoundCount(Integer foundCount) {
        this.foundCount = foundCount;
    }

    public void setUploadedCount(Integer uploadedCount) {
        this.uploadedCount = uploadedCount;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof Task)) return false;
        Task other = (Task) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$targetCount = this.getTargetCount();
        Object other$targetCount = other.getTargetCount();
        if (this$targetCount == null ? other$targetCount != null : !this$targetCount.equals(other$targetCount)) return false;
        Object this$foundCount = this.getFoundCount();
        Object other$foundCount = other.getFoundCount();
        if (this$foundCount == null ? other$foundCount != null : !this$foundCount.equals(other$foundCount)) return false;
        Object this$uploadedCount = this.getUploadedCount();
        Object other$uploadedCount = other.getUploadedCount();
        if (this$uploadedCount == null ? other$uploadedCount != null : !this$uploadedCount.equals(other$uploadedCount)) return false;
        Object this$traceId = this.getTraceId();
        Object other$traceId = other.getTraceId();
        if (this$traceId == null ? other$traceId != null : !this$traceId.equals(other$traceId)) return false;
        Object this$taskId = this.getTaskId();
        Object other$taskId = other.getTaskId();
        if (this$taskId == null ? other$taskId != null : !this$taskId.equals(other$taskId)) return false;
        Object this$idempotencyKey = this.getIdempotencyKey();
        Object other$idempotencyKey = other.getIdempotencyKey();
        if (this$idempotencyKey == null ? other$idempotencyKey != null : !this$idempotencyKey.equals(other$idempotencyKey)) return false;
        Object this$paramsPayload = this.getParamsPayload();
        Object other$paramsPayload = other.getParamsPayload();
        if (this$paramsPayload == null ? other$paramsPayload != null : !this$paramsPayload.equals(other$paramsPayload)) return false;
        Object this$mqRequestKey = this.getMqRequestKey();
        Object other$mqRequestKey = other.getMqRequestKey();
        if (this$mqRequestKey == null ? other$mqRequestKey != null : !this$mqRequestKey.equals(other$mqRequestKey)) return false;
        Object this$jdId = this.getJdId();
        Object other$jdId = other.getJdId();
        if (this$jdId == null ? other$jdId != null : !this$jdId.equals(other$jdId)) return false;
        Object this$ownerId = this.getOwnerId();
        Object other$ownerId = other.getOwnerId();
        if (this$ownerId == null ? other$ownerId != null : !this$ownerId.equals(other$ownerId)) return false;
        Object this$source = this.getSource();
        Object other$source = other.getSource();
        if (this$source == null ? other$source != null : !this$source.equals(other$source)) return false;
        Object this$eventId = this.getEventId();
        Object other$eventId = other.getEventId();
        if (this$eventId == null ? other$eventId != null : !this$eventId.equals(other$eventId)) return false;
        Object this$resultPayload = this.getResultPayload();
        Object other$resultPayload = other.getResultPayload();
        if (this$resultPayload == null ? other$resultPayload != null : !this$resultPayload.equals(other$resultPayload)) return false;
        Object this$taskType = this.getTaskType();
        Object other$taskType = other.getTaskType();
        if (this$taskType == null ? other$taskType != null : !this$taskType.equals(other$taskType)) return false;
        Object this$taskStatus = this.getTaskStatus();
        Object other$taskStatus = other.getTaskStatus();
        if (this$taskStatus == null ? other$taskStatus != null : !this$taskStatus.equals(other$taskStatus)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof Task;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $targetCount = this.getTargetCount();
        result = result * PRIME + ($targetCount == null ? 43 : $targetCount.hashCode());
        Object $foundCount = this.getFoundCount();
        result = result * PRIME + ($foundCount == null ? 43 : $foundCount.hashCode());
        Object $uploadedCount = this.getUploadedCount();
        result = result * PRIME + ($uploadedCount == null ? 43 : $uploadedCount.hashCode());
        Object $traceId = this.getTraceId();
        result = result * PRIME + ($traceId == null ? 43 : $traceId.hashCode());
        Object $taskId = this.getTaskId();
        result = result * PRIME + ($taskId == null ? 43 : $taskId.hashCode());
        Object $idempotencyKey = this.getIdempotencyKey();
        result = result * PRIME + ($idempotencyKey == null ? 43 : $idempotencyKey.hashCode());
        Object $paramsPayload = this.getParamsPayload();
        result = result * PRIME + ($paramsPayload == null ? 43 : $paramsPayload.hashCode());
        Object $mqRequestKey = this.getMqRequestKey();
        result = result * PRIME + ($mqRequestKey == null ? 43 : $mqRequestKey.hashCode());
        Object $jdId = this.getJdId();
        result = result * PRIME + ($jdId == null ? 43 : $jdId.hashCode());
        Object $ownerId = this.getOwnerId();
        result = result * PRIME + ($ownerId == null ? 43 : $ownerId.hashCode());
        Object $source = this.getSource();
        result = result * PRIME + ($source == null ? 43 : $source.hashCode());
        Object $eventId = this.getEventId();
        result = result * PRIME + ($eventId == null ? 43 : $eventId.hashCode());
        Object $resultPayload = this.getResultPayload();
        result = result * PRIME + ($resultPayload == null ? 43 : $resultPayload.hashCode());
        Object $taskType = this.getTaskType();
        result = result * PRIME + ($taskType == null ? 43 : $taskType.hashCode());
        Object $taskStatus = this.getTaskStatus();
        result = result * PRIME + ($taskStatus == null ? 43 : $taskStatus.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "Task(id=" + this.getId() + ", traceId=" + this.getTraceId() + ", taskId=" + this.getTaskId() + ", idempotencyKey=" + this.getIdempotencyKey() + ", paramsPayload=" + this.getParamsPayload() + ", mqRequestKey=" + this.getMqRequestKey() + ", jdId=" + this.getJdId() + ", ownerId=" + this.getOwnerId() + ", source=" + this.getSource() + ", eventId=" + this.getEventId() + ", resultPayload=" + this.getResultPayload() + ", taskType=" + this.getTaskType() + ", taskStatus=" + this.getTaskStatus() + ", targetCount=" + this.getTargetCount() + ", foundCount=" + this.getFoundCount() + ", uploadedCount=" + this.getUploadedCount() + ")";
    }
}
