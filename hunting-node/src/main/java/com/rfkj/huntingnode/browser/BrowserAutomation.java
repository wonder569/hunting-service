package com.rfkj.huntingnode.browser;

import java.util.function.Function;

/**
 * Groovy 脚本可用的浏览器能力门面。
 *
 * <p>脚本只描述页面操作和循环/分支；driver 创建、Profile 解析、会话复用和失败关闭都在
 * {@link BrowserSessionManager} 内部完成。</p>
 */
public interface BrowserAutomation {

    /** 使用当前任务上下文里的账号与 Profile 标识创建/复用一个浏览器会话。 */
    <T> T withSession(Function<BrowserSession, T> action);

    /** 显式指定账号与 Profile 标识（一般不建议脚本自己传，主要用于平台内部测试）。 */
    <T> T withSession(Integer accountId, String profileKey, Function<BrowserSession, T> action);
}
