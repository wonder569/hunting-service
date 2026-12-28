package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Candidate;

import java.time.Instant;

/**
 * 结果集列表项投影。
 *
 * <p>刻意排除 {@code candidateDescription}、{@code profileRawJson}、{@code profileJson}、
 * {@code profileError} 这几个 LONGTEXT：分页查询把大字段全捞出来既慢又占内存，
 * 需要看正文请走详情接口。</p>
 */
public record CandidateListItem(
        Integer id,
        String uniqueKey,
        String externalId,
        String candidateSource,
        String candidateName,
        String candidateJob,
        String candidateOnlineLink,
        String candidateContact,
        String candidateChatStatus,
        Instant candidateLastChatTime,
        Boolean candidateIsUploaded,
        Integer relateChannel,
        Integer relateAccount,
        String sourceTaskId,
        Long sourceAttemptId,
        String resumeFileUri,
        String resumeFileName,
        String resumeMimeType,
        Long resumeSize,
        String claimStatus,
        Instant claimedAt,
        String replyTaskId,
        String platformAssetId,
        String profileStatus,
        Integer profileAge,
        Integer profileWorkYears,
        String profileGender,
        String profileEducation,
        String profileLocation,
        Integer profileSalaryMin,
        Integer profileSalaryMax,
        Instant collectedAt,
        Instant createdAt,
        Instant updatedAt) {

    public static CandidateListItem from(Candidate c) {
        return new CandidateListItem(c.getId(), c.getUniqueKey(), c.getExternalId(), c.getCandidateSource(),
                c.getCandidateName(), c.getCandidateJob(), c.getCandidateOnlineLink(), c.getCandidateContact(),
                c.getCandidateChatStatus(), c.getCandidateLastChatTime(), c.getCandidateIsUploaded(),
                c.getRelateChannel(), c.getRelateAccount(), c.getSourceTaskId(), c.getSourceAttemptId(),
                c.getResumeFileUri(), c.getResumeFileName(), c.getResumeMimeType(), c.getResumeSize(),
                c.getClaimStatus(), c.getClaimedAt(), c.getReplyTaskId(), c.getPlatformAssetId(),
                c.getProfileStatus(), c.getProfileAge(), c.getProfileWorkYears(), c.getProfileGender(),
                c.getProfileEducation(), c.getProfileLocation(), c.getProfileSalaryMin(), c.getProfileSalaryMax(),
                c.getCollectedAt(), c.getCreatedAt(), c.getUpdatedAt());
    }
}
