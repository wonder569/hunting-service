package com.rfkj.huntingserver.dto;

import java.time.Instant;

public record QuartzJobView(
        String name,
        String group,
        String className,
        String description,
        String schedule,
        QuartzJobRequest.ScheduleType scheduleType,
        String cronExpression,
        Integer intervalSeconds,
        String state,
        Instant nextFireTime,
        Instant previousFireTime) {
}
