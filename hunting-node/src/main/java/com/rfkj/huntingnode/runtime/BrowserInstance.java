package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;

/**
 * 浏览器实例：按 account+channel 复用，生命周期独立于逻辑会话。
 * 会话结束只重置上下文，不 quit 进程；仅在长时间闲置、池淘汰或应用关闭时销毁。
 */
public class BrowserInstance {

    private final String key;
    private final ChromeBrowser page;
    /** 逻辑会话释放后回到的渠道首页 */
    private final String homeUrl;
    /** 基于 CDP Network 域的在途请求监测，未启用或连接失败时为 null */
    private final NetworkMonitor networkMonitor;

    private volatile boolean inUse;
    private volatile boolean closed;
    private volatile long lastReleasedAt = System.currentTimeMillis();

    public BrowserInstance(String key, ChromeBrowser page, String homeUrl) {
        this(key, page, homeUrl, null);
    }

    public BrowserInstance(String key, ChromeBrowser page, String homeUrl, NetworkMonitor networkMonitor) {
        this.key = key;
        this.page = page;
        this.homeUrl = homeUrl;
        this.networkMonitor = networkMonitor;
    }

    public NetworkMonitor getNetworkMonitor() {
        return networkMonitor;
    }

    public String getHomeUrl() {
        return homeUrl;
    }

    public String getKey() {
        return key;
    }

    public ChromeBrowser getPage() {
        if (closed) throw new IllegalStateException("browser closed: " + key);
        return page;
    }

    public boolean isInUse() {
        return inUse;
    }

    public boolean isClosed() {
        return closed;
    }

    public long getLastReleasedAt() {
        return lastReleasedAt;
    }

    void markInUse() {
        this.inUse = true;
    }

    void markReleased() {
        this.inUse = false;
        this.lastReleasedAt = System.currentTimeMillis();
    }

    /**
     * 逻辑会话结束时的上下文重置：保留浏览器进程与 Profile（cookie/存储），仅关闭多余标签页并回到渠道首页。
     */
    public void resetContext() {
        if (closed) return;
        try {
            page.closeOtherTabs();
            page.activateMain();
        } catch (Exception ignored) {
        }
        // Profile 与浏览器按 account+channel 绑定，保留 cookie/存储；只回到渠道首页
        try {
            String target = homeUrl != null && !homeUrl.isBlank() ? homeUrl : "about:blank";
            page.navigate(target);
        } catch (Exception ignored) {
        }
    }

    public void quit() {
        if (closed) return;
        closed = true;
        if (networkMonitor != null) {
            try {
                networkMonitor.close();
            } catch (Exception ignored) {
            }
        }
        try {
            page.close();
        } catch (Exception ignored) {
        }
    }
}
