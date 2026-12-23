package com.rfkj.huntingnode.cdpsdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Chrome DevTools Protocol 的 WebSocket JSON-RPC 通道。
 *
 * <p>直接连接 Chrome 的 browser 级 WebSocket（由 {@code --remote-debugging-port=0}
 * 启动后通过 DevToolsActivePort 文件拿到实际端口），不经过 chromedriver，
 * 页面侧不会出现 {@code navigator.webdriver=true} 等 WebDriver 特征。</p>
 */
public class CdpConnection implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(CdpConnection.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AtomicLong nextId = new AtomicLong();
    private final ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<JsonNode>> pending =
            new ConcurrentHashMap<>();
    /** 事件订阅者：入参为完整 CDP 消息（含 method / params / sessionId） */
    private final CopyOnWriteArrayList<Consumer<JsonNode>> listeners = new CopyOnWriteArrayList<>();
    private final StringBuilder partial = new StringBuilder();
    private final Object sendLock = new Object();

    private volatile WebSocket socket;
    private volatile boolean closed;

    private CdpConnection() {
    }

    public static CdpConnection connect(URI uri, Duration timeout) {
        CdpConnection connection = new CdpConnection();
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(timeout).build();
            WebSocket ws = client.newWebSocketBuilder()
                    .connectTimeout(timeout)
                    .buildAsync(uri, connection.new Listener())
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            connection.socket = ws;
            return connection;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new CdpException("连接 CDP WebSocket 失败: " + uri + " - " + rootMessage(e), e);
        }
    }

    public boolean isClosed() {
        return closed;
    }

    /**
     * 订阅所有 CDP 事件消息；返回取消订阅句柄。
     */
    public Runnable addListener(Consumer<JsonNode> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    public JsonNode send(String method, ObjectNode params, String sessionId, Duration timeout) {
        if (closed) {
            throw new CdpException("CDP 连接已关闭");
        }
        long id = nextId.incrementAndGet();
        ObjectNode request = MAPPER.createObjectNode();
        request.put("id", id);
        request.put("method", method);
        if (params != null) {
            request.set("params", params);
        }
        if (sessionId != null && !sessionId.isBlank()) {
            request.put("sessionId", sessionId);
        }
        java.util.concurrent.CompletableFuture<JsonNode> future = new java.util.concurrent.CompletableFuture<>();
        pending.put(id, future);
        try {
            String json = MAPPER.writeValueAsString(request);
            synchronized (sendLock) {
                socket.sendText(json, true).get(5, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            pending.remove(id);
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new CdpException("发送 CDP 命令失败: " + method + " - " + rootMessage(e), e);
        }
        try {
            JsonNode response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            JsonNode error = response.get("error");
            if (error != null) {
                String message = error.path("message").asText("CDP 命令失败");
                throw new CdpException(message + " (" + method + ")");
            }
            return response.path("result");
        } catch (TimeoutException e) {
            pending.remove(id);
            throw new CdpException("CDP 命令超时: " + method + " (" + timeout.toMillis() + "ms)", e);
        } catch (InterruptedException e) {
            pending.remove(id);
            Thread.currentThread().interrupt();
            throw new CdpException("CDP 命令被中断: " + method, e);
        } catch (ExecutionException e) {
            pending.remove(id);
            throw new CdpException("CDP 命令失败: " + method + " - " + rootMessage(e), e);
        }
    }

    private void handleMessage(String text) {
        JsonNode node;
        try {
            node = MAPPER.readTree(text);
        } catch (Exception e) {
            log.debug("invalid CDP message: {}", e.getMessage());
            return;
        }
        JsonNode idNode = node.get("id");
        if (idNode != null && idNode.canConvertToLong()) {
            java.util.concurrent.CompletableFuture<JsonNode> future = pending.remove(idNode.asLong());
            if (future != null) {
                future.complete(node);
            }
            return;
        }
        if (node.hasNonNull("method")) {
            for (Consumer<JsonNode> listener : listeners) {
                try {
                    listener.accept(node);
                } catch (Exception e) {
                    log.debug("CDP event listener error: {}", e.getMessage());
                }
            }
        }
    }

    private void failAll(Throwable error) {
        for (Long id : List.copyOf(pending.keySet())) {
            java.util.concurrent.CompletableFuture<JsonNode> future = pending.remove(id);
            if (future != null) {
                future.completeExceptionally(error);
            }
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        failAll(new CdpException("CDP 连接已关闭"));
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "").get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
        }
        listeners.clear();
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() != null ? cur.getMessage() : cur.getClass().getSimpleName();
    }

    private final class Listener implements WebSocket.Listener {

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            String complete = null;
            synchronized (partial) {
                partial.append(data);
                if (last) {
                    complete = partial.toString();
                    partial.setLength(0);
                }
            }
            if (complete != null) {
                handleMessage(complete);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            log.debug("CDP WebSocket error: {}", error.getMessage());
            failAll(new CdpException("CDP 连接异常: " + rootMessage(error), error));
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            log.debug("CDP WebSocket closed: {} {}", statusCode, reason);
            failAll(new CdpException("CDP 连接已关闭: " + statusCode + " " + reason));
            return null;
        }
    }
}
