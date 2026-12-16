package com.rfkj.huntingserver.task;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.task-queue")
public class TaskQueueProperties {

    /** @Scheduled 使用同名配置；保留字段用于启动时绑定/文档化。 */
    private long dispatchIntervalMs = 5000;
    private long initialDelayMs = 10000;

    /** 单个作业从提交/开始运行到超时的上限，避免节点失联后一直占用执行段。 */
    private int maxJobSeconds = 1800;

    /** 一个执行段最多向节点提交作业的次数。 */
    private int maxSubmitAttempts = 3;

    /** 单轮调度最多派发的执行段数量。 */
    private int maxDispatchPerTick = 20;
}
