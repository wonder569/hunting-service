package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.GroovyScript;

/**
 * Groovy 脚本基础信息新增/编辑表单 DTO。
 * 脚本正文通过独立的 /content 接口编辑，不在此表单中处理。
 */
public record GroovyScriptForm(Integer id,
                               String title,
                               String description,
                               String version,
                               String activated) {

    public static GroovyScriptForm of(GroovyScript script) {
        return new GroovyScriptForm(script.getId(), script.getTitle(), script.getDescription(),
                script.getVersion(), script.getActivated());
    }
}
