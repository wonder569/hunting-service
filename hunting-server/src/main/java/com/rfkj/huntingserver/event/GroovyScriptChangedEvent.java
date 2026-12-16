package com.rfkj.huntingserver.event;

import com.rfkj.huntingserver.entity.GroovyScript;

/**
 * 工具脚本变更事件。业务事务提交后再由同步服务推送给节点。
 */
public record GroovyScriptChangedEvent(String action,
                                       Integer id,
                                       String title,
                                       String description,
                                       String md5,
                                       String version,
                                       String scriptContent,
                                       String activated) {

    public static final String UPSERT = "upsert";
    public static final String REMOVE = "remove";

    public static GroovyScriptChangedEvent of(String action, GroovyScript script) {
        return new GroovyScriptChangedEvent(action, script.getId(), script.getTitle(), script.getDescription(),
                script.getMd5(), script.getVersion(), script.getScriptContent(), script.getActivated());
    }
}
