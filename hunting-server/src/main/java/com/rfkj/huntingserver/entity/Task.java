package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "t_task", indexes = {@Index(name = "idx_task_fulfill", columnList = "task_type,task_status")})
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
    @Lob
    @Column(name = "result_payload", columnDefinition = "LONGTEXT")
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

    // ------------------------------------------------------------ 上游平台回传

    /** 最后一次成功回调的状态：queued / hunting / completed / failed。 */
    @Column(name = "callback_status", length = 16)
    private String callbackStatus;

    @Column(name = "callback_at")
    private Instant callbackAt;

    /** 最近一次回调失败原因；成功后清空。 */
    @Lob
    @Column(name = "callback_error", columnDefinition = "TEXT")
    private String callbackError;

    /** 永久失败的回调目标状态；非空时暂停自动回调，等待人工重试。 */
    @Column(name = "callback_blocked_status", length = 16)
    private String callbackBlockedStatus;

    @Column(name = "callback_blocked_reason", length = 255)
    private String callbackBlockedReason;

    /** 终态已送达，但人工对账确认了新增上传，需补报同一终态的计数。 */
    @Column(name = "callback_refresh_pending", nullable = false)
    private boolean callbackRefreshPending;

    /** 平台下发 talent.hunting.cancelled 后置位，补齐任务不再处理该任务。 */
    @Column(name = "cancel_requested", nullable = false)
    private Boolean cancelRequested = false;

    // ------------------------------------------------------------ 长任务补齐

    /** 已执行的补齐轮次。 */
    @Column(name = "fulfill_rounds", nullable = false)
    private Integer fulfillRounds = 0;

    @Column(name = "last_fulfill_at")
    private Instant lastFulfillAt;

    /** 下一轮补齐的退避秒数：有新增上传则重置，无新增则翻倍直至上限。 */
    @Column(name = "fulfill_backoff_seconds", nullable = false)
    private Integer fulfillBackoffSeconds = 300;

    /** hunting_condition.metaData.taskEndTime；为空表示不设截止时间。 */
    @Column(name = "task_end_time")
    private Instant taskEndTime;

    /** 最近一次匹配使用的降级级别（L1~L4），用于观测回传质量退化。 */
    @Column(name = "last_match_level", length = 8)
    private String lastMatchLevel;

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

    public String getCallbackStatus() {
        return callbackStatus;
    }

    public void setCallbackStatus(String callbackStatus) {
        this.callbackStatus = callbackStatus;
    }

    public Instant getCallbackAt() {
        return callbackAt;
    }

    public void setCallbackAt(Instant callbackAt) {
        this.callbackAt = callbackAt;
    }

    public String getCallbackError() {
        return callbackError;
    }

    public void setCallbackError(String callbackError) {
        this.callbackError = callbackError;
    }

    public String getCallbackBlockedStatus() {
        return callbackBlockedStatus;
    }

    public void setCallbackBlockedStatus(String callbackBlockedStatus) {
        this.callbackBlockedStatus = callbackBlockedStatus;
    }

    public String getCallbackBlockedReason() {
        return callbackBlockedReason;
    }

    public void setCallbackBlockedReason(String callbackBlockedReason) {
        this.callbackBlockedReason = callbackBlockedReason;
    }

    public boolean isCallbackRefreshPending() {
        return callbackRefreshPending;
    }

    public void setCallbackRefreshPending(boolean callbackRefreshPending) {
        this.callbackRefreshPending = callbackRefreshPending;
    }

    public Boolean getCancelRequested() {
        return cancelRequested;
    }

    public void setCancelRequested(Boolean cancelRequested) {
        this.cancelRequested = cancelRequested;
    }

    public Integer getFulfillRounds() {
        return fulfillRounds;
    }

    public void setFulfillRounds(Integer fulfillRounds) {
        this.fulfillRounds = fulfillRounds;
    }

    public Instant getLastFulfillAt() {
        return lastFulfillAt;
    }

    public void setLastFulfillAt(Instant lastFulfillAt) {
        this.lastFulfillAt = lastFulfillAt;
    }

    public Integer getFulfillBackoffSeconds() {
        return fulfillBackoffSeconds;
    }

    public void setFulfillBackoffSeconds(Integer fulfillBackoffSeconds) {
        this.fulfillBackoffSeconds = fulfillBackoffSeconds;
    }

    public Instant getTaskEndTime() {
        return taskEndTime;
    }

    public void setTaskEndTime(Instant taskEndTime) {
        this.taskEndTime = taskEndTime;
    }

    public String getLastMatchLevel() {
        return lastMatchLevel;
    }

    public void setLastMatchLevel(String lastMatchLevel) {
        this.lastMatchLevel = lastMatchLevel;
    }
}
