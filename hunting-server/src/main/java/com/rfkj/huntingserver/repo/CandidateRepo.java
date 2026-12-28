package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Candidate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CandidateRepo extends JpaRepository<Candidate, Integer>, JpaSpecificationExecutor<Candidate> {

    Optional<Candidate> findByCandidateSourceAndExternalId(String candidateSource, String externalId);

    Optional<Candidate> findFirstByUniqueKeyAndExternalIdIsNullOrderByIdAsc(String uniqueKey);

    /** 抢占超时仍未回传的记录，由补偿任务判定重发或释放。 */
    List<Candidate> findByClaimStatusAndClaimedAtBeforeOrderByIdAsc(String claimStatus, Instant cutoff);

    /**
     * 原子抢占：只有仍处 AVAILABLE 的候选人会被置为 CLAIMED，返回真实抢到的条数。
     *
     * <p>用条件更新而不是「读-改-写」：MQ 消费线程、补齐任务、补偿任务三方可能同时选中同一批候选人，
     * 而一个候选人只允许被消费一次。调用方按返回值决定是否需要从候选池补选。</p>
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = 'CLAIMED', c.claimToken = :token, c.claimedAt = :now, "
            + "c.replyTaskId = :taskId, c.updatedAt = :now "
            + "where c.id in :ids and c.claimStatus = 'AVAILABLE' and (c.collectedAt is null or c.collectedAt >= :cutoff) "
            + "and (c.candidateIsUploaded is null or c.candidateIsUploaded = false) and c.platformAssetId is null "
            + "and not exists (select 1 from HuntingUpload u where u.candidateId = c.id "
            + "and u.status in ('SENT', 'UNKNOWN', 'SENDING', 'PENDING'))")
    int claimAvailable(@Param("ids") Collection<Integer> ids,
                       @Param("token") String token,
                       @Param("taskId") String taskId,
                       @Param("cutoff") Instant cutoff, @Param("now") Instant now);

    /** 抢占后精确释放：令牌不匹配说明已被其他流程接管，不动。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = 'AVAILABLE', c.claimToken = null, c.claimedAt = null, "
            + "c.replyTaskId = null, c.updatedAt = :now "
            + "where c.id = :id and c.claimStatus = 'CLAIMED' and c.claimToken = :token "
            + "and (c.candidateIsUploaded is null or c.candidateIsUploaded = false) and c.platformAssetId is null "
            + "and not exists (select 1 from HuntingUpload u where u.candidateId = c.id "
            + "and u.status in ('SENT', 'UNKNOWN', 'SENDING', 'PENDING'))")
    int releaseClaimed(@Param("id") Integer id, @Param("token") String token, @Param("now") Instant now);

    /** 运维只释放当前看见的抢占；任何未结束或可能已送达的上传占用都不可释放。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = case when c.collectedAt < :cutoff then 'EXPIRED' else 'AVAILABLE' end, "
            + "c.claimToken = null, c.claimedAt = null, c.replyTaskId = null, c.updatedAt = :now "
            + "where c.id = :id and c.claimStatus = 'CLAIMED' and (c.claimToken = :token "
            + "or (c.claimToken is null and :token is null)) "
            + "and (c.candidateIsUploaded is null or c.candidateIsUploaded = false) and c.platformAssetId is null "
            + "and not exists (select 1 from HuntingUpload u where u.candidateId = c.id and u.status <> 'FAILED')")
    int releaseManually(@Param("id") Integer id, @Param("token") String token,
                        @Param("cutoff") Instant cutoff, @Param("now") Instant now);

    /** 上传成功后置为终态 REPLIED，并记录平台返回的资产 ID。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = 'REPLIED', c.platformAssetId = :assetId, "
            + "c.candidateIsUploaded = true, c.updatedAt = :now "
            + "where c.id = :id and c.claimStatus = 'CLAIMED' and c.claimToken = :token")
    int markReplied(@Param("id") Integer id,
                    @Param("token") String token,
                    @Param("assetId") String assetId,
                    @Param("now") Instant now);

    /** 超过保留期仍未被消费的候选人置为 EXPIRED；已抢占/已回传的不受影响。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = 'EXPIRED', c.updatedAt = :now "
            + "where c.claimStatus = 'AVAILABLE' and c.collectedAt is not null and c.collectedAt < :cutoff")
    int expireAvailableBefore(@Param("cutoff") Instant cutoff, @Param("now") Instant now);

    /** 人工判定不可用（运维接口）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Candidate c set c.claimStatus = 'REJECTED', c.updatedAt = :now "
            + "where c.id = :id and c.claimStatus in ('AVAILABLE', 'RELEASED', 'EXPIRED')")
    int rejectIdle(@Param("id") Integer id, @Param("now") Instant now);

    /** 待抽取画像的候选人：PENDING，或失败但仍有重试次数。 */
    @Query("select c from Candidate c where c.profileStatus = 'PENDING' "
            + "or (c.profileStatus = 'FAILED' and c.profileAttempts < :maxAttempts) order by c.id asc")
    List<Candidate> findProfilePending(@Param("maxAttempts") int maxAttempts,
                                       org.springframework.data.domain.Pageable pageable);

    /** 画像复用：相同渠道原始字段已经抽过，直接取一份现成画像。 */
    Optional<Candidate> findFirstByProfileRawSha256AndProfileStatusOrderByIdAsc(String profileRawSha256,
                                                                               String profileStatus);
}
