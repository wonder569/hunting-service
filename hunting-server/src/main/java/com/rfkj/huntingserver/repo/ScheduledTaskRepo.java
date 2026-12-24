package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.ScheduledTask;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ScheduledTaskRepo extends JpaRepository<ScheduledTask, Integer>,
        JpaSpecificationExecutor<ScheduledTask> {
}
