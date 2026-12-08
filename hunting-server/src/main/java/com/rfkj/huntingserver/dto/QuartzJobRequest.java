package com.rfkj.huntingserver.dto;

public record QuartzJobRequest(
        String name,
        String group,
        String className,
        String description,
        ScheduleType scheduleType,
        String cronExpression,
        Integer intervalSeconds) {

    public enum ScheduleType {
        CRON,
        INTERVAL
    }
}
