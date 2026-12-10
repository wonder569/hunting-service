package com.rfkj.huntingserver.dto;

import com.rfkj.huntingserver.entity.GroovyScript;

/**
 * Groovy 脚本列表 DTO（不返回脚本正文，避免列表接口传输大文本）。
 */
public record GroovyScriptDto(Integer id,
                              String title,
                              String description,
                              String md5,
                              String version,
                              String activated) {

    public static GroovyScriptDto of(GroovyScript script) {
        return new GroovyScriptDto(
                script.getId(),
                script.getTitle(),
                script.getDescription(),
                script.getMd5(),
                script.getVersion(),
                script.getActivated()
        );
    }
}
