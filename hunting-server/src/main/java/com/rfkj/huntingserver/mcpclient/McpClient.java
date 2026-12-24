package com.rfkj.huntingserver.mcpclient;

import com.rfkj.huntingcommon.ResourceKeys;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 节点 MCP 客户端的唯一管理器：按 nodeId 池化连接，按账号 + 渠道解析节点。
 *
 * <p>同一节点只保留一个 {@link McpSyncClient}；节点 URL / API Key / 端点变化时按签名自动重建。
 * 连接的创建与初始化只在「按节点的互斥锁」内进行，不占用 ConcurrentHashMap 的桶锁，
 * 因此不同节点可以并行初始化，慢节点也不会阻塞其它节点的缓存读取。</p>
 *
 * <p>账号 + 渠道 → 资源键使用 {@link ResourceKeys}，与节点侧 Profile 目录规则完全一致。</p>
 */
@Component
public class McpClient {

    private static final Logger log = LoggerFactory.getLogger(McpClient.class);

    private final EdgeNodeRepo nodes;
    private final AccountRepo accounts;
    private final ChannelRepo channels;
    private final GroovySchedulerProperties properties;

    private final ConcurrentHashMap<Integer, Entry> clients = new ConcurrentHashMap<>();
    // 锁的生命周期独立于客户端缓存：invalidate 不删锁，避免并发下重建锁导致互斥失效
    private final ConcurrentHashMap<Integer, ReentrantLock> locks = new ConcurrentHashMap<>();

    public McpClient(EdgeNodeRepo nodes,
                     AccountRepo accounts,
                     ChannelRepo channels,
                     GroovySchedulerProperties properties) {
        this.nodes = nodes;
        this.accounts = accounts;
        this.channels = channels;
        this.properties = properties;
    }

    /**
     * 获取账号 + 渠道对应的客户端：先按账号渠道定位绑定节点，再复用该节点的池化连接。
     * 渠道接受完整 URL 或裸域名，按 host 匹配，因此协议/路径/大小写差异不影响定位。
     */
    public McpSyncClient getClient(String account, String channel) {
        return forNode(resolveNode(account, channel));
    }

    /** 按节点主键获取池化客户端。 */
    public McpSyncClient forNode(Integer nodeId) {
        EdgeNode node = nodes.findById(nodeId)
                .orElseThrow(() -> new IllegalArgumentException("节点不存在：" + nodeId));
        return forNode(node);
    }

    /** 按节点记录获取池化客户端；配置签名变化时自动重建。 */
    public McpSyncClient forNode(EdgeNode node) {
        Integer nodeId = node.getId();
        String nodeUrl = requireNodeUrl(node);
        String apiKey = requireApiKey(node);
        String endpoint = properties.getNodeMcpEndpoint();
        String signature = nodeUrl + "\n" + apiKey + "\n" + endpoint;

        Entry existing = clients.get(nodeId);
        if (existing != null && existing.signature.equals(signature)) {
            return existing.client;
        }
        ReentrantLock lock = locks.computeIfAbsent(nodeId, k -> new ReentrantLock());
        lock.lock();
        try {
            existing = clients.get(nodeId);
            if (existing != null && existing.signature.equals(signature)) {
                return existing.client;
            }
            if (existing != null) {
                log.info("节点 MCP 配置已变更，重建客户端 node={}", nodeId);
                closeQuietly(existing.client, nodeId);
            }
            McpSyncClient created = buildClient(nodeId, nodeUrl, apiKey, endpoint);
            clients.put(nodeId, new Entry(created, signature));
            return created;
        } finally {
            lock.unlock();
        }
    }

    /** 销毁账号 + 渠道对应节点的客户端。节点不存在或没有缓存时返回 false。 */
    public boolean destroy(String account, String channel) {
        EdgeNode node;
        try {
            node = resolveNode(account, channel);
        } catch (RuntimeException e) {
            return false;
        }
        return invalidate(node.getId());
    }

    /** 丢弃节点客户端（连接失效、节点重启或配置变更时调用），下次获取会重新初始化。 */
    public boolean invalidate(Integer nodeId) {
        Entry removed = clients.remove(nodeId);
        if (removed == null) {
            return false;
        }
        closeQuietly(removed.client, nodeId);
        return true;
    }

    @PreDestroy
    public void destroyAll() {
        for (Integer nodeId : clients.keySet()) {
            invalidate(nodeId);
        }
    }

    /**
     * 按账号 + 渠道定位绑定节点：遍历该账号在各渠道下的记录，用统一的渠道键比较，
     * 命中后返回账号绑定的节点。避免 SQL join 在多账号同渠道时返回多行。
     */
    private EdgeNode resolveNode(String account, String channel) {
        if (account == null || account.isBlank()) {
            throw new IllegalArgumentException("账号不能为空");
        }
        String acc = account.trim();
        String targetKey = ResourceKeys.channelKey(channel);
        for (Account candidate : accounts.findByAccountNumberOrderByIdAsc(acc)) {
            if (candidate.getRelateChannel() == null || candidate.getRelateEdgeNode() == null) {
                continue;
            }
            Channel candidateChannel = channels.findById(candidate.getRelateChannel()).orElse(null);
            if (candidateChannel == null || candidateChannel.getChannelUrl() == null
                    || candidateChannel.getChannelUrl().isBlank()) {
                continue;
            }
            if (!targetKey.equals(ResourceKeys.channelKey(candidateChannel.getChannelUrl()))) {
                continue;
            }
            EdgeNode node = nodes.findById(candidate.getRelateEdgeNode()).orElse(null);
            if (node != null) {
                return node;
            }
        }
        throw new IllegalStateException("未找到可用节点：account=" + acc + ", channel=" + channel);
    }

    private McpSyncClient buildClient(Integer nodeId, String nodeUrl, String apiKey, String endpoint) {
        Duration initTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpInitializationTimeoutSeconds()));
        Duration requestTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpRequestTimeoutSeconds()));
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder().header("X-MCP-Token", apiKey);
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
            log.info("MCP client 已创建 node={}, url={}", nodeId, nodeUrl);
            return client;
        } catch (RuntimeException e) {
            closeQuietly(client, nodeId);
            log.warn("连接节点 MCP 失败 node={}, url={}: {}", nodeId, nodeUrl, describe(e));
            throw new IllegalStateException("连接节点 MCP 失败：node=" + nodeId
                    + ", url=" + nodeUrl + ", " + describe(e), e);
        }
    }

    private static String requireNodeUrl(EdgeNode node) {
        String nodeUrl = node.getNodeUrl() == null ? "" : node.getNodeUrl().trim();
        URI uri;
        try {
            uri = URI.create(nodeUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("节点 URL 无效：" + node.getId(), e);
        }
        if (uri.getHost() == null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalStateException("节点 URL 必须是 HTTP(S) 地址：" + node.getId());
        }
        return nodeUrl;
    }

    private static String requireApiKey(EdgeNode node) {
        String apiKey = node.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("节点未配置 API Key：" + node.getId());
        }
        return apiKey.trim();
    }

    private static void closeQuietly(McpSyncClient client, Integer nodeId) {
        try {
            client.close();
        } catch (Exception e) {
            log.warn("关闭 MCP client 失败 node={}: {}", nodeId, describe(e));
        }
    }

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    /** 缓存项：客户端 + 建立时的配置签名，用于判断配置是否变更。 */
    private static final class Entry {
        final McpSyncClient client;
        final String signature;

        Entry(McpSyncClient client, String signature) {
            this.client = client;
            this.signature = signature;
        }
    }
}