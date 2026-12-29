package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.TaskAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface TaskAttemptRepo extends JpaRepository<TaskAttempt, Long>, JpaSpecificationExecutor<TaskAttempt> {

    boolean existsByJobKey(String jobKey);

    long countByStatus(String status);

    List<TaskAttempt> findByStatusIn(Collection<String> statuses);

    List<TaskAttempt> findByStatusOrderByPriorityDescQueuedAtAscIdAsc(String status);

    @Query("select distinct a.nodeId from TaskAttempt a where a.nodeId is not null and a.status in :statuses")
    List<Integer> findActiveNodeIds(@Param("statuses") Collection<String> statuses);

    @Query("select distinct a.taskId from TaskAttempt a where a.status in :statuses")
    List<String> findActiveTaskIds(@Param("statuses") Collection<String> statuses);

    /** 已被活动执行段占用的账号：同一账号的浏览器 Profile 不能并发使用。 */
    @Query("select distinct a.accountId from TaskAttempt a where a.accountId is not null and a.status in :statuses")
    List<Integer> findActiveAccountIds(@Param("statuses") Collection<String> statuses);

    List<TaskAttempt> findByTaskIdOrderByIdAsc(String taskId);

    /** No node invocation can have happened for QUEUED/SUBMITTED; markRunning is a CAS. */
    @Modifying(flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'CANCELLED', a.errorCode = 'TASK_CANCELLED', "
            + "a.reason = :reason, a.endedAt = :now where a.taskId = :taskId "
            + "and a.status in ('QUEUED', 'SUBMITTED')")
    int cancelNotStarted(@Param("taskId") String taskId, @Param("reason") String reason, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.jobId = :jobId where a.id = :id and a.status = 'RUNNING' and a.jobId = :expected")
    int bindNodeTask(@Param("id") Long id, @Param("expected") String expected, @Param("jobId") String jobId);

    /** Persist the submission boundary before making any network request. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'RUNNING', a.jobId = :submitting, "
            + "a.startedAt = :now, a.lastPollAt = :now where a.id = :id and a.status = 'SUBMITTED'")
    int markNodeSubmitting(@Param("id") Long id, @Param("submitting") String submitting, @Param("now") Instant now);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.resultPayload = :payload, a.errorCode = 'RESULT_PENDING' "
            + "where a.id = :id and a.status = 'RUNNING' and (a.errorCode is null or a.errorCode <> 'RESULT_PENDING')")
    int stageResult(@Param("id") Long id, @Param("payload") String payload);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'CANCELLED', a.errorCode = 'COLLECTION_STOPPED', "
            + "a.reason = '寻人任务已停止采集', a.endedAt = :now where a.taskId = :taskId "
            + "and a.status in ('QUEUED', 'SUBMITTED')")
    int stopNotStartedCollection(@Param("taskId") String taskId, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = :status, a.errorCode = 'REVIEW_RESOLVED', "
            + "a.reason = :reason, a.endedAt = :now where a.id = :id and a.status = 'NEEDS_REVIEW'")
    int resolveReview(@Param("id") Long id, @Param("status") String status,
                      @Param("reason") String reason, @Param("now") Instant now);

    /**
     * 抢占排队执行段：只有仍是 QUEUED 时才绑定账号/节点并转入 SUBMITTED。
     * 条件更新保证同一执行段不会被重复派发。
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'SUBMITTED', a.accountId = :accountId, a.nodeId = :nodeId, "
            + "a.submitCount = coalesce(a.submitCount, 0) + 1, a.submittedAt = :submittedAt "
            + "where a.id = :id and a.status = 'QUEUED'")
    int claimIfQueued(@Param("id") Long id,
                      @Param("accountId") Integer accountId,
                      @Param("nodeId") Integer nodeId,
                      @Param("submittedAt") Instant submittedAt);

    /** 开始执行：SUBMITTED → RUNNING，记录 startedAt 供超时判定使用。 */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'RUNNING', a.startedAt = :startedAt, a.lastPollAt = :startedAt "
            + "where a.id = :id and a.status = 'SUBMITTED'")
    int markRunning(@Param("id") Long id, @Param("startedAt") Instant startedAt);

    /**
     * 写入终态：只有执行段仍处于活动状态（SUBMITTED/RUNNING）时才生效。
     * 超时清扫与执行线程可能同时得出结果，条件更新保证先写入的一方胜出，
     * 返回 0 表示已被超时/取消处理，调用方应丢弃本次结果。
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = :status, a.resultPayload = :resultPayload, "
            + "a.errorCode = :errorCode, a.reason = :reason, a.endedAt = :endedAt, a.lastPollAt = :endedAt "
            + "where a.id = :id and a.status in ('SUBMITTED', 'RUNNING') "
            + "and (:errorCode is null or :errorCode <> 'OUTCOME_UNKNOWN' or a.errorCode is null or a.errorCode <> 'RESULT_PENDING')")
    int finishIfActive(@Param("id") Long id,
                       @Param("status") String status,
                       @Param("resultPayload") String resultPayload,
                       @Param("errorCode") String errorCode,
                       @Param("reason") String reason,
                       @Param("endedAt") Instant endedAt);

    /**
     * 重新排队：清空本轮的节点绑定时间戳，保留 submitCount 以限制重试次数。
     * 同样只在活动状态下生效，避免把已判超时的执行段复活。
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TaskAttempt a set a.status = 'QUEUED', a.queuedAt = :queuedAt, a.reason = :reason, "
            + "a.submittedAt = null, a.startedAt = null, a.lastPollAt = null, a.endedAt = null "
            + "where a.id = :id and a.status in ('SUBMITTED', 'RUNNING')")
    int requeueIfActive(@Param("id") Long id,
                        @Param("reason") String reason,
                        @Param("queuedAt") Instant queuedAt);
}