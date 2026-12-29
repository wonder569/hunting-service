package com.rfkj.huntingnode.runtime.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfkj.huntingnode.cdpsdk.CdpConnection;
import com.rfkj.huntingnode.cdpsdk.ChromeBrowser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 基于 CDP Network 域的在途业务请求监测。
 *
 * <p>只统计 XHR / Fetch 两类请求：WebSocket、EventSource(SSE)、Document、Image、Ping(sendBeacon)
 * 等一律不计入，长连接与 gif 埋点不会再把空闲判定卡死；URL 侧仍按忽略关键字与静态资源后缀二次过滤。</p>
 *
 * <p>空闲判定：最后一个短请求结束后，连续 quietMillis 内不再发起新请求（在途集合为空即代表没有新请求在飞），
 * 避免接口分批发出时“瞬间归零即放行”。在途超过 longRequestMs 的请求视为长请求（如 XHR 长轮询），
 * 既不阻塞空闲判定，其结束也不重置静默计时。</p>
 *
 * <p>两种兜底机制分工：{@code longRequestMs} 负责“不阻塞空闲判定”，{@code staleRequestTtlMs} 只负责
 * 清掉永远收不到结束事件的残留条目（如连接半断、异常会话），不参与阻塞判定；仅当 longRequestMs &lt;= 0
 * 关闭长请求判定时，TTL 才间接决定请求何时不再阻塞。</p>
 *
 * <p>事件回调在 WebSocket 读线程执行，状态使用并发容器；会话切换清理与在途集合变更在
 * {@code sessionLock} 内串行，避免清理动作清掉新会话刚写入的请求。</p>
 */
