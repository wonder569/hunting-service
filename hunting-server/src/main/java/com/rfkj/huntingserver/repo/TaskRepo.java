package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Task;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface TaskRepo extends JpaRepository<Task, Integer>, JpaSpecificationExecutor<Task> {
    boolean existsByTaskId(String taskId);

    boolean existsByMqRequestKey(String mqRequestKey);

    boolean existsByTaskIdAndIdNot(String taskId, Integer id);

    @Query("select t from Task t where t.taskId = ?1")
    Task findByTaskId(String taskId);

    @Modifying
    @Query("update Task t set t.taskStatus = 'REJECT' where t.taskId = ?1")
    void rejectJob(String taskId);

    // ------------------------------------------------------------ 寻人长任务

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.taskId = :taskId")
    Task lockByTaskId(@Param("taskId") String taskId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.id = :id")
    Task lockById(@Param("id") Integer id);

    @Query("select t.taskId from Task t where t.mqRequestKey is not null and t.taskType = 'COLLECT' "
            + "and t.targetCount > 0 and (t.taskStatus in ('PENDING', 'RUNNING', 'FAILED') "
            + "or (t.taskStatus = 'SUCCESS' and t.callbackRefreshPending = true)) "
            + "and (t.callbackRefreshPending = true or (t.callbackStatus is null "
            + "or t.callbackStatus not in ('completed', 'failed'))) "
            + "and t.callbackBlockedStatus is null "
            + "and (t.lastFulfillAt is null or timestampadd(second, t.fulfillBackoffSeconds, t.lastFulfillAt) <= :now "
            + "or ((t.cancelRequested = true or t.uploadedCount >= t.targetCount or t.taskEndTime <= :now) "
            + "and t.callbackError is null)) order by t.lastFulfillAt asc, t.id asc")
    List<String> findDueHuntingTasks(@Param("now") Instant now, Pageable pageable);

    @Query("select t.taskId from Task t where t.mqRequestKey is not null and t.taskType = 'COLLECT' "
            + "and t.targetCount > 0 and (t.cancelRequested = true or t.uploadedCount >= t.targetCount "
            + "or t.taskEndTime <= :now or t.taskStatus = 'FAILED') "
            + "and (exists (select 1 from TaskAttempt a where a.taskId = t.taskId and a.status in ('QUEUED', 'SUBMITTED')) "
            + "or exists (select 1 from HuntingUpload u where u.taskId = t.taskId and u.status = 'PENDING')) "
            + "order by t.id asc")
    List<String> findStoppedHuntingTasksWithPendingWork(@Param("now") Instant now, Pageable pageable);

    @Query("select t from Task t where t.mqRequestKey is not null and t.taskType = 'COLLECT' "
            + "and t.taskStatus in ('PENDING', 'RUNNING') and t.cancelRequested = false and t.callbackBlockedStatus is null "
            + "and t.uploadedCount < t.targetCount and (t.taskEndTime is null or t.taskEndTime > :now) order by t.id asc")
    List<Task> findOpenHuntingTasks(@Param("now") Instant now);

}
