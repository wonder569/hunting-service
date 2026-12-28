package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.GroovyScript;

/** 列表项不返回脚本正文，避免管理列表传输大字段。 */
public record GroovyScriptListItem(Integer id,
                                   String title,
                                   String description,
                                   String md5,
                                   String version,
                                   String activated,
                                   String group) {

    public static GroovyScriptListItem of(GroovyScript script) {
        return new GroovyScriptListItem(script.getId(), script.getTitle(), script.getDescription(),
                script.getMd5(), script.getVersion(), script.getActivated(), script.getGroup());
    }
}
