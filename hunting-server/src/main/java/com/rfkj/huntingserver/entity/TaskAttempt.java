package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

/**
 * 服务端任务队列的执行段。
 *
 * <p>队列不把业务任务直接放到节点上：服务端先把一段执行意图（通道 + 工具 + 参数）
 * 落到本表，调度器再选择空闲账号/节点，通过节点作业接口提交并轮询。一个执行段在同一
 * 时刻只能绑定一个节点，状态为 SUBMITTED/RUNNING 时该节点被占用。</p>
 */
@Entity
@Table(name = "t_task_attempt", indexes = {@Index(name = "idx_task_attempt_queue", columnList = "status,priority,queued_at"), @Index(name = "idx_task_attempt_node_status", columnList = "node_id,status"), @Index(name = "idx_task_attempt_task", columnList = "task_id")})
@Getter
@Setter
public class TaskAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "task_id", length = 255, nullable = false)
    private String taskId;
    @Column(name = "channel_id")
    private Integer channelId;
    /**
     * 调度器选中并绑定到节点后写入的账号；节点被占用期间不为空。
     */
    @Column(name = "account_id")
    private Integer accountId;
    /**
     * 调度器选中并绑定后的节点；节点被占用期间不为空。
     */
    @Column(name = "node_id")
    private Integer nodeId;
    @Column(name = "status", length = 32, nullable = false)
    private String status;
    /**
     * 节点作业幂等键。提交前即持久化，崩溃恢复时重复提交同一作业。
     */
    @Column(name = "job_key", length = 128, unique = true)
    private String jobKey;
    @Column(name = "job_id", length = 64)
    private String jobId;
    @Column(name = "tool_name", length = 255, nullable = false)
    private String toolName;
    /**
     * 规范化传给节点工具的参数 JSON；账号/Profile 由服务端按队列选中的账号注入。
     */
    @Lob
    @Column(name = "arguments_payload", columnDefinition = "LONGTEXT")
    private String argumentsPayload;
    @Lob
    @Column(name = "result_payload", columnDefinition = "LONGTEXT")
    private String resultPayload;
    @Column(name = "error_code", length = 64)
    private String errorCode;
    @Lob
    @Column(name = "reason", columnDefinition = "LONGTEXT")
    private String reason;
    /**
     * 已向节点提交的次数；用于限制重复提交/节点重启后的重试。
     */
    @Column(name = "submit_count")
    private Integer submitCount;
    @Column(name = "priority")
    private Integer priority;
    @Column(name = "queued_at")
    private Instant queuedAt;
    @Column(name = "submitted_at")
    private Instant submittedAt;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "last_poll_at")
    private Instant lastPollAt;
    @Column(name = "ended_at")
    private Instant endedAt;

    public TaskAttempt() {
    }
}
