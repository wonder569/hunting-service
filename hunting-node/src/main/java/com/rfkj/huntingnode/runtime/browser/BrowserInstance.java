package com.rfkj.huntingnode.runtime.browser;

import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.runtime.policy.AnchorPolicy;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浏览器实例：按 account+channel 复用，生命周期独立于逻辑会话。
 * 会话结束默认只做轻量清理（关多余标签、激活当前标签），页面状态作为实例的长期资产保留；
 * 不 quit 进程，仅在长时间闲置、池淘汰或应用关闭时销毁。
 */
public class BrowserInstance {

    /** 驻留态记忆上限：超过即整体清空，避免长期运行时无界增长。 */
    private static final int SETTLED_URL_LIMIT = 64;

    private final String key;
    private final ChromeBrowser page;
    /** 逻辑会话释放后回到的渠道首页 */
    private final String homeUrl;
    /** 基于 CDP Network 域的在途请求监测，未启用或连接失败时为 null */
    private final NetworkMonitor networkMonitor;
    private final AnchorPolicy anchor;

    /**
     * 归一化目标地址 -> 上次打开该目标后落定的 host+path（忽略 query）。
     * 用于识别"首页被重定向到登录页 / SPA 中转页"这类驻留态：地址虽不等于目标，
     * 但确实是上次打开它的结果，不该为了回到目标再刷一次整页。
     * 忽略 query 是因为中转页常带 rt/时间戳等每次进入都变化的参数。
     * 跨会话保留，是浏览器实例的长期资产。
     */
    private final ConcurrentHashMap<String, String> settledUrls = new ConcurrentHashMap<>();

    private volatile boolean inUse;
    private volatile boolean closed;
    private volatile long lastReleasedAt = System.currentTimeMillis();

    public BrowserInstance(String key, ChromeBrowser page, String homeUrl) {
        this(key, page, homeUrl, null, AnchorPolicy.defaults());
    }

    public BrowserInstance(String key, ChromeBrowser page, String homeUrl, NetworkMonitor networkMonitor) {
        this(key, page, homeUrl, networkMonitor, AnchorPolicy.defaults());
    }

    public BrowserInstance(String key, ChromeBrowser page, String homeUrl,
                           NetworkMonitor networkMonitor, AnchorPolicy anchor) {
        this.key = key;
        this.page = page;
        this.homeUrl = homeUrl;
        this.networkMonitor = networkMonitor;
        this.anchor = anchor != null ? anchor : AnchorPolicy.defaults();
    }

    public NetworkMonitor getNetworkMonitor() {
        return networkMonitor;
    }

    public String getHomeUrl() {
        return homeUrl;
    }

    public AnchorPolicy getAnchor() {
        return anchor;
    }

    /** 上次打开该归一化目标后落定的 host+path；没有记录返回 null。 */
    public String settledUrl(String normalizedTarget) {
        return normalizedTarget == null ? null : settledUrls.get(normalizedTarget);
    }

    /** 记录一次真实导航并等地址稳定后的落定 host+path，供后续 open 判定"已经在该目标上"。 */
    public void rememberSettledUrl(String normalizedTarget, String settledPathKey) {
        if (normalizedTarget == null || normalizedTarget.isEmpty()
                || settledPathKey == null || settledPathKey.isEmpty()) {
            return;
        }
        if (settledUrls.size() >= SETTLED_URL_LIMIT) {
            settledUrls.clear();
        }
        settledUrls.put(normalizedTarget, settledPathKey);
    }

    public String getKey() {
        return key;
    }

    public ChromeBrowser getPage() {
        if (isClosed()) throw new IllegalStateException("browser closed: " + key);
        return page;
    }

    public boolean isInUse() {
        return inUse;
    }

    /**
     * 实例是否不可用：自身已 quit，或底层 CDP 连接断开（WebSocket onError/onClose）、
     * Chrome 进程已退出。后者由 SDK 透出，避免把死实例继续交给脚本使用。
     */
    public boolean isClosed() {
        return closed || page.isClosed();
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
     * 逻辑会话结束时的轻量清理：保留浏览器进程、Profile（cookie/存储）与当前页面状态，
     * 只关闭多余标签页并激活当前标签。
     *
     * <p>默认不再整页回渠道首页——"每次任务结束都 GET 一次首页"是明显的自动化模式，
     * 且下一个任务未必需要首页。起点由脚本 open 时的锚点校验按需保证。
     * 需要旧行为时把 app.browser.anchor.reset-on-close 设为 true。</p>
     *
     * <p>不清 cookie/localStorage（登录态是长期资产），也不强制滚回顶部
     * （真人不会每次离开都把页面滚到顶）；残留弹窗由锚点校验失败后的回锚兜住。</p>
     */
    public void resetContext() {
        if (isClosed()) return;
        try {
            page.closeOtherTabs();
            page.activateMain();
        } catch (Exception ignored) {
        }
        if (!anchor.isResetOnClose()) return;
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
