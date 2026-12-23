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
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String scriptContent;

    public Integer getId() {
        return this.id;
    }

    public String getTitle() {
        return this.title;
    }

    public String getDescription() {
        return this.description;
    }

    public String getMd5() {
        return this.md5;
    }

    public String getVersion() {
        return this.version;
    }

    public String getActivated() {
        return this.activated;
    }

    public String getScriptContent() {
        return this.scriptContent;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public void setMd5(String md5) {
        this.md5 = md5;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public void setActivated(String activated) {
        this.activated = activated;
    }

    public void setScriptContent(String scriptContent) {
        this.scriptContent = scriptContent;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof GroovyScript)) return false;
        GroovyScript other = (GroovyScript) o;
        if (!other.canEqual((Object) this)) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$title = this.getTitle();
        Object other$title = other.getTitle();
        if (this$title == null ? other$title != null : !this$title.equals(other$title)) return false;
        Object this$description = this.getDescription();
        Object other$description = other.getDescription();
        if (this$description == null ? other$description != null : !this$description.equals(other$description)) return false;
        Object this$md5 = this.getMd5();
        Object other$md5 = other.getMd5();
        if (this$md5 == null ? other$md5 != null : !this$md5.equals(other$md5)) return false;
        Object this$version = this.getVersion();
        Object other$version = other.getVersion();
        if (this$version == null ? other$version != null : !this$version.equals(other$version)) return false;
        Object this$activated = this.getActivated();
        Object other$activated = other.getActivated();
        if (this$activated == null ? other$activated != null : !this$activated.equals(other$activated)) return false;
        Object this$scriptContent = this.getScriptContent();
        Object other$scriptContent = other.getScriptContent();
        if (this$scriptContent == null ? other$scriptContent != null : !this$scriptContent.equals(other$scriptContent)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof GroovyScript;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $title = this.getTitle();
        result = result * PRIME + ($title == null ? 43 : $title.hashCode());
        Object $description = this.getDescription();
        result = result * PRIME + ($description == null ? 43 : $description.hashCode());
        Object $md5 = this.getMd5();
        result = result * PRIME + ($md5 == null ? 43 : $md5.hashCode());
        Object $version = this.getVersion();
        result = result * PRIME + ($version == null ? 43 : $version.hashCode());
        Object $activated = this.getActivated();
        result = result * PRIME + ($activated == null ? 43 : $activated.hashCode());
        Object $scriptContent = this.getScriptContent();
        result = result * PRIME + ($scriptContent == null ? 43 : $scriptContent.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "GroovyScript(id=" + this.getId() + ", title=" + this.getTitle() + ", description=" + this.getDescription() + ", md5=" + this.getMd5() + ", version=" + this.getVersion() + ", activated=" + this.getActivated() + ", scriptContent=" + this.getScriptContent() + ")";
    }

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
