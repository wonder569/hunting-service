package com.rfkj.huntingnode.runtime.operate;

import com.rfkj.huntingnode.runtime.browser.BrowserCore;
import groovy.lang.Closure;

/**
 * Groovy 脚本内的浏览器操作入口：通过 browserManage.with(account, channel) { op -> ... }
 * 在会话锁内同步执行一段操作，传入的 {@link BrowserOperate} 只暴露白名单页面操作。
 * 也提供 start / withSession / end 三段式，便于跨多次调用复用同一逻辑会话。
 */
public class BrowserManage {

    private final BrowserCore browserCore;

    public BrowserManage(BrowserCore browserCore) {
        this.browserCore = browserCore;
    }

    /**
     * 创建（或幂等复用）逻辑会话，返回 sessionId（handleKey）。
     */
    public String start(String accountNumber, String channelUrl) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("accountNumber 不能为空");
        }
        if (channelUrl == null || channelUrl.isBlank()) {
            throw new IllegalArgumentException("channelUrl 不能为空");
        }
        return browserCore.createSession(accountNumber.trim(), channelUrl.trim());
    }

    /**
     * 在已有会话上执行操作：排队加锁、校验会话未关闭，闭包内只拿到受限的 BrowserOperate。
     */
    @SuppressWarnings("unchecked")
    public <T> T withSession(String handleKey, Closure<T> action) {
        if (handleKey == null || handleKey.isBlank()) {
            throw new IllegalArgumentException("handleKey 不能为空");
        }
        if (action == null) {
            throw new IllegalArgumentException("action 不能为空");
        }
        return browserCore.withSession(handleKey, session -> {
            BrowserOperate operate = new BrowserOperate(session, browserCore.humanBehavior(),
                    browserCore.anchorPolicy(), browserCore.artifactStore());
            try {
                return action.call(operate);
            } finally {
                operate.invalidate();
            }
        });
    }

    /**
     * 一次性作用域：创建会话 → 在锁内执行闭包 → finally 释放逻辑会话
     * （默认只轻量清理，浏览器与当前页面状态保留复用）。
     */
    public <T> T with(String accountNumber, String channelUrl, Closure<T> action) {
        String handleKey = start(accountNumber, channelUrl);
        try {
            return withSession(handleKey, action);
        } finally {
            end(handleKey);
        }
    }

    /**
     * 打开页面，返回重定向后的当前地址。
     */
    public String open(String handleKey, String url) {
        if (handleKey == null || handleKey.isBlank()) {
            throw new IllegalArgumentException("handleKey 不能为空");
        }
        return browserCore.withSession(handleKey, session -> {
            BrowserOperate operate = new BrowserOperate(session, browserCore.humanBehavior(),
                    browserCore.anchorPolicy(), browserCore.artifactStore());
            try {
                return operate.open(url);
            } finally {
                operate.invalidate();
            }
        });
    }

    /**
     * 释放逻辑会话（幂等）。
     */
    public void end(String handleKey) {
        if (handleKey == null || handleKey.isBlank()) {
            throw new IllegalArgumentException("handleKey 不能为空");
        }
        browserCore.closeSession(handleKey);
    }
}
