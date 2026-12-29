package com.rfkj.huntingnode.runtime.browser;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;

/**
 * 逻辑会话：任务上下文。close() 只释放上下文并重置浏览器，不销毁浏览器实例。
 */
public class BrowserSession {

    public final String sessionKey;

    private final BrowserInstance browser;

    private volatile boolean closed;
    private volatile long lastAccessAt = System.currentTimeMillis();
    /** 最近一次鼠标坐标（视口坐标），用于拟人轨迹的起点衔接 */
    private volatile double pointerX = Double.NaN;
    private volatile double pointerY = Double.NaN;

    public BrowserSession(String sessionKey, BrowserInstance browser) {
        this.sessionKey = sessionKey;
        this.browser = browser;
    }

    public BrowserInstance getBrowser() {
        return browser;
    }

    public ChromeBrowser getPage() {
        return browser.getPage();
    }

    public NetworkMonitor getNetworkMonitor() {
        return browser.getNetworkMonitor();
    }

    /** 会话已释放，或底层浏览器已不可用（CDP 断开 / 进程退出）：withSession 据此快速失败。 */
    public boolean isClosed() {
        return closed || browser.isClosed();
    }

    public void touch() {
        this.lastAccessAt = System.currentTimeMillis();
    }

    public long getLastAccessAt() {
        return lastAccessAt;
    }

    public double getPointerX() {
        return pointerX;
    }

    public double getPointerY() {
        return pointerY;
    }

    public void setPointer(double x, double y) {
        this.pointerX = x;
        this.pointerY = y;
    }

    public void close() {
        if (closed) return;
        closed = true;
        browser.resetContext();
    }
}
