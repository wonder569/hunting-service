package com.rfkj.huntingserver.entity;

import lombok.Data;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Data
@Table(name = "t_task")
public class Task {
    

    // ID
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    // traceId
    private String traceId;

    // 任务ID
    private String taskId;

    private String idempotencyKey;

    // 任务参数
    private String paramsPayload;

    // 任务结果
    private String resultPayload;

    // 任务类型
    private String taskType;

    // 任务状态
    private String taskStatus;

    // 目标上传数量
    private Integer targetCount;

    // 已经找到数量
    private Integer foundCount;

    // 已经上传数量
    private Integer uploadedCount;
}
