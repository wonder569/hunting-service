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
 * 寻人结果回传记录：一个候选人对一个寻人任务只上传一次。
 *
 * <p>平台的 {@code /internal/hunting/tasks/{task_id}/candidates} 是创建型接口，重复调用会产生重复资产，
 * 因此这里用 {@code upload_key = sha256(taskId, candidateId)} 唯一约束兜底幂等；
 * 而 {@code hunting-callback} 是状态型接口，可重复覆盖，不进本表。</p>
 *
 * <p>{@code externalId} 和 {@code fileName} 记录抢占时的候选人与产物标识。</p>
 */
@Entity
@Table(name = "t_hunting_upload", indexes = {
        @Index(name = "idx_hunting_upload_task", columnList = "task_id,status"),
        @Index(name = "idx_hunting_upload_candidate", columnList = "candidate_id,status"),
        @Index(name = "idx_hunting_upload_recovery", columnList = "status,updated_at"),
        @Index(name = "idx_hunting_upload_daily", columnList = "status,sent_at")
})
public class HuntingUpload {

    /** 待上传：已抢占但尚未成功送达平台。 */
    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String UNKNOWN = "UNKNOWN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "upload_key", length = 64, nullable = false, unique = true)
    private String uploadKey;

    @Column(name = "task_id", length = 255, nullable = false)
    private String taskId;

    @Column(name = "candidate_id", nullable = false)
    private Integer candidateId;

    @Column(name = "status", length = 16, nullable = false)
    private String status = PENDING;

    @Column(name = "attempts", nullable = false)
    private Integer attempts = 0;

    /** 命中该候选人时使用的匹配降级级别（L1~L4），用于观测回传质量。 */
    @Column(name = "match_level", length = 8)
    private String matchLevel;

    @Column(name = "platform_asset_id", length = 128)
    private String platformAssetId;

    @Column(name = "external_id", length = 128)
    private String externalId;

    @Column(name = "file_name", length = 128)
    private String fileName;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Lob
    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "reconciliation_action", length = 24)
    private String reconciliationAction;

    @Column(name = "reconciled_by", length = 255)
    private String reconciledBy;

    @Column(name = "reconciled_at")
    private Instant reconciledAt;

    public String getReconciliationAction() {
        return reconciliationAction;
    }

    public void setReconciliationAction(String reconciliationAction) {
        this.reconciliationAction = reconciliationAction;
    }

    public String getReconciledBy() {
        return reconciledBy;
    }

    public void setReconciledBy(String reconciledBy) {
        this.reconciledBy = reconciledBy;
    }

    public Instant getReconciledAt() {
        return reconciledAt;
    }

    public void setReconciledAt(Instant reconciledAt) {
        this.reconciledAt = reconciledAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUploadKey() {
        return uploadKey;
    }

    public void setUploadKey(String uploadKey) {
        this.uploadKey = uploadKey;
    }

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }

    public String getMatchLevel() {
        return matchLevel;
    }

    public void setMatchLevel(String matchLevel) {
        this.matchLevel = matchLevel;
    }

    public String getPlatformAssetId() {
        return platformAssetId;
    }

    public void setPlatformAssetId(String platformAssetId) {
        this.platformAssetId = platformAssetId;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public void setSentAt(Instant sentAt) {
        this.sentAt = sentAt;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
