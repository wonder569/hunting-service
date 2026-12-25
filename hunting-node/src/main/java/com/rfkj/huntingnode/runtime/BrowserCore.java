package com.rfkj.huntingnode.runtime;

import com.rfkj.huntingcommon.ResourceKeys;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import com.rfkj.huntingnode.cdpsdk.SystemBrowserResolver;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

@Component
public class BrowserCore {

    private static final Logger log = LoggerFactory.getLogger(BrowserCore.class);

    /**
     * 空闲回收总开关。开发调试时置 false：会话上下文不再被重置（标签页、滚动位置、登录态都留着），
     * 浏览器进程也不再被回收，可以一直用 DevTools 接着看现场。
     * <p>关掉后内存只增不减，仅限本地调试，不要带到线上。</p>
     */
    @Value("${app.browser.idle-evict-enabled:true}")
    private boolean idleEvictEnabled = true;

    /** 逻辑会话空闲超时；<=0 表示永不回收。超时只重置上下文，浏览器进程保留。 */
    @Value("${app.browser.session-idle-timeout-ms:600000}")
    private long sessionIdleTimeoutMs = 600000;

    /** 浏览器实例空闲超时；<=0 表示永不回收。 */
    @Value("${app.browser.browser-idle-timeout-ms:1800000}")
    private long browserIdleTimeoutMs = 1800000;

    @Value("${app.browser.page-load-timeout-ms:30000}")
    private long pageLoadTimeoutMs = 30000;

    /** 点击后探测是否发生导航的窗口；SPA 站点可调大（如 300~500）以免漏判跳转。 */
    @Value("${app.browser.click-nav-probe-ms:150}")
    private long clickNavProbeMs = 150;

    @Value("${app.browser.network.enabled:true}")
    private boolean networkMonitorEnabled = true;

    @Value("${app.browser.network.quiet-window-ms:1000}")
    private long networkQuietWindowMs = 1000;

    @Value("${app.browser.network.stale-request-ttl-ms:120000}")
    private long networkStaleRequestTtlMs = 120000;

    /** 在途超过该时长的 XHR/Fetch 视为长请求（长轮询等），不阻塞网络空闲判定；<=0 关闭该判定。 */
    @Value("${app.browser.network.long-request-ms:10000}")
    private long networkLongRequestMs = 10000;

    @Value("${app.browser.network.ignored-keywords:/push/,/heartbeat,/analytics,/track,/monitor,/beacon}")
    private String networkIgnoredKeywords = "/push/,/heartbeat,/analytics,/track,/monitor,/beacon";

    /** 拟人化行为配置（Spring 注入；单测直接 new 时退回默认值） */
    @Autowired(required = false)
    private HumanBehavior humanBehavior;

    HumanBehavior humanBehavior() {
        return humanBehavior != null ? humanBehavior : HumanBehavior.defaults();
    }

    /** 页面锚点策略（Spring 注入；单测直接 new 时退回默认值） */
    @Autowired(required = false)
    private AnchorPolicy anchorPolicy;

    public AnchorPolicy anchorPolicy() {
        return anchorPolicy != null ? anchorPolicy : AnchorPolicy.defaults();
    }

    /** 产物本地缓存与下载目录（Spring 注入；单测直接 new 时退回默认值） */
    @Autowired(required = false)
    private ArtifactStore artifactStore;

    public ArtifactStore artifactStore() {
        return artifactStore != null ? artifactStore : ArtifactStore.defaults();
    }

    private volatile String resolvedChromeBinary;

    private final ConcurrentHashMap<String, BrowserSession> sessions = new ConcurrentHashMap<>();
    // 浏览器实例池：按 account+channel 复用，不随逻辑会话关闭而销毁
    private final ConcurrentHashMap<String, BrowserInstance> browsers = new ConcurrentHashMap<>();
    // 锁的生命周期独立于会话：不在 closeSession 时删除，避免并发下重建锁导致互斥失效
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();


    /** 枚举系统安装的 Chrome / Edge，使用第一个找到的可执行文件。 */
    private synchronized String resolveChromeBinary() {
        if (resolvedChromeBinary == null) {
            Path browser = SystemBrowserResolver.find();
            if (browser == null) {
                throw new IllegalStateException("未找到系统安装的 Chrome 或 Microsoft Edge，请先安装后再启动节点");
            }
            resolvedChromeBinary = browser.toString();
            log.info("使用系统浏览器: {}", resolvedChromeBinary);
        }
        return resolvedChromeBinary;
    }


