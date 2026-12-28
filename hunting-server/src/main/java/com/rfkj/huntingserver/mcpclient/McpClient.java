package com.rfkj.huntingserver.mcpclient;

import com.rfkj.huntingcommon.ResourceKeys;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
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
 * <p>协议为 2026-07-28 MODERN（无状态）：客户端构建不做 I/O，没有 initialize 握手或会话，
 * 每个请求自带协议版本与客户端能力，并要求节点在 {@code _meta} 之外校验路由头。
 * 同一节点只保留一个 {@link McpSyncClient}；节点 URL / API Key / 端点变化时按签名自动重建。
 * 连接的创建只在「按节点的互斥锁」内进行，不占用 ConcurrentHashMap 的桶锁，
 * 因此不同节点可以并行构建，慢节点也不会阻塞其它节点的缓存读取。</p>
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
        return entryForNode(node).client;
    }

    /** Existing authenticated transport for extension RPCs not exposed by McpSyncClient. */
    HttpClientMcpTransport transportForNode(Integer nodeId) {
        return entryForNode(nodes.findById(nodeId)
                .orElseThrow(() -> new IllegalArgumentException("节点不存在：" + nodeId))).transport;
    }

    private Entry entryForNode(EdgeNode node) {
        Integer nodeId = node.getId();
        String nodeUrl = requireNodeUrl(node);
        String apiKey = requireApiKey(node);
        String endpoint = properties.getNodeMcpEndpoint();
        String signature = nodeUrl + "\n" + apiKey + "\n" + endpoint;

        Entry existing = clients.get(nodeId);
        if (existing != null && existing.signature.equals(signature)) {
            return existing;
        }
        ReentrantLock lock = locks.computeIfAbsent(nodeId, k -> new ReentrantLock());
        lock.lock();
        try {
            existing = clients.get(nodeId);
            if (existing != null && existing.signature.equals(signature)) {
                return existing;
            }
            if (existing != null) {
                log.info("节点 MCP 配置已变更，重建客户端 node={}", nodeId);
            }
            Entry created = buildClient(nodeId, nodeUrl, apiKey, endpoint, signature);
            clients.put(nodeId, created);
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

    /** 丢弃节点客户端（传输失败、节点重启或配置变更时调用），下次获取会重新构建。 */
    public boolean invalidate(Integer nodeId) {
        return clients.remove(nodeId) != null;
    }

    @PreDestroy
    public void destroyAll() {
        clients.clear();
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

    private Entry buildClient(Integer nodeId, String nodeUrl, String apiKey, String endpoint, String signature) {
        Duration connectTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpInitializationTimeoutSeconds()));
        Duration requestTimeout = Duration.ofSeconds(Math.max(1, properties.getMcpRequestTimeoutSeconds()));
        try {
            HttpClientMcpTransport transport = HttpClientMcpTransport
                    .builder(endpointUri(nodeUrl, endpoint))
                    .connectTimeout(connectTimeout)
                    .requestCustomizer(McpHttpRequestCustomizer.fromSync(
                            (request, headers, context) -> headers.set("X-MCP-Token", apiKey)))
                    .build();
            McpSyncClient client = io.modelcontextprotocol.modern.client.McpClient.sync(transport)
                    .clientInfo(McpSchema.Implementation.builder("hunting-server", "1.0").build())
                    .roundTimeout(requestTimeout)
                    .build();
            log.info("MCP client 已创建 node={}, url={}", nodeId, nodeUrl);
            return new Entry(client, transport, signature);
        } catch (RuntimeException e) {
            log.warn("创建节点 MCP 客户端失败 node={}, url={}: {}", nodeId, nodeUrl, describe(e));
            throw new IllegalStateException("创建节点 MCP 客户端失败：node=" + nodeId
                    + ", url=" + nodeUrl + ", " + describe(e), e);
        }
    }

    /** 拼接节点根地址与 MCP 端点；端点缺省或以 / 开头时都能拼成合法 URI。 */
    private static URI endpointUri(String nodeUrl, String endpoint) {
        String base = nodeUrl.endsWith("/") ? nodeUrl.substring(0, nodeUrl.length() - 1) : nodeUrl;
        String path = endpoint == null || endpoint.isBlank() ? "/mcp" : endpoint.trim();
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return URI.create(base + path);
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

    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    /** 缓存项：客户端 + 建立时的配置签名，用于判断配置是否变更。 */
    private record Entry(McpSyncClient client, HttpClientMcpTransport transport, String signature) { }
}