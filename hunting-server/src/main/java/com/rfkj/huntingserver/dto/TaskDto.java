package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Task;

/**
 * 任务列表 DTO：params/result 只给摘要，避免整包大 JSON 拖慢列表。
 */
public record TaskDto(Integer id,
                      String traceId,
                      String taskId,
                      String taskType,
                      String taskStatus,
                      Integer targetCount,
                      Integer foundCount,
                      Integer uploadedCount,
                      String paramsBrief,
                      String resultBrief) {

    private static final int BRIEF_LENGTH = 80;

    public static TaskDto of(Task task) {
        return new TaskDto(
                task.getId(),
                task.getTraceId(),
                task.getTaskId(),
                task.getTaskType(),
                task.getTaskStatus(),
                task.getTargetCount(),
                task.getFoundCount(),
                task.getUploadedCount(),
                brief(task.getParamsPayload()),
                brief(task.getResultPayload())
        );
    }

    private static String brief(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= BRIEF_LENGTH ? flat : flat.substring(0, BRIEF_LENGTH) + "…";
    }
}
