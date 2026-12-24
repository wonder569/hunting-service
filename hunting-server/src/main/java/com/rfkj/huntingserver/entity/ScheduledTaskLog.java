package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

@Entity
@Table(name = "t_scheduled_task_log")
@Getter
@Setter
public class ScheduledTaskLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Integer taskId;
    @Column(length = 120)
    private String taskTitle;
    /**
     * CRON / MANUAL
     */
    @Column(length = 20)
    private String triggerType;
    /**
     * RUNNING / SUCCESS / FAILED
     */
    @Column(length = 20)
    private String status;
    private Instant startedAt;
    private Instant finishedAt;
    private Long durationMs;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String output;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String errorMessage;

    public ScheduledTaskLog() {
    }
}
