package com.rfkj.huntingserver.dto;

/**
 * 采集脚本 / 执行段回流候选人时提交的字段。
 *
 * <p>用可变 JavaBean 而不是 record：Groovy 脚本可以直接
 * {@code services.getCandidates().upsert(new CandidateUpsert(candidateName: '张三', ...))}
 * 这样按名赋值，Java 侧也用 setter。</p>
 *
 * <p>必填只有 {@code candidateSource} 与 {@code candidateName}；其余缺失就留空。
 * {@code externalId} 强烈建议给出——它是并发去重的唯一可靠键，缺失时只能退回
 * {@code name|job|source} 这个较弱的业务键。</p>
 *
 * <p>时间字段用字符串承接：脚本侧可能是 epoch 毫秒、{@code 2026-12-09 10:00:00} 或 ISO-8601，
 * 由 {@link com.rfkj.huntingserver.service.CandidateService} 宽松解析，解析不了按 null 处理。</p>
 */
public class CandidateUpsert {

    private String candidateSource;
    private String externalId;
    private String candidateName;
    private String candidateJob;
    private String candidateDescription;
    private String candidateOnlineLink;
    private String candidateContact;
    private String candidateChatStatus;
    private String candidateLastChatTime;

    private Integer relateChannel;
    private Integer relateAccount;
    private String sourceTaskId;
    private Long sourceAttemptId;

    /** 简历产物 URI（截图 PNG 或下载的 PDF），回传平台时按此取字节。 */
    private String resumeFileUri;
    /** 内容寻址文件名 {sha256}.{ext}；命中本服务存储时可跳过 HTTP 直接读本地文件。 */
    private String resumeFileName;
    private String resumeMimeType;
    private Long resumeSize;

    /**
     * 渠道原始结构化字段（Map 或 JSON 字符串），作为 LLM 归一化画像的输入。
     * 内容变化才会触发重抽。
     */
    private Object profileRaw;

    private String collectedAt;

    public String getCandidateSource() {
        return candidateSource;
    }

    public void setCandidateSource(String candidateSource) {
        this.candidateSource = candidateSource;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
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

    public String getCandidateLastChatTime() {
        return candidateLastChatTime;
    }

    public void setCandidateLastChatTime(String candidateLastChatTime) {
        this.candidateLastChatTime = candidateLastChatTime;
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

    public Object getProfileRaw() {
        return profileRaw;
    }

    public void setProfileRaw(Object profileRaw) {
        this.profileRaw = profileRaw;
    }

    public String getCollectedAt() {
        return collectedAt;
    }

    public void setCollectedAt(String collectedAt) {
        this.collectedAt = collectedAt;
    }
}
