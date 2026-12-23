package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 服务端任务队列的执行段。
 *
 * <p>队列不把业务任务直接放到节点上：服务端先把一段执行意图（通道 + 工具 + 参数）
 * 落到本表，调度器再选择空闲账号/节点，通过节点作业接口提交并轮询。一个执行段在同一
 * 时刻只能绑定一个节点，状态为 SUBMITTED/RUNNING 时该节点被占用。</p>
 */
@Entity
@Table(name = "t_task_attempt", indexes = {@Index(name = "idx_task_attempt_queue", columnList = "status,priority,queued_at"), @Index(name = "idx_task_attempt_node_status", columnList = "node_id,status"), @Index(name = "idx_task_attempt_task", columnList = "task_id")})
public class TaskAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "task_id", length = 255, nullable = false)
    private String taskId;
    @Column(name = "channel_id")
    private Integer channelId;
    /**
     * 调度器选中并绑定到节点后写入的账号；节点被占用期间不为空。
     */
    @Column(name = "account_id")
    private Integer accountId;
    /**
     * 调度器选中并绑定后的节点；节点被占用期间不为空。
     */
    @Column(name = "node_id")
    private Integer nodeId;
    @Column(name = "status", length = 32, nullable = false)
    private String status;
    /**
     * 节点作业幂等键。提交前即持久化，崩溃恢复时重复提交同一作业。
     */
    @Column(name = "job_key", length = 128, unique = true)
    private String jobKey;
    @Column(name = "job_id", length = 64)
    private String jobId;
    @Column(name = "tool_name", length = 255, nullable = false)
    private String toolName;
    /**
     * 规范化传给节点工具的参数 JSON；账号/Profile 由服务端按队列选中的账号注入。
     */
    @Lob
    @Column(name = "arguments_payload", columnDefinition = "LONGTEXT")
    private String argumentsPayload;
    @Lob
    @Column(name = "result_payload", columnDefinition = "LONGTEXT")
    private String resultPayload;
    @Column(name = "error_code", length = 64)
    private String errorCode;
    @Lob
    @Column(name = "reason", columnDefinition = "LONGTEXT")
    private String reason;
    /**
     * 已向节点提交的次数；用于限制重复提交/节点重启后的重试。
     */
    @Column(name = "submit_count")
    private Integer submitCount;
    @Column(name = "priority")
    private Integer priority;
    @Column(name = "queued_at")
    private Instant queuedAt;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "last_poll_at")
    private Instant lastPollAt;
    @Column(name = "ended_at")
    private Instant endedAt;

    public TaskAttempt() {
    }

    public Long getId() {
        return this.id;
    }

    public String getTaskId() {
        return this.taskId;
    }

    public Integer getChannelId() {
        return this.channelId;
    }

    /**
     * 调度器选中并绑定到节点后写入的账号；节点被占用期间不为空。
     */
    public Integer getAccountId() {
        return this.accountId;
    }

    /**
     * 调度器选中并绑定后的节点；节点被占用期间不为空。
     */
    public Integer getNodeId() {
        return this.nodeId;
    }

    public String getStatus() {
        return this.status;
    }

    /**
     * 节点作业幂等键。提交前即持久化，崩溃恢复时重复提交同一作业。
     */
    public String getJobKey() {
        return this.jobKey;
    }

    public String getJobId() {
        return this.jobId;
    }

    public String getToolName() {
        return this.toolName;
    }

    /**
     * 规范化传给节点工具的参数 JSON；账号/Profile 由服务端按队列选中的账号注入。
     */
    public String getArgumentsPayload() {
        return this.argumentsPayload;
    }

    public String getResultPayload() {
        return this.resultPayload;
    }

    public String getErrorCode() {
        return this.errorCode;
    }

    public String getReason() {
        return this.reason;
    }

    /**
     * 已向节点提交的次数；用于限制重复提交/节点重启后的重试。
     */
    public Integer getSubmitCount() {
        return this.submitCount;
    }

    public Integer getPriority() {
        return this.priority;
    }

    public Instant getQueuedAt() {
        return this.queuedAt;
    }

    public Instant getSubmittedAt() {
        return this.submittedAt;
    }

    public Instant getStartedAt() {
        return this.startedAt;
    }

    public Instant getLastPollAt() {
        return this.lastPollAt;
    }

    public Instant getEndedAt() {
        return this.endedAt;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public void setChannelId(Integer channelId) {
        this.channelId = channelId;
    }

    /**
     * 调度器选中并绑定到节点后写入的账号；节点被占用期间不为空。
     */
    public void setAccountId(Integer accountId) {
        this.accountId = accountId;
    }

    /**
     * 调度器选中并绑定后的节点；节点被占用期间不为空。
     */
    public void setNodeId(Integer nodeId) {
        this.nodeId = nodeId;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    /**
     * 节点作业幂等键。提交前即持久化，崩溃恢复时重复提交同一作业。
     */
    public void setJobKey(String jobKey) {
        this.jobKey = jobKey;
    }

    public void setJobId(String jobId) {
        this.jobId = jobId;
    }

    public void setToolName(String toolName) {
        this.toolName = toolName;
    }

    /**
     * 规范化传给节点工具的参数 JSON；账号/Profile 由服务端按队列选中的账号注入。
     */
    public void setArgumentsPayload(String argumentsPayload) {
        this.argumentsPayload = argumentsPayload;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    /**
     * 已向节点提交的次数；用于限制重复提交/节点重启后的重试。
     */
    public void setSubmitCount(Integer submitCount) {
        this.submitCount = submitCount;
    }

    public void setPriority(Integer priority) {
        this.priority = priority;
    }

    public void setQueuedAt(Instant queuedAt) {
        this.queuedAt = queuedAt;
    }

    public void setSubmittedAt(Instant submittedAt) {
        this.submittedAt = submittedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public void setLastPollAt(Instant lastPollAt) {
        this.lastPollAt = lastPollAt;
    }

    public void setEndedAt(Instant endedAt) {
        this.endedAt = endedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof TaskAttempt)) return false;
        TaskAttempt other = (TaskAttempt) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$channelId = this.getChannelId();
        Object other$channelId = other.getChannelId();
        if (this$channelId == null ? other$channelId != null : !this$channelId.equals(other$channelId)) return false;
        Object this$accountId = this.getAccountId();
        Object other$accountId = other.getAccountId();
        if (this$accountId == null ? other$accountId != null : !this$accountId.equals(other$accountId)) return false;
        Object this$nodeId = this.getNodeId();
        Object other$nodeId = other.getNodeId();
        if (this$nodeId == null ? other$nodeId != null : !this$nodeId.equals(other$nodeId)) return false;
        Object this$submitCount = this.getSubmitCount();
        Object other$submitCount = other.getSubmitCount();
        if (this$submitCount == null ? other$submitCount != null : !this$submitCount.equals(other$submitCount)) return false;
        Object this$priority = this.getPriority();
        Object other$priority = other.getPriority();
        if (this$priority == null ? other$priority != null : !this$priority.equals(other$priority)) return false;
        Object this$taskId = this.getTaskId();
        Object other$taskId = other.getTaskId();
        if (this$taskId == null ? other$taskId != null : !this$taskId.equals(other$taskId)) return false;
        Object this$status = this.getStatus();
        Object other$status = other.getStatus();
        if (this$status == null ? other$status != null : !this$status.equals(other$status)) return false;
        Object this$jobKey = this.getJobKey();
        Object other$jobKey = other.getJobKey();
        if (this$jobKey == null ? other$jobKey != null : !this$jobKey.equals(other$jobKey)) return false;
        Object this$jobId = this.getJobId();
        Object other$jobId = other.getJobId();
        if (this$jobId == null ? other$jobId != null : !this$jobId.equals(other$jobId)) return false;
        Object this$toolName = this.getToolName();
        Object other$toolName = other.getToolName();
        if (this$toolName == null ? other$toolName != null : !this$toolName.equals(other$toolName)) return false;
        Object this$argumentsPayload = this.getArgumentsPayload();
        Object other$argumentsPayload = other.getArgumentsPayload();
        if (this$argumentsPayload == null ? other$argumentsPayload != null : !this$argumentsPayload.equals(other$argumentsPayload)) return false;
        Object this$resultPayload = this.getResultPayload();
        Object other$resultPayload = other.getResultPayload();
        if (this$resultPayload == null ? other$resultPayload != null : !this$resultPayload.equals(other$resultPayload)) return false;
        Object this$errorCode = this.getErrorCode();
        Object other$errorCode = other.getErrorCode();
        if (this$errorCode == null ? other$errorCode != null : !this$errorCode.equals(other$errorCode)) return false;
        Object this$reason = this.getReason();
        Object other$reason = other.getReason();
        if (this$reason == null ? other$reason != null : !this$reason.equals(other$reason)) return false;
        Object this$queuedAt = this.getQueuedAt();
        Object other$queuedAt = other.getQueuedAt();
        if (this$queuedAt == null ? other$queuedAt != null : !this$queuedAt.equals(other$queuedAt)) return false;
        Object this$submittedAt = this.getSubmittedAt();
        Object other$submittedAt = other.getSubmittedAt();
        if (this$submittedAt == null ? other$submittedAt != null : !this$submittedAt.equals(other$submittedAt)) return false;
        Object this$startedAt = this.getStartedAt();
        Object other$startedAt = other.getStartedAt();
        if (this$startedAt == null ? other$startedAt != null : !this$startedAt.equals(other$startedAt)) return false;
        Object this$lastPollAt = this.getLastPollAt();
        Object other$lastPollAt = other.getLastPollAt();
        if (this$lastPollAt == null ? other$lastPollAt != null : !this$lastPollAt.equals(other$lastPollAt)) return false;
        Object this$endedAt = this.getEndedAt();
        Object other$endedAt = other.getEndedAt();
        if (this$endedAt == null ? other$endedAt != null : !this$endedAt.equals(other$endedAt)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof TaskAttempt;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $channelId = this.getChannelId();
        result = result * PRIME + ($channelId == null ? 43 : $channelId.hashCode());
        Object $accountId = this.getAccountId();
        result = result * PRIME + ($accountId == null ? 43 : $accountId.hashCode());
        Object $nodeId = this.getNodeId();
        result = result * PRIME + ($nodeId == null ? 43 : $nodeId.hashCode());
        Object $submitCount = this.getSubmitCount();
        result = result * PRIME + ($submitCount == null ? 43 : $submitCount.hashCode());
        Object $priority = this.getPriority();
        result = result * PRIME + ($priority == null ? 43 : $priority.hashCode());
        Object $taskId = this.getTaskId();
        result = result * PRIME + ($taskId == null ? 43 : $taskId.hashCode());
        Object $status = this.getStatus();
        result = result * PRIME + ($status == null ? 43 : $status.hashCode());
        Object $jobKey = this.getJobKey();
        result = result * PRIME + ($jobKey == null ? 43 : $jobKey.hashCode());
        Object $jobId = this.getJobId();
        result = result * PRIME + ($jobId == null ? 43 : $jobId.hashCode());
        Object $toolName = this.getToolName();
        result = result * PRIME + ($toolName == null ? 43 : $toolName.hashCode());
        Object $argumentsPayload = this.getArgumentsPayload();
        result = result * PRIME + ($argumentsPayload == null ? 43 : $argumentsPayload.hashCode());
        Object $resultPayload = this.getResultPayload();
        result = result * PRIME + ($resultPayload == null ? 43 : $resultPayload.hashCode());
        Object $errorCode = this.getErrorCode();
        result = result * PRIME + ($errorCode == null ? 43 : $errorCode.hashCode());
        Object $reason = this.getReason();
        result = result * PRIME + ($reason == null ? 43 : $reason.hashCode());
        Object $queuedAt = this.getQueuedAt();
        result = result * PRIME + ($queuedAt == null ? 43 : $queuedAt.hashCode());
        Object $submittedAt = this.getSubmittedAt();
        result = result * PRIME + ($submittedAt == null ? 43 : $submittedAt.hashCode());
        Object $startedAt = this.getStartedAt();
        result = result * PRIME + ($startedAt == null ? 43 : $startedAt.hashCode());
        Object $lastPollAt = this.getLastPollAt();
        result = result * PRIME + ($lastPollAt == null ? 43 : $lastPollAt.hashCode());
        Object $endedAt = this.getEndedAt();
        result = result * PRIME + ($endedAt == null ? 43 : $endedAt.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "TaskAttempt(id=" + this.getId() + ", taskId=" + this.getTaskId() + ", channelId=" + this.getChannelId() + ", accountId=" + this.getAccountId() + ", nodeId=" + this.getNodeId() + ", status=" + this.getStatus() + ", jobKey=" + this.getJobKey() + ", jobId=" + this.getJobId() + ", toolName=" + this.getToolName() + ", argumentsPayload=" + this.getArgumentsPayload() + ", resultPayload=" + this.getResultPayload() + ", errorCode=" + this.getErrorCode() + ", reason=" + this.getReason() + ", submitCount=" + this.getSubmitCount() + ", priority=" + this.getPriority() + ", queuedAt=" + this.getQueuedAt() + ", submittedAt=" + this.getSubmittedAt() + ", startedAt=" + this.getStartedAt() + ", lastPollAt=" + this.getLastPollAt() + ", endedAt=" + this.getEndedAt() + ")";
    }
}
