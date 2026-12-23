package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfkj.huntingnode.cdpsdk.CdpConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 基于 CDP Network 域的在途业务请求监测。
 *
 * <p>用 requestWillBeSent / loadingFinished / loadingFailed 维护“进行中请求集合”，
 * 等待时要求集合为空并连续保持静默窗口，避免接口分批发出时“瞬间归零即放行”。</p>
 *
 * <p>按 URL 过滤：忽略关键字（埋点/心跳/轮询/推送等）与静态资源，只统计业务接口。
 * 事件回调在 WebSocket 读线程执行，状态使用并发容器。</p>
 */
public class NetworkMonitor implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(NetworkMonitor.class);

    private static final Set<String> IGNORED_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".bmp",
            ".css", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".mp4", ".webm", ".mp3", ".wav");

    private static final long POLL_INTERVAL_MS = 50;

    private final String pageSessionId;
    private final List<String> ignoredKeywords;
    private final long defaultQuietWindowMs;
    private final long staleRequestTtlMs;
    private final Runnable unsubscribe;

    /** requestId -> 在途请求信息 */
    private final ConcurrentHashMap<String, PendingRequest> pending = new ConcurrentHashMap<>();
    private final AtomicLong lastChangeAt = new AtomicLong(System.currentTimeMillis());

    private volatile boolean closed;

    public NetworkMonitor(CdpConnection connection, String pageSessionId, List<String> ignoredKeywords,
                          long defaultQuietWindowMs, long staleRequestTtlMs) {
        this.pageSessionId = pageSessionId;
        this.ignoredKeywords = new ArrayList<>();
        if (ignoredKeywords != null) {
            for (String k : ignoredKeywords) {
                if (k != null && !k.isBlank()) {
                    this.ignoredKeywords.add(k.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        this.defaultQuietWindowMs = Math.max(0, defaultQuietWindowMs);
        this.staleRequestTtlMs = staleRequestTtlMs > 0 ? staleRequestTtlMs : 120_000;

        Consumer<JsonNode> listener = this::onCdpEvent;
        this.unsubscribe = connection.addListener(listener);
    }

    public long getDefaultQuietWindowMs() {
        return defaultQuietWindowMs;
    }

    public boolean isClosed() {
        return closed;
    }

    private void onCdpEvent(JsonNode node) {
        if (closed) return;
        if (!pageSessionId.equals(node.path("sessionId").asText())) return;
        String method = node.path("method").asText();
        JsonNode params = node.path("params");
        switch (method) {
            case "Network.requestWillBeSent" -> onRequestWillBeSent(params);
            case "Network.loadingFinished", "Network.loadingFailed" -> onRequestDone(params);
            default -> {
            }
        }
    }

    private void onRequestWillBeSent(JsonNode params) {
        String id = params.path("requestId").asText(null);
        String url = params.path("request").path("url").asText(null);
        if (id == null || id.isBlank() || !isBusinessRequest(url)) return;
        pending.putIfAbsent(id, new PendingRequest(url, System.currentTimeMillis()));
        lastChangeAt.set(System.currentTimeMillis());
    }

    private void onRequestDone(JsonNode params) {
        String id = params.path("requestId").asText(null);
        if (id != null && pending.remove(id) != null) {
            lastChangeAt.set(System.currentTimeMillis());
        }
    }

    /** 只统计业务接口请求：过滤忽略关键字和静态资源。 */
    boolean isBusinessRequest(String url) {
        if (url == null || url.isBlank()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data:") || lower.startsWith("blob:")
                || lower.startsWith("chrome-extension:") || lower.startsWith("about:")) {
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
        pending.entrySet().removeIf(e -> now - e.getValue().seenAt() > staleRequestTtlMs);
    }

    /** 当前在途业务请求数（自动清理超时未收到完成事件的残留项）。 */
    public int pendingCount() {
        purgeStale(System.currentTimeMillis());
        return pending.size();
    }

    /** 当前在途业务请求 URL 快照，便于排查“为何一直不空闲”。 */
    public List<String> pendingUrls() {
        purgeStale(System.currentTimeMillis());
        List<String> urls = new ArrayList<>(pending.size());
        for (PendingRequest request : pending.values()) {
            urls.add(request.url());
        }
        return urls;
    }

    private record PendingRequest(String url, long seenAt) {
    }

    /**
     * 等待在途集合清空并连续保持 quietMillis 静默；超时返回 false。
     * quietMillis < 0 时使用实例默认静默窗口。
     */
    public boolean awaitIdle(long timeoutMillis, long quietMillis) {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeoutMillis 不能小于 0");
        }
        long quiet = quietMillis >= 0 ? quietMillis : defaultQuietWindowMs;
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (true) {
            long now = System.currentTimeMillis();
            purgeStale(now);
            if (pending.isEmpty() && now - lastChangeAt.get() >= quiet) {
                return true;
            }
            if (now >= deadline) {
                log.warn("等待网络空闲超时: timeout={}ms, quiet={}ms, 在途请求数={}",
                        timeoutMillis, quiet, pending.size());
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
        if (closed) return;
        closed = true;
        pending.clear();
        try {
            unsubscribe.run();
        } catch (Exception e) {
            log.debug("unsubscribe network monitor failed: {}", e.getMessage());
        }
    }
}
