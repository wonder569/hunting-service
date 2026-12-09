package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.Task;

/**
 * 任务新增/编辑表单 DTO。
 * 列表 DTO 只给摘要，编辑表单才下发完整 params/result，便于人工修正。
 */
public record TaskForm(Integer id,
                       String traceId,
                       String taskId,
                       String idempotencyKey,
                       String paramsPayload,
                       String resultPayload,
                       String taskType,
                       String taskStatus,
                       Integer targetCount,
                       Integer foundCount,
                       Integer uploadedCount) {

    public static TaskForm of(Task task) {
        return new TaskForm(task.getId(), task.getTraceId(), task.getTaskId(), task.getIdempotencyKey(),
                task.getParamsPayload(), task.getResultPayload(), task.getTaskType(), task.getTaskStatus(),
                task.getTargetCount(), task.getFoundCount(), task.getUploadedCount());
    }
}