    /**
     * 幂等创建会话：同一 handleKey 已存在时直接返回，不覆盖旧会话。
     * 已有浏览器实例时直接复用，不会重复启停浏览器。
     */
    public String createSession(String account, String channel) {
        // 资源键规则由 hunting-common 统一提供，服务端 MCP 客户端缓存键使用同一规则
        String handleKey = ResourceKeys.profileKey(account, channel);
        ReentrantLock lock = lockOf(handleKey);
        lock.lock();
        try {
            if (sessions.containsKey(handleKey)) return handleKey;
            BrowserInstance browser = browsers.get(handleKey);
            if (browser == null || browser.isClosed()) {
                // 连接断开/进程退出的死实例必须先 quit，回收 WebSocket、HttpClient 与残留子进程
                if (browser != null) {
                    try {
                        browser.quit();
                    } catch (Exception e) {
                        log.debug("回收失效浏览器实例失败: key={}, msg={}", handleKey, e.getMessage());
                    }
                }
                browser = launchBrowser(handleKey, channel);
                browsers.put(handleKey, browser);
            }
            browser.markInUse();
            sessions.put(handleKey, new BrowserSession(handleKey, browser));
            return handleKey;
        } finally {
            lock.unlock();
        }
    }

    /** channel 即渠道首页地址，无协议时补 https:// */
    static String toHomeUrl(String channel) {
        String c = channel == null ? "" : channel.trim();
        if (c.isEmpty()) return "about:blank";
        return c.contains("://") ? c : "https://" + c;
    }

