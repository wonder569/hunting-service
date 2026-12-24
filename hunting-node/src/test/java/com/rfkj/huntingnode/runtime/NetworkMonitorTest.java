package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * NetworkMonitor 单测：通过包级构造注入连接状态并直接投喂 CDP 事件，不依赖真实浏览器。
 */
class NetworkMonitorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SID = "session-1";

    private NetworkMonitor monitor;

    @AfterEach
    void tearDown() {
        if (monitor != null) {
            monitor.close();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static ObjectNode event(String sessionId, String method, ObjectNode params) {
        ObjectNode root = MAPPER.createObjectNode();
        if (sessionId != null) root.put("sessionId", sessionId);
        root.put("method", method);
        root.set("params", params == null ? MAPPER.createObjectNode() : params);
        return root;
    }

    private static ObjectNode requestParams(String requestId, String type, String url) {
        ObjectNode params = MAPPER.createObjectNode();
        if (requestId != null) params.put("requestId", requestId);
        if (type != null) params.put("type", type);
        params.putObject("request").put("url", url);
        return params;
    }

    private static ObjectNode redirectRequestParams(String requestId, String type, String url) {
        ObjectNode params = requestParams(requestId, type, url);
        params.putObject("redirectResponse").put("url", "https://example.com/previous");
        return params;
    }

    private static ObjectNode doneParams(String requestId) {
        return MAPPER.createObjectNode().put("requestId", requestId);
    }

    private NetworkMonitor newMonitor(String sid, List<String> keywords,
                                      long quietWindowMs, long staleTtlMs, long longRequestMs) {
        return new NetworkMonitor(() -> false, () -> sid, keywords, quietWindowMs, staleTtlMs, longRequestMs);
    }

    private void send(String sid, String method, ObjectNode params) {
        monitor.onCdpEvent(event(sid, method, params));
    }

    private void sendRequest(String sid, String requestId, String type, String url) {
        send(sid, "Network.requestWillBeSent", requestParams(requestId, type, url));
    }

    private void finishRequest(String sid, String requestId) {
        send(sid, "Network.loadingFinished", doneParams(requestId));
    }

    // ---------------------------------------------------------------- filter tests

    @Test
    void countsOnlyBusinessXhrAndFetch() {
        monitor = newMonitor(SID, List.of("/track", "/push"), 1000, 5000, 10_000);

        sendRequest(SID, "r1", "XHR", "https://example.com/api/order");
        sendRequest(SID, "r2", "Fetch", "https://example.com/api/user");
        assertEquals(2, monitor.pendingCount());

        // 非 XHR/Fetch 类型、静态资源、忽略关键字、非 HTTP(S) 协议、缺失 type 均不计入
        sendRequest(SID, "r3", "Document", "https://example.com/page");
        sendRequest(SID, "r4", "XHR", "https://example.com/static/logo.png");
        sendRequest(SID, "r5", "Fetch", "https://example.com/api/track-event");
        sendRequest(SID, "r6", "XHR", "https://example.com/api/push");
        sendRequest(SID, "r7", "XHR", "file:///C:/data.json");
        sendRequest(SID, "r8", null, "https://example.com/api/no-type");
        sendRequest(SID, "r9", "EventSource", "https://example.com/api/stream");
        assertEquals(2, monitor.pendingCount());
        assertEquals(2, monitor.pendingUrls().size());

        finishRequest(SID, "r1");
        assertEquals(1, monitor.pendingCount());
        send(SID, "Network.loadingFailed", doneParams("r2"));
        assertEquals(0, monitor.pendingCount());
    }

    @Test
    void typeMatchingIsCaseInsensitive() {
        monitor = newMonitor(SID, List.of(), 1000, 5000, 10_000);
        sendRequest(SID, "r1", "xhr", "https://example.com/api/a");
        sendRequest(SID, "r2", "FETCH", "https://example.com/api/b");
        assertEquals(2, monitor.pendingCount());
    }

    @Test
    void isBusinessRequestRequiresHttpSchemeAndFiltersKeywordsAndExtensions() {
        monitor = newMonitor(SID, List.of("/analytics", "/beacon"), 1000, 5000, 10_000);

        assertTrue(monitor.isBusinessRequest("https://example.com/api/orders"));
        assertTrue(monitor.isBusinessRequest("http://example.com/api/orders"));
        // 查询串里的后缀不影响判定，无后缀/ .js 视为业务请求
        assertTrue(monitor.isBusinessRequest("https://example.com/static/app.js?v=1"));
        assertTrue(monitor.isBusinessRequest("https://example.com/api/data?file=a.png"));

        // 仅允许 http(s)：其余协议一律排除
        assertFalse(monitor.isBusinessRequest("ws://example.com/socket"));
        assertFalse(monitor.isBusinessRequest("wss://example.com/socket"));
        assertFalse(monitor.isBusinessRequest("data:text/plain,hello"));
        assertFalse(monitor.isBusinessRequest("blob:https://example.com/uuid"));
        assertFalse(monitor.isBusinessRequest("file:///C:/temp/a.json"));
        assertFalse(monitor.isBusinessRequest("chrome-extension://abc/a.json"));
        assertFalse(monitor.isBusinessRequest("devtools://devtools/x"));
        assertFalse(monitor.isBusinessRequest("about:blank"));
        assertFalse(monitor.isBusinessRequest("/api/relative"));
        assertFalse(monitor.isBusinessRequest(null));
        assertFalse(monitor.isBusinessRequest("  "));

        // 关键字大小写不敏感、匹配整个 URL
        assertFalse(monitor.isBusinessRequest("https://example.com/api/analytics/list"));
        assertFalse(monitor.isBusinessRequest("https://example.com/api/BEACON"));
        assertFalse(monitor.isBusinessRequest("https://example.com/api/x?next=/analytics"));

        // 静态资源后缀（忽略查询串与片段）
        assertFalse(monitor.isBusinessRequest("https://example.com/static/logo.PNG"));
        assertFalse(monitor.isBusinessRequest("https://example.com/static/font.woff2?v=2"));
        assertFalse(monitor.isBusinessRequest("https://example.com/static/app.css#hash"));
    }

    // ---------------------------------------------------------------- long request / stale

    @Test
    void longRequestStopsBlockingButRemainsVisibleInPendingUrls() {
        monitor = newMonitor(SID, List.of(), 1000, 5000, 80);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/long-poll");
        assertEquals(1, monitor.pendingCount());

        sleep(150);
        assertEquals(0, monitor.pendingCount(), "超过 longRequestMs 后不再阻塞空闲判定");
        assertEquals(List.of("https://example.com/api/long-poll"), monitor.pendingUrls(),
                "长请求仍在途，pendingUrls 应能用于排查");

        finishRequest(SID, "r1");
        assertEquals(0, monitor.pendingUrls().size());
    }

    @Test
    void longRequestFinishDoesNotResetQuietWindow() {
        monitor = newMonitor(SID, List.of(), 400, 5000, 80);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/long-poll");
        sleep(150);

        // 在途已超长请求阈值；此时结束长请求不应重置静默计时
        finishRequest(SID, "r1");
        long start = System.nanoTime();
        assertTrue(monitor.awaitIdle(2000, 400));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        // 若结束被计入静默起点，这里必然要等满 400ms；不计入则从构造时的起点算，约 250ms 即可放行
        assertTrue(elapsedMs < 360, "长请求结束不应重置静默计时, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void shortRequestFinishResetsQuietWindow() {
        monitor = newMonitor(SID, List.of(), 200, 5000, 10_000);
        sleep(150);
        sendRequest(SID, "r1", "Fetch", "https://example.com/api/data");
        finishRequest(SID, "r1");

        long start = System.nanoTime();
        assertTrue(monitor.awaitIdle(2000, 200));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs >= 160, "短请求结束后需重新等满静默窗口, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void staleRequestsArePurgedWhenLongRequestDetectionDisabled() {
        monitor = newMonitor(SID, List.of(), 1000, 80, 0);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/hung");
        assertEquals(1, monitor.pendingCount());

        sleep(160);
        assertEquals(0, monitor.pendingCount(), "超过 stale TTL 的残留条目应被清理");
        assertTrue(monitor.pendingUrls().isEmpty());
    }

    @Test
    void redirectRefreshesSeenAtAndUrl() {
        monitor = newMonitor(SID, List.of(), 1000, 5000, 400);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/start");
        sleep(250);

        // 同 requestId 重定向：总在途已 250ms，刷新后从此刻重新计时
        send(SID, "Network.requestWillBeSent", redirectRequestParams("r1", "XHR", "https://example.com/api/next"));
        assertEquals(List.of("https://example.com/api/next"), monitor.pendingUrls());

        sleep(250);
        // 距首跳已 ~500ms > 400ms，但距重定向仅 ~250ms < 400ms，不应被判成长请求
        assertEquals(1, monitor.pendingCount(), "重定向应刷新 seenAt，避免被提前误判为长请求");
    }

    // ---------------------------------------------------------------- session switching

    @Test
    void sessionSwitchClearsOldInFlightAndKeepsFirstRequestOfNewSession() {
        AtomicReference<String> sid = new AtomicReference<>("s1");
        monitor = new NetworkMonitor(() -> false, sid::get, List.of(), 10_000, 5000, 10_000);

        sendRequest("s1", "r1", "XHR", "https://example.com/api/order");
        assertEquals(1, monitor.pendingCount());

        // 切标签页：新会话尚无事件时，也应在下次读取时清掉旧会话在途请求
        sid.set("s2");
        assertTrue(monitor.pendingUrls().isEmpty());
        assertEquals(0, monitor.pendingCount());

        // 旧会话的迟到事件被忽略
        sendRequest("s1", "r2", "XHR", "https://example.com/api/late");
        assertEquals(0, monitor.pendingCount());

        // 新会话首个请求正常计入
        sendRequest("s2", "r3", "XHR", "https://example.com/api/new-tab");
        assertEquals(1, monitor.pendingCount());
        assertEquals(List.of("https://example.com/api/new-tab"), monitor.pendingUrls());
    }

    @Test
    void concurrentSessionSwitchNeverDropsFirstRequestOfNewSession() throws Exception {
        for (int i = 0; i < 200; i++) {
            AtomicReference<String> sid = new AtomicReference<>("old-" + i);
            NetworkMonitor m = new NetworkMonitor(() -> false, sid::get, List.of(), 10_000, 5000, 10_000);
            String newSid = "new-" + i;
            String url = "https://example.com/api/new-" + i;
            sid.set(newSid);

            CountDownLatch start = new CountDownLatch(1);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread follower = new Thread(() -> {
                try {
                    start.await();
                    for (int n = 0; n < 20; n++) {
                        m.pendingCount();
                    }
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            follower.start();
            start.countDown();
            m.onCdpEvent(event(newSid, "Network.requestWillBeSent",
                    requestParams("r-" + i, "XHR", url)));
            follower.join();

            if (error.get() != null) {
                throw new AssertionError("follower thread failed", error.get());
            }
            assertEquals(List.of(url), m.pendingUrls(), "第 " + i + " 轮：新会话首个请求不应被并发 reset 清掉");
            m.close();
        }
    }

    @Test
    void eventsAfterCloseAreIgnored() {
        monitor = newMonitor(SID, List.of(), 1000, 5000, 10_000);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/order");
        assertEquals(1, monitor.pendingCount());

        monitor.close();
        assertTrue(monitor.isClosed());
        sendRequest(SID, "r2", "XHR", "https://example.com/api/after-close");
        assertEquals(0, monitor.pendingCount());
        assertTrue(monitor.pendingUrls().isEmpty());
        monitor.close(); // 幂等
    }

    // ---------------------------------------------------------------- awaitIdle

    @Test
    void awaitIdleReturnsTrueImmediatelyWhenNothingInFlightAndQuietElapsed() {
        monitor = newMonitor(SID, List.of(), 0, 5000, 10_000);
        long start = System.nanoTime();
        assertTrue(monitor.awaitIdle(1000, 0));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 150, "无在途请求且静默窗口为 0 时应立即返回, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void awaitIdleUsesDefaultQuietWindowWhenNegative() {
        monitor = newMonitor(SID, List.of(), 120, 5000, 10_000);
        assertEquals(120, monitor.getDefaultQuietWindowMs());
        long start = System.nanoTime();
        assertTrue(monitor.awaitIdle(1500, -1));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs >= 90, "应使用实例默认静默窗口, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void awaitIdleBlocksWhileRequestInFlightThenWaitsQuiet() {
        monitor = newMonitor(SID, List.of(), 150, 5000, 10_000);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/order");
        finishRequest(SID, "r1");

        long start = System.nanoTime();
        assertTrue(monitor.awaitIdle(2000, 150));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs >= 110, "请求结束后还应等满静默窗口, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void awaitIdleTimesOutAndReturnsFalse() {
        monitor = newMonitor(SID, List.of(), 60_000, 5000, 10_000);
        sendRequest(SID, "r1", "Fetch", "https://example.com/api/slow");

        long start = System.nanoTime();
        assertFalse(monitor.awaitIdle(120, -1));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs >= 100, "超时应等到 timeout, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void awaitIdleRejectsNegativeTimeout() {
        monitor = newMonitor(SID, List.of(), 100, 5000, 10_000);
        assertThrows(IllegalArgumentException.class, () -> monitor.awaitIdle(-1, 100));
    }

    @Test
    void awaitIdleReturnsFalseImmediatelyWhenClosed() {
        monitor = newMonitor(SID, List.of(), 60_000, 5000, 10_000);
        monitor.close();

        long start = System.nanoTime();
        assertFalse(monitor.awaitIdle(2000, 60_000));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 150, "监测关闭后应立即返回 false, 实际耗时=" + elapsedMs + "ms");
    }

    @Test
    void awaitIdleReturnsFalseImmediatelyWhenConnectionClosed() {
        AtomicBoolean connectionClosed = new AtomicBoolean(false);
        monitor = new NetworkMonitor(connectionClosed::get, () -> SID, List.of(), 0, 5000, 10_000);

        // 连接正常：静默窗口为 0，立即空闲
        assertTrue(monitor.awaitIdle(1000, 0));

        connectionClosed.set(true);
        sendRequest(SID, "r1", "XHR", "https://example.com/api/order");

        long start = System.nanoTime();
        assertFalse(monitor.awaitIdle(2000, 60_000));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 150, "连接断开后应立即返回 false, 实际耗时=" + elapsedMs + "ms");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
