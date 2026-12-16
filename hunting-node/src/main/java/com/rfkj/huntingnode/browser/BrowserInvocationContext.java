package com.rfkj.huntingnode.browser;

/**
 * 当前 Groovy 工具调用的浏览器上下文。
 *
 */
public final class BrowserInvocationContext {

    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private BrowserInvocationContext() {
    }

    public static void set(Integer accountId, String profileKey) {
        CURRENT.set(new Context(accountId, profileKey));
    }

    public static Context current() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }

    public record Context(Integer accountId, String profileKey) {
    }
}
