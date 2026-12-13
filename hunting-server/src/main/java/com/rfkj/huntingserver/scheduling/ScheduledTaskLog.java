package com.rfkj.huntingserver.scheduling;

import jakarta.persistence.*;
import lombok.Data;
import java.time.Instant;

@Entity
@Table(name = "t_scheduled_task_log", indexes = @Index(name = "idx_task_log_task", columnList = "taskId,id"))
@Data
public class ScheduledTaskLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Integer taskId;
    private String taskTitle;
    private String triggerType;
    private String status;
    private Instant startedAt;
    private Instant finishedAt;
    private Long durationMs;
    @Lob @Column(columnDefinition = "LONGTEXT")
    private String output;
    @Lob @Column(columnDefinition = "LONGTEXT")
    private String errorMessage;
}
