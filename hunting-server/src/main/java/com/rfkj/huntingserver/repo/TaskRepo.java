package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Task;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TaskRepo extends JpaRepository<Task, Integer>, JpaSpecificationExecutor<Task> {
    boolean existsByTaskId(String taskId);

    boolean existsByMqRequestKey(String mqRequestKey);

    boolean existsByTaskIdAndIdNot(String taskId, Integer id);

    @Query("select t from Task t where t.taskId = ?1")
    Task findByTaskId(String taskId);

    @Modifying
    @Query("update Task t set t.taskStatus = 'REJECT' where t.taskId = ?1")
    void rejectJob(String taskId);
}
