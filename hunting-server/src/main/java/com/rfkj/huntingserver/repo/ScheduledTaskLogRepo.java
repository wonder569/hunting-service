package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.ScheduledTaskLog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScheduledTaskLogRepo extends JpaRepository<ScheduledTaskLog, Long> {

    Page<ScheduledTaskLog> findByTaskId(Integer taskId, Pageable pageable);
}
