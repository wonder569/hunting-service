package com.rfkj.huntingserver.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import org.hibernate.annotations.DynamicUpdate;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 结果集：采集任务（人才搜索、聊天巡检等）产出的候选人。
 *
 * <p>与上游平台的关系是「先有数据、后有请求」：MQ 寻人请求到达时数据通常已经在结果集里，
 * 由匹配服务按 {@code hunting_condition} 挑选并抢占，再逐份回传平台。</p>
 *
 * <p>本服务不持有也不解析简历正文：{@code resumeFileUri} 指向采集产物（截图 PNG 或下载的 PDF），
 * 回传时才按 URI 取字节构建 multipart。{@code profileRawJson} 是采集脚本回传的渠道结构化字段，
 * 作为 LLM 归一化画像的输入。</p>
 */
@Entity
@DynamicUpdate
@Table(name = "t_candidate", indexes = {
        @Index(name = "idx_candidate_unique_key", columnList = "unique_key"),
        @Index(name = "idx_candidate_match", columnList = "claim_status,collected_at"),
        @Index(name = "idx_candidate_profile", columnList = "profile_status,id"),
        @Index(name = "idx_candidate_source_task", columnList = "source_task_id"),
        @Index(name = "idx_candidate_resume_file", columnList = "resume_file_name"),
        @Index(name = "uk_candidate_external", columnList = "candidate_source,external_id", unique = true)
})
public class Candidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    /** 业务去重键：candidateName + candidateJob + candidateSource。 */
    @Column(name = "unique_key", length = 255)
    private String uniqueKey;

    /** 渠道侧稳定 ID，回传平台时作为 external_id；与 candidateSource 构成唯一去重键。 */
    @Column(name = "external_id", length = 128)
    private String externalId;

    /** 候选人来源渠道，回传平台时作为 source（取渠道 URL）。 */
    @Column(name = "candidate_source", length = 255)
    private String candidateSource;

    @Column(name = "candidate_name", length = 255)
    private String candidateName;

    @Column(name = "candidate_job", length = 255)
    private String candidateJob;

    /** 渠道页面原文描述，同时作为画像推断的输入之一。 */
    @Lob
    @Column(name = "candidate_description", columnDefinition = "LONGTEXT")
    private String candidateDescription;

    /** 简历文本（历史字段，当前链路不写入）。 */
    @Column(name = "candidate_resume", length = 255)
    private String candidateResume;

    @Column(name = "candidate_online_link", length = 255)
    private String candidateOnlineLink;

    @Column(name = "candidate_contact", length = 255)
    private String candidateContact;

    /** 沟通状态：已沟通/已获取简历/未回复。只由聊天巡检任务维护，不参与 MQ 匹配。 */
    @Column(name = "candidate_chat_status", length = 255)
    private String candidateChatStatus;

    @Column(name = "candidate_last_chat_time")
    private Instant candidateLastChatTime;

    /** 是否已上传至平台。细粒度状态见 {@link #claimStatus}。 */
    @Column(name = "candidate_is_uploaded")
    private Boolean candidateIsUploaded;

    // ------------------------------------------------------------ 溯源

    @Column(name = "relate_channel")
    private Integer relateChannel;

    @Column(name = "relate_account")
    private Integer relateAccount;

    @Column(name = "source_task_id", length = 255)
    private String sourceTaskId;

    @Column(name = "source_attempt_id")
    private Long sourceAttemptId;

    // ------------------------------------------------------------ 简历产物

    @Column(name = "resume_file_uri", length = 512)
    private String resumeFileUri;

    @Column(name = "resume_file_name", length = 128)
    private String resumeFileName;

    @Column(name = "resume_mime_type", length = 128)
    private String resumeMimeType;

    @Column(name = "resume_size")
    private Long resumeSize;

    // ------------------------------------------------------------ 抢占状态机

    @Column(name = "claim_status", length = 16, nullable = false)
    private String claimStatus = CandidateClaimStatus.AVAILABLE;

    @Column(name = "claim_token", length = 64)
    private String claimToken;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "reply_task_id", length = 255)
    private String replyTaskId;

    @Column(name = "platform_asset_id", length = 128)
    private String platformAssetId;

    // ------------------------------------------------------------ LLM 画像

    @Column(name = "profile_status", length = 16, nullable = false)
    private String profileStatus = CandidateProfileStatus.PENDING;

    @Lob
    @Column(name = "profile_raw_json", columnDefinition = "LONGTEXT")
    private String profileRawJson;

    @Column(name = "profile_raw_sha256", length = 64)
    private String profileRawSha256;

    @Lob
    @Column(name = "profile_json", columnDefinition = "LONGTEXT")
    private String profileJson;

    @Column(name = "profile_age")
    private Integer profileAge;

    @Column(name = "profile_work_years")
    private Integer profileWorkYears;

    @Column(name = "profile_gender", length = 16)
    private String profileGender;

    @Column(name = "profile_education", length = 64)
    private String profileEducation;

    @Column(name = "profile_school_type", length = 64)
    private String profileSchoolType;

    @Column(name = "profile_is_private_undergrad")
    private Boolean profileIsPrivateUndergrad;

    @Column(name = "profile_is_unified")
    private Boolean profileIsUnified;

    @Column(name = "profile_location", length = 128)
    private String profileLocation;

    @Column(name = "profile_salary_min")
    private Integer profileSalaryMin;

    @Column(name = "profile_salary_max")
    private Integer profileSalaryMax;

    @Column(name = "profile_job_nature", length = 64)
    private String profileJobNature;

    @Column(name = "profile_job_search_status", length = 64)
    private String profileJobSearchStatus;

    @Column(name = "profile_model", length = 64)
    private String profileModel;

    @Column(name = "profile_extracted_at")
    private Instant profileExtractedAt;

    @Column(name = "profile_attempts", nullable = false)
    private Integer profileAttempts = 0;

    @Lob
    @Column(name = "profile_error", columnDefinition = "TEXT")
    private String profileError;

    // ------------------------------------------------------------ 时间戳

    /** 采集时刻：新鲜度打分与保留期过期的依据。 */
    @Column(name = "collected_at")
    private Instant collectedAt;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getUniqueKey() {
        return uniqueKey;
    }

    public void setUniqueKey(String uniqueKey) {
        this.uniqueKey = uniqueKey;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getCandidateSource() {
        return candidateSource;
    }

    public void setCandidateSource(String candidateSource) {
        this.candidateSource = candidateSource;
    }

    public String getCandidateName() {
        return candidateName;
    }

    public void setCandidateName(String candidateName) {
        this.candidateName = candidateName;
    }

    public String getCandidateJob() {
        return candidateJob;
    }

    public void setCandidateJob(String candidateJob) {
        this.candidateJob = candidateJob;
    }

    public String getCandidateDescription() {
        return candidateDescription;
    }

    public void setCandidateDescription(String candidateDescription) {
        this.candidateDescription = candidateDescription;
    }

    @JsonIgnore
    public String getCandidateResume() {
        return candidateResume;
    }

    public void setCandidateResume(String candidateResume) {
        this.candidateResume = candidateResume;
    }

    public String getCandidateOnlineLink() {
        return candidateOnlineLink;
    }

    public void setCandidateOnlineLink(String candidateOnlineLink) {
        this.candidateOnlineLink = candidateOnlineLink;
    }

    public String getCandidateContact() {
        return candidateContact;
    }

    public void setCandidateContact(String candidateContact) {
        this.candidateContact = candidateContact;
    }

    public String getCandidateChatStatus() {
        return candidateChatStatus;
    }

    public void setCandidateChatStatus(String candidateChatStatus) {
        this.candidateChatStatus = candidateChatStatus;
    }

    public Instant getCandidateLastChatTime() {
        return candidateLastChatTime;
    }

    public void setCandidateLastChatTime(Instant candidateLastChatTime) {
        this.candidateLastChatTime = candidateLastChatTime;
    }

    public Boolean getCandidateIsUploaded() {
        return candidateIsUploaded;
    }

    public void setCandidateIsUploaded(Boolean candidateIsUploaded) {
        this.candidateIsUploaded = candidateIsUploaded;
    }

    public Integer getRelateChannel() {
        return relateChannel;
    }

    public void setRelateChannel(Integer relateChannel) {
        this.relateChannel = relateChannel;
    }

    public Integer getRelateAccount() {
        return relateAccount;
    }

    public void setRelateAccount(Integer relateAccount) {
        this.relateAccount = relateAccount;
    }

    public String getSourceTaskId() {
        return sourceTaskId;
    }

    public void setSourceTaskId(String sourceTaskId) {
        this.sourceTaskId = sourceTaskId;
    }

    public Long getSourceAttemptId() {
        return sourceAttemptId;
    }

    public void setSourceAttemptId(Long sourceAttemptId) {
        this.sourceAttemptId = sourceAttemptId;
    }

    public String getResumeFileUri() {
        return resumeFileUri;
    }

    public void setResumeFileUri(String resumeFileUri) {
        this.resumeFileUri = resumeFileUri;
    }

    public String getResumeFileName() {
        return resumeFileName;
    }

    public void setResumeFileName(String resumeFileName) {
        this.resumeFileName = resumeFileName;
    }

    public String getResumeMimeType() {
        return resumeMimeType;
    }

    public void setResumeMimeType(String resumeMimeType) {
        this.resumeMimeType = resumeMimeType;
    }

    public Long getResumeSize() {
        return resumeSize;
    }

    public void setResumeSize(Long resumeSize) {
        this.resumeSize = resumeSize;
    }

    public String getClaimStatus() {
        return claimStatus;
    }

    public void setClaimStatus(String claimStatus) {
        this.claimStatus = claimStatus;
    }

    @JsonIgnore
    public String getClaimToken() {
        return claimToken;
    }

    public void setClaimToken(String claimToken) {
        this.claimToken = claimToken;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public void setClaimedAt(Instant claimedAt) {
        this.claimedAt = claimedAt;
    }

    public String getReplyTaskId() {
        return replyTaskId;
    }

    public void setReplyTaskId(String replyTaskId) {
        this.replyTaskId = replyTaskId;
    }

    public String getPlatformAssetId() {
        return platformAssetId;
    }

    public void setPlatformAssetId(String platformAssetId) {
        this.platformAssetId = platformAssetId;
    }

    public String getProfileStatus() {
        return profileStatus;
    }

    public void setProfileStatus(String profileStatus) {
        this.profileStatus = profileStatus;
    }

    public String getProfileRawJson() {
        return profileRawJson;
    }

    public void setProfileRawJson(String profileRawJson) {
        this.profileRawJson = profileRawJson;
    }

    public String getProfileRawSha256() {
        return profileRawSha256;
    }

    public void setProfileRawSha256(String profileRawSha256) {
        this.profileRawSha256 = profileRawSha256;
    }

    public String getProfileJson() {
        return profileJson;
    }

    public void setProfileJson(String profileJson) {
        this.profileJson = profileJson;
    }

    public Integer getProfileAge() {
        return profileAge;
    }

    public void setProfileAge(Integer profileAge) {
        this.profileAge = profileAge;
    }

    public Integer getProfileWorkYears() {
        return profileWorkYears;
    }

    public void setProfileWorkYears(Integer profileWorkYears) {
        this.profileWorkYears = profileWorkYears;
    }

    public String getProfileGender() {
        return profileGender;
    }

    public void setProfileGender(String profileGender) {
        this.profileGender = profileGender;
    }

    public String getProfileEducation() {
        return profileEducation;
    }

    public void setProfileEducation(String profileEducation) {
        this.profileEducation = profileEducation;
    }

    public String getProfileSchoolType() {
        return profileSchoolType;
    }

    public void setProfileSchoolType(String profileSchoolType) {
        this.profileSchoolType = profileSchoolType;
    }

    public Boolean getProfileIsPrivateUndergrad() {
        return profileIsPrivateUndergrad;
    }

    public void setProfileIsPrivateUndergrad(Boolean profileIsPrivateUndergrad) {
        this.profileIsPrivateUndergrad = profileIsPrivateUndergrad;
    }

    public Boolean getProfileIsUnified() {
        return profileIsUnified;
    }

    public void setProfileIsUnified(Boolean profileIsUnified) {
        this.profileIsUnified = profileIsUnified;
    }

    public String getProfileLocation() {
        return profileLocation;
    }

    public void setProfileLocation(String profileLocation) {
        this.profileLocation = profileLocation;
    }

    public Integer getProfileSalaryMin() {
        return profileSalaryMin;
    }

    public void setProfileSalaryMin(Integer profileSalaryMin) {
        this.profileSalaryMin = profileSalaryMin;
    }

    public Integer getProfileSalaryMax() {
        return profileSalaryMax;
    }

    public void setProfileSalaryMax(Integer profileSalaryMax) {
        this.profileSalaryMax = profileSalaryMax;
    }

    public String getProfileJobNature() {
        return profileJobNature;
    }

    public void setProfileJobNature(String profileJobNature) {
        this.profileJobNature = profileJobNature;
    }

    public String getProfileJobSearchStatus() {
        return profileJobSearchStatus;
    }

    public void setProfileJobSearchStatus(String profileJobSearchStatus) {
        this.profileJobSearchStatus = profileJobSearchStatus;
    }

    public String getProfileModel() {
        return profileModel;
    }

    public void setProfileModel(String profileModel) {
        this.profileModel = profileModel;
    }

    public Instant getProfileExtractedAt() {
        return profileExtractedAt;
    }

    public void setProfileExtractedAt(Instant profileExtractedAt) {
        this.profileExtractedAt = profileExtractedAt;
    }

    public Integer getProfileAttempts() {
        return profileAttempts;
    }

    public void setProfileAttempts(Integer profileAttempts) {
        this.profileAttempts = profileAttempts;
    }

    public String getProfileError() {
        return profileError;
    }

    public void setProfileError(String profileError) {
        this.profileError = profileError;
    }

    public Instant getCollectedAt() {
        return collectedAt;
    }

    public void setCollectedAt(Instant collectedAt) {
        this.collectedAt = collectedAt;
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
