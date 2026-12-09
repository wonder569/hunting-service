package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Candidate;

/**
 * 候选人新增/编辑表单 DTO。
 * uniqueKey 留空时由后端按 姓名|职位|来源 自动生成。
 */
public record CandidateForm(Integer id,
                            String uniqueKey,
                            String candidateSource,
                            String candidateName,
                            String candidateJob,
                            String candidateDescription,
                            String candidateResume,
                            String candidateOnlineLink,
                            String candidateContact,
                            String candidateChatStatus,
                            String candidateLastChatTime,
                            Boolean candidateIsUploaded) {

    public static CandidateForm of(Candidate candidate) {
        return new CandidateForm(candidate.getId(), candidate.getUniqueKey(), candidate.getCandidateSource(),
                candidate.getCandidateName(), candidate.getCandidateJob(), candidate.getCandidateDescription(),
                candidate.getCandidateResume(), candidate.getCandidateOnlineLink(), candidate.getCandidateContact(),
                candidate.getCandidateChatStatus(), candidate.getCandidateLastChatTime(),
                Boolean.TRUE.equals(candidate.getCandidateIsUploaded()));
    }
}
