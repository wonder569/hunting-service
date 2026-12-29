package com.rfkj.huntingserver.config;

import com.rfkj.huntingserver.scheduling.TaskDispatcher;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 任务队列调度参数，对应 application.yml 的 {@code app.task-queue}。
 *
 * <p>{@code dispatchIntervalMs} / {@code initialDelayMs} 由 {@link TaskDispatcher} 的
 * {@code @Scheduled} 占位符直接读取，这里保留字段用于配置绑定与文档化。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.task-queue")
public class TaskQueueProperties {

    /** 调度轮次间隔（毫秒）。 */
    private long dispatchIntervalMs = 5000;

    /** 启动后首轮调度的延迟（毫秒），留出节点与数据库就绪时间。 */
    private long initialDelayMs = 10000;

    /** 单个执行段从开始运行到超时的上限，避免节点失联后一直占用账号与节点。 */
    private int maxJobSeconds = 1800;

    /** 查询失败或取消后等待节点确认停止的最长时间。 */
    private int nodeConfirmationSeconds = 60;

    public int getNodeConfirmationSeconds() {
        return nodeConfirmationSeconds;
    }

    public void setNodeConfirmationSeconds(int nodeConfirmationSeconds) {
        this.nodeConfirmationSeconds = nodeConfirmationSeconds;
    }

    /** 调用前的派发尝试上限，也用于限制丢回执后的只读查询次数。 */
    private int maxSubmitAttempts = 3;

    /** 单轮调度最多派发的执行段数量。 */
    private int maxDispatchPerTick = 20;

    /** 执行线程数：节点工具是同步调用，线程数即服务端并发执行上限。 */
    private int workerThreads = 4;

    public long getDispatchIntervalMs() {
        return dispatchIntervalMs;
    }

    public void setDispatchIntervalMs(long dispatchIntervalMs) {
        this.dispatchIntervalMs = dispatchIntervalMs;
    }

    public long getInitialDelayMs() {
        return initialDelayMs;
    }

    public void setInitialDelayMs(long initialDelayMs) {
        this.initialDelayMs = initialDelayMs;
    }

    public int getMaxJobSeconds() {
        return maxJobSeconds;
    }

    public void setMaxJobSeconds(int maxJobSeconds) {
        this.maxJobSeconds = maxJobSeconds;
    }

    public int getMaxSubmitAttempts() {
        return maxSubmitAttempts;
    }

    public void setMaxSubmitAttempts(int maxSubmitAttempts) {
        this.maxSubmitAttempts = maxSubmitAttempts;
    }

    public int getMaxDispatchPerTick() {
        return maxDispatchPerTick;
    }

    public void setMaxDispatchPerTick(int maxDispatchPerTick) {
        this.maxDispatchPerTick = maxDispatchPerTick;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public void setWorkerThreads(int workerThreads) {
        this.workerThreads = workerThreads;
    }
}