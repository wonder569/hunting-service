package com.rfkj.huntingserver.dto;

/**
 * AI 生成脚本的响应：既有落库后的脚本元数据，也保留 AI 原始产出（用于前端预览、用户二次编辑）。
 */
public record AiGenerateScriptResult(Integer id,
                                     String title,
                                     String description,
                                     String version,
                                     String activated,
                                     String scriptContent) {

    public static AiGenerateScriptResult of(GroovyScriptForm form) {
        return new AiGenerateScriptResult(form.id(), form.title(), form.description(),
                form.version(), form.activated(), form.scriptContent());
    }
}
