package com.rfkj.huntingserver.task;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.task-queue")
public class TaskQueueProperties {
    /**
     * @Scheduled 使用同名配置；保留字段用于启动时绑定/文档化。
     */
    private long dispatchIntervalMs = 5000;
    private long initialDelayMs = 10000;
    /**
     * 单个作业从提交/开始运行到超时的上限，避免节点失联后一直占用执行段。
     */
    private int maxJobSeconds = 1800;
    /**
     * 一个执行段最多向节点提交作业的次数。
     */
    private int maxSubmitAttempts = 3;
    /**
     * 单轮调度最多派发的执行段数量。
     */
    private int maxDispatchPerTick = 20;

    public TaskQueueProperties() {
    }

    /**
     * @Scheduled 使用同名配置；保留字段用于启动时绑定/文档化。
     */
    public long getDispatchIntervalMs() {
        return this.dispatchIntervalMs;
    }

    public long getInitialDelayMs() {
        return this.initialDelayMs;
    }

    /**
     * 单个作业从提交/开始运行到超时的上限，避免节点失联后一直占用执行段。
     */
    public int getMaxJobSeconds() {
        return this.maxJobSeconds;
    }

    /**
     * 一个执行段最多向节点提交作业的次数。
     */
    public int getMaxSubmitAttempts() {
        return this.maxSubmitAttempts;
    }

    /**
     * 单轮调度最多派发的执行段数量。
     */
    public int getMaxDispatchPerTick() {
        return this.maxDispatchPerTick;
    }

    /**
     * @Scheduled 使用同名配置；保留字段用于启动时绑定/文档化。
     */
    public void setDispatchIntervalMs(long dispatchIntervalMs) {
        this.dispatchIntervalMs = dispatchIntervalMs;
    }

    public void setInitialDelayMs(long initialDelayMs) {
        this.initialDelayMs = initialDelayMs;
    }

    /**
     * 单个作业从提交/开始运行到超时的上限，避免节点失联后一直占用执行段。
     */
    public void setMaxJobSeconds(int maxJobSeconds) {
        this.maxJobSeconds = maxJobSeconds;
    }

    /**
     * 一个执行段最多向节点提交作业的次数。
     */
    public void setMaxSubmitAttempts(int maxSubmitAttempts) {
        this.maxSubmitAttempts = maxSubmitAttempts;
    }

    /**
     * 单轮调度最多派发的执行段数量。
     */
    public void setMaxDispatchPerTick(int maxDispatchPerTick) {
        this.maxDispatchPerTick = maxDispatchPerTick;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof TaskQueueProperties)) return false;
        TaskQueueProperties other = (TaskQueueProperties) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.getDispatchIntervalMs() != other.getDispatchIntervalMs()) return false;
        if (this.getInitialDelayMs() != other.getInitialDelayMs()) return false;
        if (this.getMaxJobSeconds() != other.getMaxJobSeconds()) return false;
        if (this.getMaxSubmitAttempts() != other.getMaxSubmitAttempts()) return false;
        if (this.getMaxDispatchPerTick() != other.getMaxDispatchPerTick()) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof TaskQueueProperties;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        long $dispatchIntervalMs = this.getDispatchIntervalMs();
        result = result * PRIME + (int) ($dispatchIntervalMs >>> 32 ^ $dispatchIntervalMs);
        long $initialDelayMs = this.getInitialDelayMs();
        result = result * PRIME + (int) ($initialDelayMs >>> 32 ^ $initialDelayMs);
        result = result * PRIME + this.getMaxJobSeconds();
        result = result * PRIME + this.getMaxSubmitAttempts();
        result = result * PRIME + this.getMaxDispatchPerTick();
        return result;
    }

    @Override
    public String toString() {
        return "TaskQueueProperties(dispatchIntervalMs=" + this.getDispatchIntervalMs() + ", initialDelayMs=" + this.getInitialDelayMs() + ", maxJobSeconds=" + this.getMaxJobSeconds() + ", maxSubmitAttempts=" + this.getMaxSubmitAttempts() + ", maxDispatchPerTick=" + this.getMaxDispatchPerTick() + ")";
    }
}
