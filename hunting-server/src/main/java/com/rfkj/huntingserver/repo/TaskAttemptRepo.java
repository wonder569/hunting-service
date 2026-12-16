package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.TaskAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    List<TaskAttempt> findByTaskIdOrderByIdAsc(String taskId);
}
