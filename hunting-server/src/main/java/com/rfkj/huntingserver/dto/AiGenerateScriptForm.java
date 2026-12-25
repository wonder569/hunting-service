package com.rfkj.huntingserver.dto;

/**
 * AI 生成/修改工具脚本的请求。
 *
 * <p>{@code scriptContent} 为 null 表示从零生成；非空表示基于现有脚本修改（增量改写）。</p>
 */
public record AiGenerateScriptForm(String title,
                                   String description,
                                   String requirement,
                                   String domSnapshot,
                                   String referenceScript,
                                   String scriptContent) {
}
