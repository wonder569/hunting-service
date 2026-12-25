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

    public String getCandidateLastChatTime() {
        return candidateLastChatTime;
    }

    public void setCandidateLastChatTime(String candidateLastChatTime) {
        this.candidateLastChatTime = candidateLastChatTime;
    }

    public Boolean getCandidateIsUploaded() {
        return candidateIsUploaded;
    }

    public void setCandidateIsUploaded(Boolean candidateIsUploaded) {
        this.candidateIsUploaded = candidateIsUploaded;
    }
}
