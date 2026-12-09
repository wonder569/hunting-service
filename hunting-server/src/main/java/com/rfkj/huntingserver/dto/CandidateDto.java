package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Candidate;

/**
 * 候选人列表 DTO：简历正文不下发，只给长度用于判断是否已抓取。
 */
public record CandidateDto(Integer id,
                           String candidateSource,
                           String candidateName,
                           String candidateJob,
                           String candidateDescription,
                           String candidateContact,
                           String candidateChatStatus,
                           String candidateLastChatTime,
                           Boolean candidateIsUploaded,
                           String candidateOnlineLink,
                           Integer resumeLength) {

    public static CandidateDto of(Candidate candidate) {
        String resume = candidate.getCandidateResume();
        return new CandidateDto(
                candidate.getId(),
                candidate.getCandidateSource(),
                candidate.getCandidateName(),
                candidate.getCandidateJob(),
                candidate.getCandidateDescription(),
                candidate.getCandidateContact(),
                candidate.getCandidateChatStatus(),
                candidate.getCandidateLastChatTime(),
                Boolean.TRUE.equals(candidate.getCandidateIsUploaded()),
                candidate.getCandidateOnlineLink(),
                resume == null ? 0 : resume.length()
        );
    }
}
