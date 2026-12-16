package com.rfkj.huntingserver.mcpclient;


import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.service.EdgeNodeService;
import com.rfkj.huntingserver.utils.HelperUtil;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Component
@Slf4j
public class McpClientManage {

    /** 每个 client 允许同时存在的有状态会话数；=1 即串行独占 */
    private static final int MAX_CONCURRENT_SESSIONS_PER_CLIENT = 1;

    /** 池内 client 总数上限（跨 keyPath） */
    private static final int MAX_CLIENTS = 20;

    /** 借用时等待会话槽位/全局槽位的最长时间 */
    private static final long BORROW_TIMEOUT_SECONDS = 30;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration INIT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Semaphore clientSlots = new Semaphore(MAX_CLIENTS, true);
    private final EdgeNodeService edgeNodeService;

    public McpClientManage(EdgeNodeService edgeNodeService) {
        this.edgeNodeService = edgeNodeService;
    }
    /**
     * 使用方式
     * try (McpManage.McpLease lease = mcpManage.borrow(account, channel)) {
     *     McpSyncClient client = lease.client();
     *     var tools = client.listTools();
     *     var r1 = client.callTool(new CallToolRequest("step1", args1));
     *     var r2 = client.callTool(new CallToolRequest("step2", args2)); // 状态延续
     * } // close() 自动归还
     *
     * // rule.groovy —— 直接当变量用，无需 import
     * try (McpManage.McpLease lease = mcpManage.borrow(account, channel)) {
     *     def client = lease.client()
     *     client.callTool(new CallToolRequest("step1", args))
     * }
     * // 调用方：borrow + try-with-resources，负责 close
     * try (McpManage.McpLease lease = mcpManage.borrow(account, channel)) {
     *     doBusiness(lease)          // 把 lease 传进去
     * } // ← 调用方 close
     *
     * // 被调方：只用，不 close
     * def doBusiness(McpManage.McpLease lease) {
     *     def client = lease.client()
     *     client.callTool(new CallToolRequest("step1", args1))
     *     client.callTool(new CallToolRequest("step2", args2))
     *     // 不 close！close 责任在调用方
     * }
     */
    // ==================== 对外 API ====================

    /**
     * 借出一个有状态会话。务必用 try-with-resources，或 finally 里 close()。
     * 阻塞直到：该 keyPath 的会话槽位可用，且（首次创建时）全局 client 槽位可用。
     */
    public McpLease borrow(String account, String channel) {
        EdgeNode node = edgeNodeService.findByAccountAndChannel(account, channel);
        if (node == null) {
            throw new RuntimeException("Can't find edge node: account=" + account + ", channel=" + channel);
        }
        String keyPath = HelperUtil.getDefaultRuleKey(account,channel);

        Entry entry = entries.get(keyPath);
        if (entry == null || entry.removalMarked.get()) {
            entry = createOrGetEntry(keyPath, node);
        }
        return entry.borrow();
    }

    /** 配置变更时调用：标记旧条目待移除，等在途引用归还后自动销毁 */
    public void invalidate(String account, String channel) {
        EdgeNode node = edgeNodeService.findByAccountAndChannel(account, channel);
        if (node == null) return;
        String keyPath = HelperUtil.getDefaultRuleKey(node.getNodeUrl(), node.getApiKey());
        Entry entry = entries.get(keyPath);
        if (entry != null) {
            entry.markForRemoval();
            entries.remove(keyPath, entry);
        }
    }

    /** 监控用：当前池内条目数与各条目引用计数 */
    public Map<String, Integer> stats() {
        Map<String, Integer> result = new HashMap<>();
        entries.forEach((k, e) -> result.put(k, e.refCount.get()));
        return result;
    }

    // ==================== Entry 创建 ====================

