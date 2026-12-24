package com.rfkj.huntingserver.entity;

import java.util.List;

/** 服务端任务执行段状态。 */
public final class TaskAttemptStatus {

    public static final String QUEUED = "QUEUED";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    /** 这些状态表示节点仍被该执行段占用。 */
    public static final List<String> ACTIVE = List.of(SUBMITTED, RUNNING);

    private TaskAttemptStatus() {
    }
}
