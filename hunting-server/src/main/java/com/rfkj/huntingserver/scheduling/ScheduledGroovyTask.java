package com.rfkj.huntingserver.scheduling;

import jakarta.persistence.*;
import lombok.Data;

@Entity
@Table(name = "t_scheduled_groovy_task")
@Data
public class ScheduledGroovyTask {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    @Column(nullable = false, length = 120)
    private String title;
    @Column(nullable = false)
    private String cronExpression;
    @Column(nullable = false)
    private String timeZone = "Asia/Shanghai";
    private boolean enabled;
    @Lob @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String scriptContent;
    @Lob @Column(columnDefinition = "LONGTEXT")
    private String paramsJson = "{}";
    @Version
    private Long version;
}
