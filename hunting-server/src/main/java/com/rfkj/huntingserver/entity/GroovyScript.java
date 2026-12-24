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

@Entity
@Table(name = "t_groovy_script")
@Getter
@Setter
public class GroovyScript {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;
    // 标题
    private String title;
    // 描述
    @Column(length = 1000)
    private String description;
    // MD5 值
    private String md5;
    // 版本号
    private String version;
    // 是否激活
    private String activated;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String scriptContent;

    public GroovyScript(Integer id, String title, String description, String md5, String version, String activated, String scriptContent) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.md5 = md5;
        this.version = version;
        this.activated = activated;
        this.scriptContent = scriptContent;
    }

    public GroovyScript() {
    }
}