    private Entry createOrGetEntry(String keyPath, EdgeNode node) {
        try {
            if (!clientSlots.tryAcquire(BORROW_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("MCP client 池已满，等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 MCP client 槽位被中断", e);
        }

        try {
            return entries.compute(keyPath, (k, old) -> {
                if (old != null && !old.removalMarked.get() && old.state.get() == State.READY) {
                    clientSlots.release(); // 已有可用条目，回滚全局许可
                    return old;
                }
                if (old != null && old.removalMarked.get()) {
                    old.markForRemoval(); // 销毁由引用归零触发
                }
                Entry e = new Entry(keyPath, node, MAX_CONCURRENT_SESSIONS_PER_CLIENT);
                try {
                    e.client = buildClient(node);
                    e.state.set(State.READY);
                    return e;
                } catch (RuntimeException ex) {
                    clientSlots.release(); // 初始化失败，回滚许可
                    throw ex;
                }
            });
        } catch (RuntimeException ex) {
            // compute 抛异常时 entries 未写入，许可已在上面回滚
            throw ex;
        }
    }

    private McpSyncClient buildClient(EdgeNode node) {
        String serverUrl = node.getNodeUrl();
        String apiKey = node.getApiKey().trim();

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .header("X-API-Key", apiKey);
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder(serverUrl)
                .endpoint("/mcp")
                .requestBuilder(requestBuilder)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();

        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(REQUEST_TIMEOUT)
                .initializationTimeout(INIT_TIMEOUT)
                .build();
        try {
            client.initialize();
        } catch (RuntimeException e) {
            client.close();
            log.warn("连接节点 MCP 失败 url={}", serverUrl, e);
            throw new IllegalStateException("连接节点 MCP 失败：node=" + serverUrl, e);
        }
        return client;
    }

    // ==================== 内部状态枚举 ====================

    enum State { INIT, READY, CLOSING, CLOSED }

    // ==================== Entry：引用计数 + 会话槽位 + 生命周期 ====================

    final class Entry {
        final String keyPath;
        final EdgeNode node;
        final Semaphore sessionPermits;
        final AtomicInteger refCount = new AtomicInteger(0);
        final AtomicReference<State> state = new AtomicReference<>(State.INIT);
        final AtomicBoolean removalMarked = new AtomicBoolean(false);

        volatile McpSyncClient client;

        Entry(String keyPath, EdgeNode node, int maxConcurrentSessions) {
            this.keyPath = keyPath;
            this.node = node;
            this.sessionPermits = new Semaphore(maxConcurrentSessions, true);
        }

        McpLease borrow() {
            try {
                if (!sessionPermits.tryAcquire(BORROW_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("等待 MCP 会话槽位超时: " + keyPath);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 MCP 会话槽位被中断: " + keyPath, e);
            }
            refCount.incrementAndGet();

            // 拿到许可后双重检查：可能已被标记销毁
            if (removalMarked.get() || state.get() == State.CLOSED) {
                releaseInternal();
                throw new IllegalStateException("MCP client 已失效: " + keyPath);
            }
            return new McpLease(keyPath, client, this);
        }

        /** 归还一个引用：计数 -1 + 释放会话许可；归零且被标记移除则销毁 */
        void releaseInternal() {
            int remaining = refCount.decrementAndGet();
            sessionPermits.release();
            if (remaining == 0 && removalMarked.get()) {
                destroy();
            }
        }

        void markForRemoval() {
            removalMarked.set(true);
            if (refCount.get() == 0) {
                destroy();
            }
        }

        private void destroy() {
            boolean transitioned = state.compareAndSet(State.READY, State.CLOSING)
                    || state.compareAndSet(State.INIT, State.CLOSING);
            if (!transitioned) return; // 已被销毁或正在销毁
            try {
                if (client != null) {
                    client.close();
                }
            } catch (Exception e) {
                log.warn("关闭 MCP client 失败 keyPath={}", keyPath, e);
            } finally {
                state.set(State.CLOSED);
                clientSlots.release(); // 释放全局 client 槽位
            }
        }
    }

    // ==================== Lease：有状态会话句柄 ====================

    public final class McpLease implements AutoCloseable {
        private final String keyPath;
        private final McpSyncClient client;
        private final Entry entry;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        McpLease(String keyPath, McpSyncClient client, Entry entry) {
            this.keyPath = keyPath;
            this.client = client;
            this.entry = entry;
        }

        /** 会话期间独占的 client */
        public McpSyncClient client() {
            if (closed.get()) {
                throw new IllegalStateException("lease already closed: " + keyPath);
            }
            return client;
        }

        public String keyPath() {
            return keyPath;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                entry.releaseInternal();
            }
        }
    }
}