package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.GroovyScript;

/** 工具脚本详情。 */
public record GroovyScriptForm(Integer id,
                               String title,
                               String description,
                               String version,
                               String activated,
                               String scriptContent,
                               String group) {

    public record Input(String version, String activated, String scriptContent, String group) {}

    public static GroovyScriptForm of(GroovyScript script) {
        return new GroovyScriptForm(script.getId(), script.getTitle(), script.getDescription(),
                script.getVersion(), script.getActivated(), script.getScriptContent(), script.getGroup());
    }
}
