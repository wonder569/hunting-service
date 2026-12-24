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

/**
 * 管理员通过 Groovy 脚本定义的 Quartz 定时任务。
 */
@Entity
@Table(name = "t_scheduled_task")
@Getter
@Setter
public class ScheduledTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    @Column(nullable = false, length = 120)
    private String title;
    @Column(nullable = false, length = 120)
    private String cronExpression;
    @Column(nullable = false, length = 64)
    private String timeZone = "Asia/Shanghai";
    @Column(nullable = false)
    private boolean enabled;
    @Lob
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String scriptContent;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String paramsJson = "{}";

    public ScheduledTask() {
    }
}
