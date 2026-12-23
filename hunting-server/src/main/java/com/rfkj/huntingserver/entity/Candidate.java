package com.rfkj.huntingserver.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_candidate")
public class Candidate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    // 唯一key  candidateName + candidateJob + candidateSource
    private String uniqueKey;
    // 候选人来源渠道
    private String candidateSource;
    // 候选人名称
    private String candidateName;
    // 候选人职位
    private String candidateJob;
    // 候选人描述
    private String candidateDescription;
    // 简历
    private String candidateResume;
    // 在线链接
    private String candidateOnlineLink;
    // 候选人联系方式
    private String candidateContact;
    // 候选人沟通状态  已沟通，已经获取简历，未回复
    private String candidateChatStatus;
    // 最近一次沟通时间
    private String candidateLastChatTime;
    // 是否已经上传至平台
    private Boolean candidateIsUploaded;

    public Candidate() {
    }

    public Integer getId() {
        return this.id;
    }

    public String getUniqueKey() {
        return this.uniqueKey;
    }

    public String getCandidateSource() {
        return this.candidateSource;
    }

    public String getCandidateName() {
        return this.candidateName;
    }

    public String getCandidateJob() {
        return this.candidateJob;
    }

    public String getCandidateDescription() {
        return this.candidateDescription;
    }

    public String getCandidateResume() {
        return this.candidateResume;
    }

    public String getCandidateOnlineLink() {
        return this.candidateOnlineLink;
    }

    public String getCandidateContact() {
        return this.candidateContact;
    }

    public String getCandidateChatStatus() {
        return this.candidateChatStatus;
    }

    public String getCandidateLastChatTime() {
        return this.candidateLastChatTime;
    }

    public Boolean getCandidateIsUploaded() {
        return this.candidateIsUploaded;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setUniqueKey(String uniqueKey) {
        this.uniqueKey = uniqueKey;
    }

    public void setCandidateSource(String candidateSource) {
        this.candidateSource = candidateSource;
    }

    public void setCandidateName(String candidateName) {
        this.candidateName = candidateName;
    }

    public void setCandidateJob(String candidateJob) {
        this.candidateJob = candidateJob;
    }

    public void setCandidateDescription(String candidateDescription) {
        this.candidateDescription = candidateDescription;
    }

    public void setCandidateResume(String candidateResume) {
        this.candidateResume = candidateResume;
    }

    public void setCandidateOnlineLink(String candidateOnlineLink) {
        this.candidateOnlineLink = candidateOnlineLink;
    }

    public void setCandidateContact(String candidateContact) {
        this.candidateContact = candidateContact;
    }

    public void setCandidateChatStatus(String candidateChatStatus) {
        this.candidateChatStatus = candidateChatStatus;
    }

    public void setCandidateLastChatTime(String candidateLastChatTime) {
        this.candidateLastChatTime = candidateLastChatTime;
    }

    public void setCandidateIsUploaded(Boolean candidateIsUploaded) {
        this.candidateIsUploaded = candidateIsUploaded;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof Candidate)) return false;
        Candidate other = (Candidate) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$candidateIsUploaded = this.getCandidateIsUploaded();
        Object other$candidateIsUploaded = other.getCandidateIsUploaded();
        if (this$candidateIsUploaded == null ? other$candidateIsUploaded != null : !this$candidateIsUploaded.equals(other$candidateIsUploaded)) return false;
        Object this$uniqueKey = this.getUniqueKey();
        Object other$uniqueKey = other.getUniqueKey();
        if (this$uniqueKey == null ? other$uniqueKey != null : !this$uniqueKey.equals(other$uniqueKey)) return false;
        Object this$candidateSource = this.getCandidateSource();
        Object other$candidateSource = other.getCandidateSource();
        if (this$candidateSource == null ? other$candidateSource != null : !this$candidateSource.equals(other$candidateSource)) return false;
        Object this$candidateName = this.getCandidateName();
        Object other$candidateName = other.getCandidateName();
        if (this$candidateName == null ? other$candidateName != null : !this$candidateName.equals(other$candidateName)) return false;
        Object this$candidateJob = this.getCandidateJob();
        Object other$candidateJob = other.getCandidateJob();
        if (this$candidateJob == null ? other$candidateJob != null : !this$candidateJob.equals(other$candidateJob)) return false;
        Object this$candidateDescription = this.getCandidateDescription();
        Object other$candidateDescription = other.getCandidateDescription();
        if (this$candidateDescription == null ? other$candidateDescription != null : !this$candidateDescription.equals(other$candidateDescription)) return false;
        Object this$candidateResume = this.getCandidateResume();
        Object other$candidateResume = other.getCandidateResume();
        if (this$candidateResume == null ? other$candidateResume != null : !this$candidateResume.equals(other$candidateResume)) return false;
        Object this$candidateOnlineLink = this.getCandidateOnlineLink();
        Object other$candidateOnlineLink = other.getCandidateOnlineLink();
        if (this$candidateOnlineLink == null ? other$candidateOnlineLink != null : !this$candidateOnlineLink.equals(other$candidateOnlineLink)) return false;
        Object this$candidateContact = this.getCandidateContact();
        Object other$candidateContact = other.getCandidateContact();
        if (this$candidateContact == null ? other$candidateContact != null : !this$candidateContact.equals(other$candidateContact)) return false;
        Object this$candidateChatStatus = this.getCandidateChatStatus();
        Object other$candidateChatStatus = other.getCandidateChatStatus();
        if (this$candidateChatStatus == null ? other$candidateChatStatus != null : !this$candidateChatStatus.equals(other$candidateChatStatus)) return false;
        Object this$candidateLastChatTime = this.getCandidateLastChatTime();
        Object other$candidateLastChatTime = other.getCandidateLastChatTime();
        if (this$candidateLastChatTime == null ? other$candidateLastChatTime != null : !this$candidateLastChatTime.equals(other$candidateLastChatTime)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof Candidate;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $candidateIsUploaded = this.getCandidateIsUploaded();
        result = result * PRIME + ($candidateIsUploaded == null ? 43 : $candidateIsUploaded.hashCode());
        Object $uniqueKey = this.getUniqueKey();
        result = result * PRIME + ($uniqueKey == null ? 43 : $uniqueKey.hashCode());
        Object $candidateSource = this.getCandidateSource();
        result = result * PRIME + ($candidateSource == null ? 43 : $candidateSource.hashCode());
        Object $candidateName = this.getCandidateName();
        result = result * PRIME + ($candidateName == null ? 43 : $candidateName.hashCode());
        Object $candidateJob = this.getCandidateJob();
        result = result * PRIME + ($candidateJob == null ? 43 : $candidateJob.hashCode());
        Object $candidateDescription = this.getCandidateDescription();
        result = result * PRIME + ($candidateDescription == null ? 43 : $candidateDescription.hashCode());
        Object $candidateResume = this.getCandidateResume();
        result = result * PRIME + ($candidateResume == null ? 43 : $candidateResume.hashCode());
        Object $candidateOnlineLink = this.getCandidateOnlineLink();
        result = result * PRIME + ($candidateOnlineLink == null ? 43 : $candidateOnlineLink.hashCode());
        Object $candidateContact = this.getCandidateContact();
        result = result * PRIME + ($candidateContact == null ? 43 : $candidateContact.hashCode());
        Object $candidateChatStatus = this.getCandidateChatStatus();
        result = result * PRIME + ($candidateChatStatus == null ? 43 : $candidateChatStatus.hashCode());
        Object $candidateLastChatTime = this.getCandidateLastChatTime();
        result = result * PRIME + ($candidateLastChatTime == null ? 43 : $candidateLastChatTime.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "Candidate(id=" + this.getId() + ", uniqueKey=" + this.getUniqueKey() + ", candidateSource=" + this.getCandidateSource() + ", candidateName=" + this.getCandidateName() + ", candidateJob=" + this.getCandidateJob() + ", candidateDescription=" + this.getCandidateDescription() + ", candidateResume=" + this.getCandidateResume() + ", candidateOnlineLink=" + this.getCandidateOnlineLink() + ", candidateContact=" + this.getCandidateContact() + ", candidateChatStatus=" + this.getCandidateChatStatus() + ", candidateLastChatTime=" + this.getCandidateLastChatTime() + ", candidateIsUploaded=" + this.getCandidateIsUploaded() + ")";
    }
}