    /**
     * 启动原生 Chrome 并通过 CDP 驱动：Profile 持久化在 ${user.home}/.hunting/profiles/<resourceKey>/。
     */
    BrowserInstance launchBrowser(String handleKey, String channel) {
        Path profileRoot = Paths.get(System.getProperty("user.home"), ".hunting", "profiles");
        // 目录定位与穿越校验同样走 hunting-common，避免节点/服务端各写一套路径规则
        Path profileDir = ResourceKeys.resolveProfileDirectory(profileRoot, handleKey);
        ChromeBrowser page = ChromeBrowser.launch(resolveChromeBinary(), profileDir, pageLoadTimeoutMs);
        try {
            page.setClickNavProbeMs(clickNavProbeMs);
            NetworkMonitor monitor = createNetworkMonitor(page);
            return new BrowserInstance(handleKey, page, toHomeUrl(channel), monitor, anchorPolicy());
        } catch (RuntimeException e) {
            try {
                page.close();
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    private NetworkMonitor createNetworkMonitor(ChromeBrowser page) {
        if (!networkMonitorEnabled) return null;
        NetworkMonitor monitor = null;
        try {
            List<String> keywords = new ArrayList<>();
            if (networkIgnoredKeywords != null) {
                for (String keyword : networkIgnoredKeywords.split(",")) {
                    if (!keyword.isBlank()) keywords.add(keyword.trim());
                }
            }
            // 绑定 page 而非固定 sessionId：脚本切标签页后监测自动跟随新会话
            monitor = new NetworkMonitor(page, keywords, networkQuietWindowMs,
                    networkStaleRequestTtlMs, networkLongRequestMs);
            // 先注册监听再启用 Network 域，避免 enable 与订阅之间到达的首个请求被漏掉
            page.enableNetwork();
            log.info("CDP network monitor enabled, quietWindow={}ms, longRequest={}ms, ignoredKeywords={}",
                    networkQuietWindowMs, networkLongRequestMs, keywords);
            return monitor;
        } catch (Exception e) {
            if (monitor != null) {
                monitor.close();
            }
            log.warn("CDP network monitor unavailable: {}", e.getMessage());
            return null;
        }
    }


    private static final ThreadLocal<Integer> OPERATION_DEPTH = new ThreadLocal<>();

    static boolean inOperationScope() {
        return OPERATION_DEPTH.get() != null;
    }

    public <T> T withSession(String sessionId, Function<BrowserSession, T> action) {
        ReentrantLock lock = lockOf(sessionId);
        try {
            // 排队等待：会话操作串行执行，不设超时直接失败
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for session lock");
        }
        try {
            // 拿到锁后重新校验，防止会话在等锁期间被 closeSession 移除
            BrowserSession session = sessions.get(sessionId);
            if (session == null || session.isClosed()) {
                throw new IllegalStateException("session closed: " + sessionId);
            }
            session.touch();
            Integer previousDepth = OPERATION_DEPTH.get();
            OPERATION_DEPTH.set(previousDepth == null ? 1 : previousDepth + 1);
            try {
                return action.apply(session);
            } finally {
                if (previousDepth == null) OPERATION_DEPTH.remove();
                else OPERATION_DEPTH.set(previousDepth);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * 释放逻辑会话：重置浏览器上下文并保留浏览器实例，供下次任务复用。
     */
    public void closeSession(String sessionId) {
        BrowserSession session = sessions.remove(sessionId);
        if (session == null) return;
        // 锁不删除，保证与正在进行的 withSession/createSession 互斥
        ReentrantLock lock = lockOf(sessionId);
        lock.lock();
        try {
            session.close();
            session.getBrowser().markReleased();
        } finally {
            lock.unlock();
        }
    }

    /**
     * 空闲回收：只关闭长时间未访问的逻辑会话，不销毁浏览器。
     * idleTimeout <= 0 视为永不回收（否则 now - lastAccess > 0 恒成立，会把所有会话立刻清掉）。
     */
    public int evictIdle(Duration idleTimeout) {
        long timeoutMs = idleTimeout.toMillis();
        if (timeoutMs <= 0) return 0;
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<>();
        sessions.forEach((key, session) -> {
            if (now - session.getLastAccessAt() > timeoutMs) {
                expired.add(key);
            }
        });
        for (String key : expired) {
            closeSession(key);
        }
        return expired.size();
    }

    /**
     * 浏览器池回收：仅销毁已释放且空闲超过 idleTimeout 的浏览器实例。
     * idleTimeout <= 0 视为永不回收。
     */
    public int evictIdleBrowsers(Duration idleTimeout) {
        long timeoutMs = idleTimeout.toMillis();
        if (timeoutMs <= 0) return 0;
        long now = System.currentTimeMillis();
        int closed = 0;
        for (String key : new ArrayList<>(browsers.keySet())) {
            ReentrantLock lock = lockOf(key);
            lock.lock();
            try {
                BrowserInstance browser = browsers.get(key);
                if (browser == null) continue;
                if (!browser.isInUse()
                        && sessions.get(key) == null
                        && now - browser.getLastReleasedAt() > timeoutMs) {
                    browsers.remove(key);
                    browser.quit();
                    closed++;
                }
            } finally {
                lock.unlock();
            }
        }
        return closed;
    }

    @PostConstruct
    void logEvictPolicy() {
        if (!idleEvictEnabled) {
            log.warn("浏览器空闲回收已关闭（app.browser.idle-evict-enabled=false），"
                    + "会话与浏览器进程都不会被回收，仅适用于本地调试");
        }
    }

    @Scheduled(fixedDelayString = "${app.browser.idle-evict-interval-ms:60000}",
            initialDelayString = "${app.browser.idle-evict-initial-delay-ms:60000}")
    public void scheduledEvictIdle() {
        if (!idleEvictEnabled) return;
        try {
            int closedSessions = evictIdle(Duration.ofMillis(sessionIdleTimeoutMs));
            int closedBrowsers = evictIdleBrowsers(Duration.ofMillis(browserIdleTimeoutMs));
            if (closedSessions > 0 || closedBrowsers > 0) {
                log.info("evicted {} idle session(s), {} idle browser(s)", closedSessions, closedBrowsers);
            }
        } catch (Exception e) {
            log.warn("evict idle browser sessions failed", e);
        }
    }

    @PreDestroy
    public void shutdown() {
        for (String key : new ArrayList<>(browsers.keySet())) {
            ReentrantLock lock = lockOf(key);
            lock.lock();
            try {
                BrowserInstance browser = browsers.remove(key);
                if (browser != null) browser.quit();
            } finally {
                lock.unlock();
            }
        }
        sessions.clear();
    }

    private ReentrantLock lockOf(String sessionId) {
        return locks.computeIfAbsent(sessionId, k -> new ReentrantLock());
    }
}
