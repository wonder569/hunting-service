package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.mcpclient.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.channels.ClosedChannelException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 节点 MCP 客户端集合。
 *
 * <p>节点的 MCP 端点使用数据库中的 API Key 鉴权（X-API-Key 请求头）。定时任务执行时
 * 每次独立创建并在结束后关闭；任务队列调度器则使用 Spring 单例以复用连接。单例会按
 * 节点 URL/API Key/端点校验客户端是否过期，配置变更后自动重建。</p>
 */
@Component
public class NodeMcpClients implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(NodeMcpClients.class);


    private final EdgeNodeRepo nodes;
    private final AccountRepo accounts;
    private final ChannelRepo channels;
    private final GroovySchedulerProperties properties;
    private final McpClient mcpClient;
    private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
    private final Map<Integer, McpSyncClient> clients = new HashMap<>();

    private McpSyncClient accountClient(Account account) {
        Channel channel = channels.findById(account.getRelateChannel())
                .orElseThrow(() -> new IllegalStateException("账号关联渠道不存在：" + account.getRelateChannel()));
        String channelUrl = channel.getChannelUrl();
        if (channelUrl == null || channelUrl.isBlank()) {
            throw new IllegalStateException("渠道未配置渠道 URL：" + channel.getId());
        }
        return mcpClient.getClient(account.getAccountNumber(), channelUrl.trim());
    }

    private final Map<Integer, String> clientSignatures = new HashMap<>();

    public NodeMcpClients(EdgeNodeRepo nodes,
                          AccountRepo accounts,
                          ChannelRepo channels,
                          GroovySchedulerProperties properties,
                          McpClient mcpClient) {
        this.nodes = nodes;
        this.accounts = accounts;
        this.channels = channels;
        this.properties = properties;
        this.mcpClient = mcpClient;
    }

    /**
     * 以账号为单位调用工具：根据账号记录确定绑定节点，并自动注入账号、渠道和按固定规则
     * 生成的 Profile 标识。节点会在自己的用户目录下把标识解析成完整 Profile 目录。
     */
    public Object callToolForAccount(Integer accountId, String toolName, Map<String, Object> arguments) {
        Account account = requireAccount(accountId);
        McpSyncClient client = accountClient(account);
        Map<String, Object> opened = asMap(toValue(account.getRelateEdgeNode(), "node_session_open",
                client.callTool(new McpSchema.CallToolRequest("node_session_open", Map.of("requestId", java.util.UUID.randomUUID().toString())))));
        String sessionId = String.valueOf(opened.get("sessionId"));
        try {
            Map<String, Object> args = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
            if (args.containsKey("sessionId")) throw new IllegalArgumentException("单次调用不能传入外部sessionId");
            args.put("sessionId", sessionId);
            return toValue(account.getRelateEdgeNode(), toolName, client.callTool(new McpSchema.CallToolRequest(toolName, args)));
        } finally {
            try {
                toValue(account.getRelateEdgeNode(), "node_session_close", client.callTool(
                        new McpSchema.CallToolRequest("node_session_close", Map.of("sessionId", sessionId))));
            } catch (RuntimeException e) {
                log.warn("单次业务会话关闭失败 session={}", sessionId, e);
            }
        }
    }


    public Map<String, Object> submitJob(Integer nodeId,
                                         String toolName,
                                         Map<String, Object> arguments,
                                         String jobKey) {
        throw new IllegalArgumentException("作业必须绑定账号；使用submitJobForAccount，禁止无账号节点提交");
    }

    public Map<String, Object> jobStatus(Integer nodeId, String jobId) {
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("jobId 不能为空");
        }
        throw new IllegalArgumentException("作业查询必须绑定账号；使用jobStatusForAccount");
    }

    public Map<String, Object> cancelJob(Integer nodeId, String jobId) {
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("jobId 不能为空");
        }
        throw new IllegalArgumentException("作业取消必须绑定账号；使用cancelJobForAccount");
    }

    public Object callTool(Integer nodeId, String toolName, Map<String, Object> arguments) {
        if (!"node_health".equals(toolName))
            throw new IllegalArgumentException("业务工具必须绑定账号和会话；使用callToolForAccount或mcpClient.getClient");
        McpSyncClient client;
        synchronized (this) {
            client = client(nodeId);
        }
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        McpSchema.CallToolResult result;
        try {
            result = client.callTool(new McpSchema.CallToolRequest(toolName, args));
        } catch (RuntimeException e) {
            // 节点重启/连接失效时丢弃缓存，下一轮重新初始化 MCP 会话。
            invalidate(nodeId);
            log.warn("调用节点 MCP 工具失败 node={}, tool={}: {}", nodeId, toolName, describe(e));
            throw new IllegalStateException("调用节点 MCP 工具失败：node=" + nodeId
                    + ", tool=" + toolName + ", " + describe(e), e);
        }

        return toValue(nodeId, toolName, result);
    }

    public Object callTool(Integer nodeId, String toolName) {
        return callTool(nodeId, toolName, Map.of());
    }

    public Object callToolOnNode(String nodeName, String toolName, Map<String, Object> arguments) {
        EdgeNode node = nodes.findFirstByNodeName(nodeName);
        if (node == null) {
            throw new IllegalArgumentException("节点不存在：" + nodeName);
        }
        return callTool(node.getId(), toolName, arguments);
    }

    public synchronized List<McpSchema.Tool> listToolDefinitions(Integer nodeId) {
        McpSyncClient client = client(nodeId);
        try {
            return new ArrayList<>(client.listTools().tools());
        } catch (RuntimeException first) {
            invalidate(nodeId);
            if (!isClosedTransport(first)) {
                log.warn("读取节点工具失败 node={}: {}", nodeId, describe(first));
                throw new IllegalStateException("读取节点工具失败：node=" + nodeId
                        + ", " + describe(first), first);
            }
            // 复用的 MCP 会话可能被节点重启/空闲回收关闭；丢弃后重连一次再读取。
            log.warn("读取节点工具时 MCP 传输已关闭，重连后重试 node={}", nodeId);
            McpSyncClient reconnected = client(nodeId);
            try {
                return new ArrayList<>(reconnected.listTools().tools());
            } catch (RuntimeException second) {
                invalidate(nodeId);
                log.warn("重连后读取节点工具仍失败 node={}: {}", nodeId, describe(second));
                throw new IllegalStateException("读取节点工具失败（已重连一次）：node=" + nodeId
                        + ", " + describe(second), second);
            }
        }
    }

    public List<String> listTools(Integer nodeId) {
        return listToolDefinitions(nodeId).stream().map(McpSchema.Tool::name).toList();
    }

    /**
     * 读取节点 MCP Server 暴露的 resources。节点未声明 resources 能力时返回空列表。
     */
    public synchronized List<McpSchema.Resource> listResources(Integer nodeId) {
        McpSyncClient client = client(nodeId);
        if (!supportsResources(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listResources().resources());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源", nodeId, e);
        }
    }

    public synchronized List<McpSchema.ResourceTemplate> listResourceTemplates(Integer nodeId) {
        McpSyncClient client = client(nodeId);
        if (!supportsResources(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listResourceTemplates().resourceTemplates());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源模板", nodeId, e);
        }
    }

    public synchronized McpSchema.ReadResourceResult readResource(Integer nodeId, String uri) {
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException("MCP 资源 URI 不能为空");
        }
        McpSyncClient client = client(nodeId);
        if (!supportsResources(client)) {
            throw new IllegalStateException("节点未声明 MCP resources 能力：node=" + nodeId);
        }
        try {
            return client.readResource(new McpSchema.ReadResourceRequest(uri.trim()));
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源内容", nodeId, e);
        }
    }

    /**
     * 读取节点 MCP Server 暴露的 prompts。节点未声明 prompts 能力时返回空列表。
     */
    public synchronized List<McpSchema.Prompt> listPrompts(Integer nodeId) {
        McpSyncClient client = client(nodeId);
        if (!supportsPrompts(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listPrompts().prompts());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 提示词", nodeId, e);
        }
    }

    public synchronized McpSchema.GetPromptResult getPrompt(Integer nodeId,
                                                            String name,
                                                            Map<String, Object> arguments) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("MCP 提示词名称不能为空");
        }
        McpSyncClient client = client(nodeId);
        if (!supportsPrompts(client)) {
            throw new IllegalStateException("节点未声明 MCP prompts 能力：node=" + nodeId);
        }
        try {
            return client.getPrompt(new McpSchema.GetPromptRequest(
                    name.trim(), arguments == null ? Map.of() : arguments));
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 提示词内容", nodeId, e);
        }
    }

    /**
     * 供脚本选择的节点列表，不包含 API Key。
     */
    public List<Map<String, Object>> nodes() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (EdgeNode node : nodes.findAll()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", node.getId());
            item.put("name", node.getNodeName());
            item.put("url", node.getNodeUrl());
            item.put("lastActiveTime", node.getLastActiveTime());
            result.add(item);
        }
        return result;
    }

    private static boolean supportsResources(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.getServerCapabilities();
        return capabilities != null && capabilities.resources() != null;
    }

    private static boolean supportsPrompts(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.getServerCapabilities();
        return capabilities != null && capabilities.prompts() != null;
    }

    private IllegalStateException nodeReadFailure(String action, Integer nodeId, RuntimeException cause) {
        invalidate(nodeId);
        log.warn("{}失败 node={}: {}", action, nodeId, describe(cause));
        return new IllegalStateException(action + "失败：node=" + nodeId + ", " + describe(cause), cause);
    }

    private Account requireAccount(Integer accountId) {
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("账号不存在：" + accountId));
        if (account.getRelateEdgeNode() == null) {
            throw new IllegalStateException("账号未绑定节点：" + accountId);
        }
        if (account.getAccountNumber() == null || account.getAccountNumber().isBlank()) {
            throw new IllegalStateException("账号未配置账号标识：" + accountId);
        }
        return account;
    }

    private Map<String, Object> accountArguments(Account account,
                                                 Map<String, Object> arguments) {
        Channel channel = channels.findById(account.getRelateChannel())
                .orElseThrow(() -> new IllegalStateException("账号关联渠道不存在：" + account.getRelateChannel()));
        if (channel.getChannelUrl() == null || channel.getChannelUrl().isBlank()) {
            throw new IllegalStateException("渠道未配置渠道 URL：" + channel.getId());
        }
        String accountNumber = account.getAccountNumber().trim();
        String channelUrl = channel.getChannelUrl().trim();
        Map<String, Object> args = new LinkedHashMap<>();
        if (arguments != null) {
            args.putAll(arguments);
        }
        args.put("accountId", account.getId());
        args.put("accountNumber", accountNumber);
        args.put("channelUrl", channelUrl);
        return args;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalStateException("节点作业接口返回格式异常: " + value);
    }

    private McpSyncClient client(Integer nodeId) {
        EdgeNode node = nodes.findById(nodeId)
                .orElseThrow(() -> new IllegalArgumentException("节点不存在：" + nodeId));
        String nodeUrl = node.getNodeUrl() == null ? "" : node.getNodeUrl().trim();
        URI uri;
        try {
            uri = URI.create(nodeUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("节点 URL 无效：" + nodeId, e);
        }
        if (uri.getHost() == null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalStateException("节点 URL 必须是 HTTP(S) 地址：" + nodeId);
        }
        String apiKey = node.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("节点未配置 API Key：" + nodeId);
        }
        String signature = nodeUrl + "\n" + apiKey.trim() + "\n" + properties.getNodeMcpEndpoint();
        McpSyncClient existing = clients.get(nodeId);
        if (existing != null && signature.equals(clientSignatures.get(nodeId))) {
            return existing;
        }
        if (existing != null) {
            invalidate(nodeId);
        }

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .header("X-MCP-Token", apiKey.trim());
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder(nodeUrl)
                .endpoint(properties.getNodeMcpEndpoint())
                .requestBuilder(requestBuilder)
                .connectTimeout(Duration.ofSeconds(Math.max(1, properties.getMcpInitializationTimeoutSeconds())))
                .build();
        Duration timeout = Duration.ofSeconds(Math.max(1, properties.getMcpRequestTimeoutSeconds()));
        McpSyncClient client = io.modelcontextprotocol.client.McpClient.sync(transport)
                .requestTimeout(timeout)
                .initializationTimeout(Duration.ofSeconds(
                        Math.max(1, properties.getMcpInitializationTimeoutSeconds())))
                .build();
        try {
            client.initialize();
            clients.put(nodeId, client);
            clientSignatures.put(nodeId, signature);
            return client;
        } catch (RuntimeException e) {
            client.close();
            log.warn("连接节点 MCP 失败 node={}, url={}: {}", nodeId, nodeUrl, describe(e));
            throw new IllegalStateException("连接节点 MCP 失败：node=" + nodeId
                    + ", url=" + nodeUrl + ", " + describe(e), e);
        }
    }

    private Object toValue(Integer nodeId, String toolName, McpSchema.CallToolResult result) {
        StringBuilder text = new StringBuilder();
        for (McpSchema.Content content : result.content()) {
            if (content instanceof McpSchema.TextContent textContent) {
                text.append(textContent.text());
            }
        }
        if (Boolean.TRUE.equals(result.isError())) {
            String error = text.toString();
            String code = "";
            Object structured = result.structuredContent();
            if (structured instanceof Map<?, ?> payload) code = String.valueOf(payload.get("code"));
            else try {
                Object parsed = json.readValue(error, Object.class);
                if (parsed instanceof Map<?, ?> payload) code = String.valueOf(payload.get("code"));
            } catch (Exception ignored) {
            }
            throw new IllegalStateException("节点 MCP 工具执行失败：node=" + nodeId
                    + ", tool=" + toolName + ", " + text);
        }
        if (result.structuredContent() != null) {
            return result.structuredContent();
        }
        try {
            return json.readValue(text.toString(), Object.class);
        } catch (Exception ignored) {
            return text.toString();
        }
    }

    @Override
    @PreDestroy
    public synchronized void close() {
        for (McpSyncClient client : clients.values()) {
            closeQuietly(client);
        }
        clients.clear();
        clientSignatures.clear();
    }

    private synchronized void invalidate(Integer nodeId) {
        McpSyncClient existing = clients.remove(nodeId);
        clientSignatures.remove(nodeId);
        if (existing != null) {
            closeQuietly(existing);
        }
    }

    private static void closeQuietly(McpSyncClient client) {
        try {
            client.close();
        } catch (RuntimeException ignored) {
        }
    }

    private static boolean isClosedTransport(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ClosedChannelException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(Locale.ROOT);
                if (normalized.contains("closed") || normalized.contains("not connected")) {
                    return true;
                }
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String describe(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null || message.isBlank() ? root.getClass().getSimpleName() : message;
    }
}
