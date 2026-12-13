package com.rfkj.huntingserver.scheduling;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ScheduledTaskRepo extends JpaRepository<ScheduledGroovyTask, Integer>, JpaSpecificationExecutor<ScheduledGroovyTask> {
}
