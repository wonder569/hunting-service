package com.rfkj.huntingserver.scheduling;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "t_scheduled_task_log")
public class ScheduledTaskLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Integer taskId;
    @Column(length = 120)
    private String taskTitle;
    /**
     * CRON / MANUAL
     */
    @Column(length = 20)
    private String triggerType;
    /**
     * RUNNING / SUCCESS / FAILED
     */
    @Column(length = 20)
    private String status;
    private Instant startedAt;
    private Instant finishedAt;
    private Long durationMs;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String output;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String errorMessage;

    public ScheduledTaskLog() {
    }

    public Long getId() {
        return this.id;
    }

    public Integer getTaskId() {
        return this.taskId;
    }

    public String getTaskTitle() {
        return this.taskTitle;
    }

    /**
     * CRON / MANUAL
     */
    public String getTriggerType() {
        return this.triggerType;
    }

    /**
     * RUNNING / SUCCESS / FAILED
     */
    public String getStatus() {
        return this.status;
    }

    public Instant getStartedAt() {
        return this.startedAt;
    }

    public Instant getFinishedAt() {
        return this.finishedAt;
    }

    public Long getDurationMs() {
        return this.durationMs;
    }

    public String getOutput() {
        return this.output;
    }

    public String getErrorMessage() {
        return this.errorMessage;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setTaskId(Integer taskId) {
        this.taskId = taskId;
    }

    public void setTaskTitle(String taskTitle) {
        this.taskTitle = taskTitle;
    }

    /**
     * CRON / MANUAL
     */
    public void setTriggerType(String triggerType) {
        this.triggerType = triggerType;
    }

    /**
     * RUNNING / SUCCESS / FAILED
     */
    public void setStatus(String status) {
        this.status = status;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public void setOutput(String output) {
        this.output = output;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof ScheduledTaskLog)) return false;
        ScheduledTaskLog other = (ScheduledTaskLog) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$taskId = this.getTaskId();
        Object other$taskId = other.getTaskId();
        if (this$taskId == null ? other$taskId != null : !this$taskId.equals(other$taskId)) return false;
        Object this$durationMs = this.getDurationMs();
        Object other$durationMs = other.getDurationMs();
        if (this$durationMs == null ? other$durationMs != null : !this$durationMs.equals(other$durationMs)) return false;
        Object this$taskTitle = this.getTaskTitle();
        Object other$taskTitle = other.getTaskTitle();
        if (this$taskTitle == null ? other$taskTitle != null : !this$taskTitle.equals(other$taskTitle)) return false;
        Object this$triggerType = this.getTriggerType();
        Object other$triggerType = other.getTriggerType();
        if (this$triggerType == null ? other$triggerType != null : !this$triggerType.equals(other$triggerType)) return false;
        Object this$status = this.getStatus();
        Object other$status = other.getStatus();
        if (this$status == null ? other$status != null : !this$status.equals(other$status)) return false;
        Object this$startedAt = this.getStartedAt();
        Object other$startedAt = other.getStartedAt();
        if (this$startedAt == null ? other$startedAt != null : !this$startedAt.equals(other$startedAt)) return false;
        Object this$finishedAt = this.getFinishedAt();
        Object other$finishedAt = other.getFinishedAt();
        if (this$finishedAt == null ? other$finishedAt != null : !this$finishedAt.equals(other$finishedAt)) return false;
        Object this$output = this.getOutput();
        Object other$output = other.getOutput();
        if (this$output == null ? other$output != null : !this$output.equals(other$output)) return false;
        Object this$errorMessage = this.getErrorMessage();
        Object other$errorMessage = other.getErrorMessage();
        if (this$errorMessage == null ? other$errorMessage != null : !this$errorMessage.equals(other$errorMessage)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof ScheduledTaskLog;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $taskId = this.getTaskId();
        result = result * PRIME + ($taskId == null ? 43 : $taskId.hashCode());
        Object $durationMs = this.getDurationMs();
        result = result * PRIME + ($durationMs == null ? 43 : $durationMs.hashCode());
        Object $taskTitle = this.getTaskTitle();
        result = result * PRIME + ($taskTitle == null ? 43 : $taskTitle.hashCode());
        Object $triggerType = this.getTriggerType();
        result = result * PRIME + ($triggerType == null ? 43 : $triggerType.hashCode());
        Object $status = this.getStatus();
        result = result * PRIME + ($status == null ? 43 : $status.hashCode());
        Object $startedAt = this.getStartedAt();
        result = result * PRIME + ($startedAt == null ? 43 : $startedAt.hashCode());
        Object $finishedAt = this.getFinishedAt();
        result = result * PRIME + ($finishedAt == null ? 43 : $finishedAt.hashCode());
        Object $output = this.getOutput();
        result = result * PRIME + ($output == null ? 43 : $output.hashCode());
        Object $errorMessage = this.getErrorMessage();
        result = result * PRIME + ($errorMessage == null ? 43 : $errorMessage.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "ScheduledTaskLog(id=" + this.getId() + ", taskId=" + this.getTaskId() + ", taskTitle=" + this.getTaskTitle() + ", triggerType=" + this.getTriggerType() + ", status=" + this.getStatus() + ", startedAt=" + this.getStartedAt() + ", finishedAt=" + this.getFinishedAt() + ", durationMs=" + this.getDurationMs() + ", output=" + this.getOutput() + ", errorMessage=" + this.getErrorMessage() + ")";
    }
}
