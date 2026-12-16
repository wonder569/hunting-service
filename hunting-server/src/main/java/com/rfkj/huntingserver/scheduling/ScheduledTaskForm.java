package com.rfkj.huntingserver.scheduling;

public record ScheduledTaskForm(String title,
                                String cronExpression,
                                String timeZone,
                                Boolean enabled,
                                String scriptContent,
                                String paramsJson) {
}
