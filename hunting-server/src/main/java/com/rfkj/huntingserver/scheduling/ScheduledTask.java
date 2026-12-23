package com.rfkj.huntingserver.scheduling;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/**
 * 管理员通过 Groovy 脚本定义的 Quartz 定时任务。
 */
@Entity
@Table(name = "t_scheduled_task")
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

    public Integer getId() {
        return this.id;
    }

    public String getTitle() {
        return this.title;
    }

    public String getCronExpression() {
        return this.cronExpression;
    }

    public String getTimeZone() {
        return this.timeZone;
    }

    public boolean isEnabled() {
        return this.enabled;
    }

    public String getScriptContent() {
        return this.scriptContent;
    }

    public String getParamsJson() {
        return this.paramsJson;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setCronExpression(String cronExpression) {
        this.cronExpression = cronExpression;
    }

    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setScriptContent(String scriptContent) {
        this.scriptContent = scriptContent;
    }

    public void setParamsJson(String paramsJson) {
        this.paramsJson = paramsJson;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof ScheduledTask)) return false;
        ScheduledTask other = (ScheduledTask) o;
        if (!other.canEqual((Object) this)) return false;
        if (this.isEnabled() != other.isEnabled()) return false;
        Object this$id = this.getId();
        Object other$id = other.getId();
        if (this$id == null ? other$id != null : !this$id.equals(other$id)) return false;
        Object this$title = this.getTitle();
        Object other$title = other.getTitle();
        if (this$title == null ? other$title != null : !this$title.equals(other$title)) return false;
        Object this$cronExpression = this.getCronExpression();
        Object other$cronExpression = other.getCronExpression();
        if (this$cronExpression == null ? other$cronExpression != null : !this$cronExpression.equals(other$cronExpression)) return false;
        Object this$timeZone = this.getTimeZone();
        Object other$timeZone = other.getTimeZone();
        if (this$timeZone == null ? other$timeZone != null : !this$timeZone.equals(other$timeZone)) return false;
        Object this$scriptContent = this.getScriptContent();
        Object other$scriptContent = other.getScriptContent();
        if (this$scriptContent == null ? other$scriptContent != null : !this$scriptContent.equals(other$scriptContent)) return false;
        Object this$paramsJson = this.getParamsJson();
        Object other$paramsJson = other.getParamsJson();
        if (this$paramsJson == null ? other$paramsJson != null : !this$paramsJson.equals(other$paramsJson)) return false;
        return true;
    }

    protected boolean canEqual(Object other) {
        return other instanceof ScheduledTask;
    }

    @Override
    public int hashCode() {
        int PRIME = 59;
        int result = 1;
        result = result * PRIME + (this.isEnabled() ? 79 : 97);
        Object $id = this.getId();
        result = result * PRIME + ($id == null ? 43 : $id.hashCode());
        Object $title = this.getTitle();
        result = result * PRIME + ($title == null ? 43 : $title.hashCode());
        Object $cronExpression = this.getCronExpression();
        result = result * PRIME + ($cronExpression == null ? 43 : $cronExpression.hashCode());
        Object $timeZone = this.getTimeZone();
        result = result * PRIME + ($timeZone == null ? 43 : $timeZone.hashCode());
        Object $scriptContent = this.getScriptContent();
        result = result * PRIME + ($scriptContent == null ? 43 : $scriptContent.hashCode());
        Object $paramsJson = this.getParamsJson();
        result = result * PRIME + ($paramsJson == null ? 43 : $paramsJson.hashCode());
        return result;
    }

    @Override
    public String toString() {
        return "ScheduledTask(id=" + this.getId() + ", title=" + this.getTitle() + ", cronExpression=" + this.getCronExpression() + ", timeZone=" + this.getTimeZone() + ", enabled=" + this.isEnabled() + ", scriptContent=" + this.getScriptContent() + ", paramsJson=" + this.getParamsJson() + ")";
    }
}
