package com.rfkj.huntingserver.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

@Entity
@Table(name = "t_groovy_script")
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
    @Column(name = "script_group", nullable = false, length = 16)
    private String group = "其他";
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

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getMd5() {
        return md5;
    }

    public void setMd5(String md5) {
        this.md5 = md5;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getActivated() {
        return activated;
    }

    public void setActivated(String activated) {
        this.activated = activated;
    }

    public String getGroup() {
        return group;
    }

    public void setGroup(String group) {
        this.group = group;
    }

    public String getScriptContent() {
        return scriptContent;
    }

    public void setScriptContent(String scriptContent) {
        this.scriptContent = scriptContent;
    }
}