public class NetworkMonitor implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(NetworkMonitor.class);

    /** 计入统计的 CDP Network.ResourceType（小写比较）：只要 XHR 与 Fetch。 */
    private static final Set<String> COUNTED_TYPES = Set.of("xhr", "fetch");

    private static final Set<String> IGNORED_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".bmp",
            ".css", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".mp4", ".webm", ".mp3", ".wav");

    private static final long POLL_INTERVAL_MS = 50;

    /** 当前页面会话 id 的来源：切标签页后 sessionId 会变，必须动态读取而不是捕获初始值。 */
    private final Supplier<String> pageSessionId;
    private final List<String> ignoredKeywords;
    private final long defaultQuietWindowMs;
    private final long staleRequestTtlMs;
    /** 在途超过该时长即视为长请求（XHR 长轮询等），不阻塞空闲判定；<=0 表示不启用该判定。 */
    private final long longRequestMs;
    /** 连接存活判断：连接断开后收不到结束事件，等待空闲应尽快失败而不是拖到超时。 */
    private final BooleanSupplier connectionClosed;
    private Runnable unsubscribe = () -> { };

    /** requestId -> 在途请求信息 */
    private final ConcurrentHashMap<String, PendingRequest> pending = new ConcurrentHashMap<>();
    /** 最后一个“非长请求”的结束时刻：静默窗口从这里起算，长请求结束不刷新它。 */
    private final AtomicLong lastFinishedAt = new AtomicLong();
    /** 已跟踪的会话 id：会话切换时清空旧标签页的在途请求，避免等一个永远收不到的结束事件。 */
    private volatile String trackedSessionId;

    /** 会话切换清理与在途集合写入的串行锁，消除调用线程与读线程同时 reset 的竞态。 */
    private final Object sessionLock = new Object();

    private volatile boolean closed;

    @Deprecated
    public NetworkMonitor(CdpConnection connection, String pageSessionId, List<String> ignoredKeywords,
                          long defaultQuietWindowMs, long staleRequestTtlMs, long longRequestMs) {
        this(connection, () -> pageSessionId, ignoredKeywords, defaultQuietWindowMs, staleRequestTtlMs, longRequestMs);
    }

    /** 直接绑定页面：连接与当前 sessionId 都从 page 读取，切标签页后自动跟随新会话。 */
    public NetworkMonitor(ChromeBrowser page, List<String> ignoredKeywords,
                          long defaultQuietWindowMs, long staleRequestTtlMs, long longRequestMs) {
        this(requirePage(page)::isClosed, page::getSessionId, ignoredKeywords,
                defaultQuietWindowMs, staleRequestTtlMs, longRequestMs);
        this.unsubscribe = page.getConnection().addListener(this::onCdpEvent);
    }

    public NetworkMonitor(CdpConnection connection, Supplier<String> pageSessionId, List<String> ignoredKeywords,
                          long defaultQuietWindowMs, long staleRequestTtlMs, long longRequestMs) {
        this(requireConnection(connection)::isClosed, pageSessionId, ignoredKeywords,
                defaultQuietWindowMs, staleRequestTtlMs, longRequestMs);
        this.unsubscribe = connection.addListener(this::onCdpEvent);
    }

    /** 测试用构造：注入连接存活判定，不绑定真实 CDP 连接，事件通过包级可见的 onCdpEvent 直接投喂。 */
    NetworkMonitor(BooleanSupplier connectionClosed, Supplier<String> pageSessionId, List<String> ignoredKeywords,
                   long defaultQuietWindowMs, long staleRequestTtlMs, long longRequestMs) {
        this.connectionClosed = connectionClosed != null ? connectionClosed : () -> false;
        this.pageSessionId = pageSessionId;
        List<String> cleaned = new ArrayList<>();
        if (ignoredKeywords != null) {
            for (String k : ignoredKeywords) {
                if (k != null && !k.isBlank()) {
                    cleaned.add(k.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        this.ignoredKeywords = List.copyOf(cleaned);
        this.defaultQuietWindowMs = Math.max(0, defaultQuietWindowMs);
        this.staleRequestTtlMs = staleRequestTtlMs > 0 ? staleRequestTtlMs : 120_000;
        this.longRequestMs = longRequestMs;
        this.lastFinishedAt.set(nowMs());
    }

    private static CdpConnection requireConnection(CdpConnection connection) {
        return Objects.requireNonNull(connection, "connection 不能为空");
    }

    private static ChromeBrowser requirePage(ChromeBrowser page) {
        return Objects.requireNonNull(page, "page 不能为空");
    }

    /** 单调时钟（毫秒）：避免 NTP 校时回拨导致在途时长/静默窗口计算异常，只用于内部差值比较。 */
    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    public long getDefaultQuietWindowMs() {
        return defaultQuietWindowMs;
    }

    public boolean isClosed() {
        return closed;
    }

    /** 包级可见：单测直接投喂 CDP 事件。 */
    void onCdpEvent(JsonNode node) {
        if (closed) return;
        String sid = pageSessionId.get();
        if (sid == null || sid.isBlank() || !sid.equals(node.path("sessionId").asText())) return;
        String method = node.path("method").asText();
        JsonNode params = node.path("params");
        synchronized (sessionLock) {
            if (closed) return;
            if (!sid.equals(trackedSessionId)) {
                // 切到新标签页：旧会话的在途请求不会再收到结束事件，直接丢弃并重置静默计时
                resetSessionLocked(sid, nowMs());
            }
            switch (method) {
                case "Network.requestWillBeSent" -> onRequestWillBeSent(params);
                case "Network.loadingFinished", "Network.loadingFailed" -> onRequestDone(params);
                default -> {
                }
            }
        }
    }

    private void onRequestWillBeSent(JsonNode params) {
        String id = params.path("requestId").asText(null);
        if (id == null || id.isBlank()) return;
        // 只认 XHR / Fetch：WebSocket、EventSource(SSE)、Image(gif 埋点)、Ping(sendBeacon)、
        // Document、Preflight 等全部排除。type 缺失时同样不计入，宁可漏统计也不要把长连接算进来。
        String type = params.path("type").asText("");
        if (!COUNTED_TYPES.contains(type.toLowerCase(Locale.ROOT))) return;
        String url = params.path("request").path("url").asText(null);
        if (!isBusinessRequest(url)) {
            if (url != null && !url.isBlank()) {
                log.debug("忽略网络请求（非业务接口）: {}", url);
            }
            return;
        }
        long now = nowMs();
        // 重定向会用同一 requestId 再次触发 requestWillBeSent：刷新 seenAt 与 URL，
        // 否则多跳重定向的 seenAt 停留在首跳，会被提前误判成长请求。
        boolean redirect = params.has("redirectResponse") && !params.get("redirectResponse").isNull();
        pending.compute(id, (key, existing) -> {
            if (existing == null || redirect) {
                return new PendingRequest(url, now);
            }
            return existing;
        });
    }

    private void onRequestDone(JsonNode params) {
        String id = params.path("requestId").asText(null);
        if (id == null || id.isBlank()) return;
        PendingRequest request = pending.remove(id);
        if (request == null) return;
        long now = nowMs();
        // 长请求（如 XHR 长轮询）的结束不算“业务数据落定”，不重置静默计时，
        // 否则每轮轮询结束都会把窗口重新推满，永远等不到空闲。
        if (isLongRequest(request, now)) return;
        lastFinishedAt.set(now);
    }

    /** 在途时长超过阈值即视为长请求；阈值 <=0 时该判定关闭。 */
    private boolean isLongRequest(PendingRequest request, long now) {
        return longRequestMs > 0 && now - request.seenAt() > longRequestMs;
    }

    /** URL 侧二次过滤：只认 HTTP(S) 协议，忽略关键字与静态资源后缀都不算业务接口。 */
    boolean isBusinessRequest(String url) {
        if (url == null || url.isBlank()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        for (String keyword : ignoredKeywords) {
            if (lower.contains(keyword)) return false;
        }
        String path = lower;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        for (String ext : IGNORED_EXTENSIONS) {
            if (path.endsWith(ext)) return false;
        }
        return true;
    }

    private void purgeStale(long now) {
        followCurrentSession(now);
        pending.entrySet().removeIf(e -> now - e.getValue().seenAt() > staleRequestTtlMs);
    }

    /**
     * 跟随页面当前会话：切标签页后即使新会话没有任何网络事件，也要立刻清掉旧标签页的在途请求，
     * 否则 waitNetworkIdle 会一直等一个永远收不到的结束事件（直到残留 TTL 到期）。
     */
    private void followCurrentSession(long now) {
        String sid = pageSessionId.get();
        if (sid == null || sid.isBlank()) return;
        synchronized (sessionLock) {
            if (sid.equals(trackedSessionId)) return;
            resetSessionLocked(sid, now);
        }
    }

    /** 调用方必须持有 {@code sessionLock}。 */
    private void resetSessionLocked(String sid, long now) {
        pending.clear();
        trackedSessionId = sid;
        lastFinishedAt.set(now);
    }

    /**
     * 阻塞空闲判定的在途请求数：只算 XHR/Fetch 里的“短请求”，
     * 长请求（在途超过 longRequestMs）不计入。
     */
    public int pendingCount() {
        long now = nowMs();
        purgeStale(now);
        return blockingCount(now);
    }

    /** 当前全部在途 XHR/Fetch 的 URL 快照（含长请求），便于排查“为何一直不空闲”。 */
    public List<String> pendingUrls() {
        purgeStale(nowMs());
        List<String> urls = new ArrayList<>(pending.size());
        for (PendingRequest request : pending.values()) {
            urls.add(request.url());
        }
        return urls;
    }

    private int blockingCount(long now) {
        int count = 0;
        for (PendingRequest request : pending.values()) {
            if (!isLongRequest(request, now)) count++;
        }
        return count;
    }

    private List<String> blockingUrls(long now) {
        List<String> urls = new ArrayList<>();
        for (PendingRequest request : pending.values()) {
            if (!isLongRequest(request, now)) urls.add(request.url());
        }
        return urls;
    }

    private List<String> longRequestUrls(long now) {
        List<String> urls = new ArrayList<>();
        for (PendingRequest request : pending.values()) {
            if (isLongRequest(request, now)) urls.add(request.url());
        }
        return urls;
    }

    private record PendingRequest(String url, long seenAt) {
    }

    /**
     * 等待网络空闲：最后一个短请求结束后，连续 quietMillis 内不再发起新请求；超时、监测已关闭
     * 或连接已断开时返回 false。quietMillis &lt; 0 时使用实例默认静默窗口。
     * 长请求不阻塞判定，其结束也不重置计时。
     */
    public boolean awaitIdle(long timeoutMillis, long quietMillis) {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeoutMillis 不能小于 0");
        }
        long quiet = quietMillis >= 0 ? quietMillis : defaultQuietWindowMs;
        long deadline = nowMs() + timeoutMillis;
        while (true) {
            if (closed) {
                log.warn("等待网络空闲中止: 网络监测已关闭");
                return false;
            }
            if (connectionClosed.getAsBoolean()) {
                log.warn("等待网络空闲中止: 浏览器/CDP 连接已关闭");
                return false;
            }
            long now = nowMs();
            purgeStale(now);
            int blocking = blockingCount(now);
            // 阻塞请求为 0 即“没有新请求在飞”，再要求距最后一次结束已满 quiet 窗口
            if (blocking == 0 && now - lastFinishedAt.get() >= quiet) {
                return true;
            }
            if (now >= deadline) {
                int total = pending.size();
                log.warn("等待网络空闲超时: timeout={}ms, quiet={}ms, 阻塞请求={}, 长请求(已忽略)={}, 阻塞URL={}, 长请求URL={}",
                        timeoutMillis, quiet, blocking, Math.max(0, total - blocking),
                        blockingUrls(now), longRequestUrls(now));
                return false;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待网络空闲时被中断", e);
            }
        }
    }

    @Override
    public void close() {
        synchronized (sessionLock) {
            if (closed) return;
            closed = true;
            pending.clear();
        }
        try {
            unsubscribe.run();
        } catch (Exception e) {
            log.debug("unsubscribe network monitor failed: {}", e.getMessage());
        }
    }
}
