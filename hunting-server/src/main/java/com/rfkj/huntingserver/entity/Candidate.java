package com.rfkj.huntingserver.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "t_candidate")
@Getter
@Setter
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
}
