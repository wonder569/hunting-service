package com.rfkj.huntingserver.mcpclient;

import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import com.rfkj.huntingserver.service.EdgeNodeService;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP Client 管理器：按 account + channel 维护唯一客户端实例。
 *
 * <p>同一 account + channel 对应同一资源键，只保留一个 McpSyncClient；重复获取返回同一实例，
 * 不会重复创建连接。支持显式销毁单个客户端或全部客户端。</p>
 */
@Component
public class McpClient {

    private static final Logger log = LoggerFactory.getLogger(McpClient.class);

    private final EdgeNodeService edgeNodeService;
    private final GroovySchedulerProperties properties;
    private final ConcurrentHashMap<String, Entry> clients = new ConcurrentHashMap<>();

    public McpClient(EdgeNodeService edgeNodeService, GroovySchedulerProperties properties) {
        this.edgeNodeService = edgeNodeService;
        this.properties = properties;
    }

    /**
     * 获取 account + channel 对应的客户端：不存在则创建，已存在直接返回同一实例。
     */
    public McpSyncClient getClient(String account, String channel) {
        String acc = normalizeAccount(account);
        String chn = normalizeChannel(channel);
        String key = resourceKey(acc, chn);
        return clients.compute(key, (k, existing) -> {
            if (existing != null) {
                return existing;
            }
            EdgeNode node = edgeNodeService.findByAccountAndChannel(acc, chn);
            if (node == null) {
                throw new IllegalStateException("未找到可用节点：account=" + acc + ", channel=" + chn);
            }
            McpSyncClient created = buildClient(node, key);
            return new Entry(created);
        }).client;
    }

    /**
     * 销毁 account + channel 对应的客户端并关闭连接。不存在时返回 false。
     */
    public boolean destroy(String account, String channel) {
        String key = resourceKey(account, channel);
        Entry removed = clients.remove(key);
        if (removed == null) return false;
        closeQuietly(removed.client, key);
        return true;
    }
    /**
     * 销毁全部客户端。
     */
    @PreDestroy
    public void destroyAll() {
        for (String key : clients.keySet()) {
            Entry removed = clients.remove(key);
            if (removed != null) {
                closeQuietly(removed.client, key);
            }
        }
    }



    private McpSyncClient buildClient(EdgeNode node, String key) {
        String nodeUrl = node.getNodeUrl().trim();
        String apiKey = node.getApiKey().trim();
        String endpoint = node.getEndpoint().trim();
        Duration initTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpInitializationTimeoutSeconds()));
        Duration requestTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpRequestTimeoutSeconds()));
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .header("X-MCP-Token", apiKey);
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder(nodeUrl)
                .endpoint(endpoint)
                .requestBuilder(requestBuilder)
                .connectTimeout(initTimeout)
                .build();
        McpSyncClient client = io.modelcontextprotocol.client.McpClient.sync(transport)
                .requestTimeout(requestTimeout)
                .initializationTimeout(initTimeout)
                .build();
        try {
            client.initialize();
            log.info("MCP client 已创建 key={}, node={}", key, nodeUrl);
            return client;
        } catch (RuntimeException e) {
            closeQuietly(client, key);
            log.warn("连接节点 MCP 失败 key={}, url={}: {}", key, nodeUrl, describe(e));
            throw new IllegalStateException("连接节点 MCP 失败：key=" + key + ", url=" + nodeUrl
                    + ", " + describe(e), e);
        }
    }





    /** 资源键：account_channel（渠道为规范化的域名，点替换为下划线）。 */
    private static String resourceKey(String account, String channel) {
        String acc = normalizeAccount(account);
        String chn = normalizeChannel(channel);
        if (acc.length() + 1 + chn.length() > 240) {
            throw new IllegalArgumentException("节点渠道与账号组合过长，标识不能超过 240 个字符");
        }
        return acc + "_" + chn.replace('.', '_');
    }

    /** 规范化并校验节点账号：手机号数字串，最长 32 位。 */
    public static String normalizeAccount(String account) {
        if (account == null || !account.matches("[0-9]{1,32}")) {
            throw new IllegalArgumentException("节点账号必须为手机号数字串，最长32位");
        }
        return account;
    }

    /** 规范化并校验节点渠道：仅允许域名，不允许协议、路径、端口或下划线。 */
    public static String normalizeChannel(String channel) {
        if (channel == null || channel.isBlank()) {
            throw new IllegalArgumentException("节点渠道不能为空");
        }
        String value = channel.trim().toLowerCase(Locale.ROOT);
        if (value.length() > 253 || !value.contains(".") || value.matches("[0-9.]+")) {
            throw new IllegalArgumentException("节点渠道必须为域名，不允许协议、路径或端口");
        }
        for (String label : value.split("\\.", -1)) {
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) {
                throw new IllegalArgumentException("节点渠道必须为域名，不允许协议、路径、端口或下划线");
            }
        }
        return value;
    }

    private static void closeQuietly(McpSyncClient client, String key) {
        try {
            client.close();
        } catch (Exception e) {
            log.warn("关闭 MCP client 失败 key={}: {}", key, describe(e));
        }
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    private static final class Entry {
        final McpSyncClient client;

        Entry(McpSyncClient client) {
            this.client = client;
        }
    }
}
