package com.rfkj.huntingserver.mcpclient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.service.ArtifactService;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.channels.ClosedChannelException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 节点 MCP 调用门面：账号/渠道解析、参数注入、结果解包与工具清单读取。
 *
 * <p>连接由 {@link McpClient} 统一池化（按 nodeId + 配置签名），本类不再自己维护客户端缓存。
 * 节点当前暴露的是「同步工具」：一次 tools/call 直接返回业务结果，没有作业提交/轮询接口，
 * 因此业务调用一律走 {@link #callToolForAccount}，由服务端注入账号与渠道后同步执行。</p>
 *
 * <p>节点级工具（目前只有 {@value #HEALTH_TOOL}）不需要账号，可用 {@link #callTool} 直接调用。</p>
 */
@Component
public class NodeMcpClients implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(NodeMcpClients.class);

    /** 节点内置健康检查工具名，与 node CoreToolService 的 @Tool(name=...) 一致。 */
    public static final String HEALTH_TOOL = "health-check";

    /** 允许不绑定账号直接调用的节点级工具。 */
    private static final Set<String> NODE_LEVEL_TOOLS = Set.of(HEALTH_TOOL);

    private final EdgeNodeRepo nodes;
    private final AccountRepo accounts;
    private final ChannelRepo channels;
    private final McpClient mcpClient;
    /** 内联二进制产物归集到服务端存储，避免 base64 直接进任务结果被截断毁掉。 */
    private final ArtifactService artifactService;
    private final ObjectMapper json = new ObjectMapper();

    public NodeMcpClients(EdgeNodeRepo nodes,
                          AccountRepo accounts,
                          ChannelRepo channels,
                          McpClient mcpClient,
                          ArtifactService artifactService) {
        this.nodes = nodes;
        this.accounts = accounts;
        this.channels = channels;
        this.mcpClient = mcpClient;
        this.artifactService = artifactService;
    }

    /**
     * 以账号为单位同步调用节点工具：按账号记录定位绑定节点与渠道，注入工具契约要求的
     * {@code account}（手机号）与 {@code channel}（渠道首页地址），再执行 tools/call。
     *
     * <p>账号与渠道由服务端按账号记录强制注入，调用方传入的同名参数会被覆盖，
     * 避免越权使用其它账号的登录态。节点侧浏览器会话由工具脚本自己通过
     * {@code browserManage.with(account, channel)} 管理，服务端不再打开/关闭会话。</p>
     *
     * @throws NodeTransportException 连接/传输失败，节点是否已执行未知
     * @throws IllegalStateException  工具明确返回错误，结果已知
     */
    public Object callToolForAccount(Integer accountId, String toolName, Map<String, Object> arguments) {
        Account account = requireAccount(accountId);
        String tool = requireToolName(toolName);
        Channel channel = requireChannel(account);
        Integer nodeId = account.getRelateEdgeNode();
        Map<String, Object> args = withAccountArguments(account, channel, arguments);
        McpSyncClient client;
        try {
            client = mcpClient.getClient(account.getAccountNumber().trim(), channel.getChannelUrl().trim());
        } catch (RuntimeException e) {
            // 连接建立/初始化失败同样属于传输问题：结果未知，允许调度器重试
            throw new NodeTransportException("连接节点 MCP 失败：node=" + nodeId + ", " + describe(e), e);
        }
        return invoke(nodeId, tool, args, client);
    }

    /**
     * 调用节点级工具（不绑定账号）。业务工具必须走 {@link #callToolForAccount}，
     * 否则节点拿不到账号与渠道，无法定位浏览器 Profile。
     */
    public Object callTool(Integer nodeId, String toolName, Map<String, Object> arguments) {
        String tool = requireToolName(toolName);
        if (!NODE_LEVEL_TOOLS.contains(tool)) {
            throw new IllegalArgumentException("业务工具必须绑定账号：请使用 callToolForAccount，节点级工具只有 "
                    + NODE_LEVEL_TOOLS);
        }
        return invoke(nodeId, tool, arguments == null ? Map.of() : arguments, mcpClient.forNode(nodeId));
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

    /** 节点健康检查：返回 true 表示节点 MCP 可用。 */
    public boolean isHealthy(Integer nodeId) {
        try {
            callTool(nodeId, HEALTH_TOOL);
            return true;
        } catch (RuntimeException e) {
            log.warn("节点健康检查失败 node={}: {}", nodeId, describe(e));
            return false;
        }
    }

    public List<McpSchema.Tool> listToolDefinitions(Integer nodeId) {
        McpSyncClient client = mcpClient.forNode(nodeId);
        try {
            List<McpSchema.Tool> tools = new ArrayList<>(client.listTools().tools());
            touch(nodeId);
            return tools;
        } catch (RuntimeException first) {
            mcpClient.invalidate(nodeId);
            if (!isClosedTransport(first)) {
                log.warn("读取节点工具失败 node={}: {}", nodeId, describe(first));
                throw new NodeTransportException("读取节点工具失败：node=" + nodeId + ", " + describe(first), first);
            }
            // 复用的 MCP 会话可能被节点重启/空闲回收关闭；丢弃后重连一次再读取
            log.warn("读取节点工具时 MCP 传输已关闭，重连后重试 node={}", nodeId);
            McpSyncClient reconnected = mcpClient.forNode(nodeId);
            try {
                List<McpSchema.Tool> tools = new ArrayList<>(reconnected.listTools().tools());
                touch(nodeId);
                return tools;
            } catch (RuntimeException second) {
                mcpClient.invalidate(nodeId);
                log.warn("重连后读取节点工具仍失败 node={}: {}", nodeId, describe(second));
                throw new NodeTransportException("读取节点工具失败（已重连一次）：node=" + nodeId
                        + ", " + describe(second), second);
            }
        }
    }

    public List<String> listTools(Integer nodeId) {
        return listToolDefinitions(nodeId).stream().map(McpSchema.Tool::name).toList();
    }

    /** 读取节点 MCP Server 暴露的 resources。节点未声明 resources 能力时返回空列表。 */
    public List<McpSchema.Resource> listResources(Integer nodeId) {
        McpSyncClient client = mcpClient.forNode(nodeId);
        if (!supportsResources(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listResources().resources());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源", nodeId, e);
        }
    }

    public List<McpSchema.ResourceTemplate> listResourceTemplates(Integer nodeId) {
        McpSyncClient client = mcpClient.forNode(nodeId);
        if (!supportsResources(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listResourceTemplates().resourceTemplates());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源模板", nodeId, e);
        }
    }

    public McpSchema.ReadResourceResult readResource(Integer nodeId, String uri) {
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException("MCP 资源 URI 不能为空");
        }
        McpSyncClient client = mcpClient.forNode(nodeId);
        if (!supportsResources(client)) {
            throw new IllegalStateException("节点未声明 MCP resources 能力：node=" + nodeId);
        }
        try {
            return client.readResource(new McpSchema.ReadResourceRequest(uri.trim()));
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 资源内容", nodeId, e);
        }
    }

    /** 读取节点 MCP Server 暴露的 prompts。节点未声明 prompts 能力时返回空列表。 */
    public List<McpSchema.Prompt> listPrompts(Integer nodeId) {
        McpSyncClient client = mcpClient.forNode(nodeId);
        if (!supportsPrompts(client)) {
            return List.of();
        }
        try {
            return new ArrayList<>(client.listPrompts().prompts());
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点 MCP 提示词", nodeId, e);
        }
    }

    public McpSchema.GetPromptResult getPrompt(Integer nodeId, String name, Map<String, Object> arguments) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("MCP 提示词名称不能为空");
        }
        McpSyncClient client = mcpClient.forNode(nodeId);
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

    /** 供脚本选择的节点列表，不包含 API Key。 */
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

    /** 丢弃节点客户端，下次调用重新初始化（节点重启/连接失效后使用）。 */
    public boolean invalidate(Integer nodeId) {
        return mcpClient.invalidate(nodeId);
    }

    private Object invoke(Integer nodeId, String toolName, Map<String, Object> args, McpSyncClient client) {
        McpSchema.CallToolResult result;
        try {
            result = client.callTool(new McpSchema.CallToolRequest(toolName, args));
        } catch (RuntimeException e) {
            // 传输层失败：结果未知，丢弃缓存交由调用方决定是否重试
            mcpClient.invalidate(nodeId);
            log.warn("调用节点 MCP 工具失败 node={}, tool={}: {}", nodeId, toolName, describe(e));
            throw new NodeTransportException("调用节点 MCP 工具失败：node=" + nodeId
                    + ", tool=" + toolName + ", " + describe(e), e);
        }
        // 节点给出了响应即视为在线，工具自身报错（isError）不影响活跃时间
        touch(nodeId);
        return toValue(nodeId, toolName, result);
    }

    /** 回写节点最后活跃时间；失败只记日志，不影响本次工具调用的结果。 */
    private void touch(Integer nodeId) {
        try {
            nodes.touchLastActive(nodeId, new Date());
        } catch (RuntimeException e) {
            log.warn("更新节点最后活跃时间失败 node={}: {}", nodeId, describe(e));
        }
    }

    private Account requireAccount(Integer accountId) {
        if (accountId == null) {
            throw new IllegalArgumentException("accountId 不能为空");
        }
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

    private Channel requireChannel(Account account) {
        if (account.getRelateChannel() == null) {
            throw new IllegalStateException("账号未绑定渠道：" + account.getId());
        }
        Channel channel = channels.findById(account.getRelateChannel())
                .orElseThrow(() -> new IllegalStateException("账号关联渠道不存在：" + account.getRelateChannel()));
        if (channel.getChannelUrl() == null || channel.getChannelUrl().isBlank()) {
            throw new IllegalStateException("渠道未配置渠道 URL：" + channel.getId());
        }
        return channel;
    }

    /** 注入节点工具契约要求的 account / channel，服务端取值优先于调用方传入值。 */
    private Map<String, Object> withAccountArguments(Account account, Channel channel, Map<String, Object> arguments) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (arguments != null) {
            args.putAll(arguments);
        }
        args.put("account", account.getAccountNumber().trim());
        args.put("channel", channel.getChannelUrl().trim());
        return args;
    }

    private static String requireToolName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName 不能为空");
        }
        return toolName.trim();
    }

    private static boolean supportsResources(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.getServerCapabilities();
        return capabilities != null && capabilities.resources() != null;
    }

    private static boolean supportsPrompts(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.getServerCapabilities();
        return capabilities != null && capabilities.prompts() != null;
    }

    private NodeTransportException nodeReadFailure(String action, Integer nodeId, RuntimeException cause) {
        mcpClient.invalidate(nodeId);
        log.warn("{}失败 node={}: {}", action, nodeId, describe(cause));
        return new NodeTransportException(action + "失败：node=" + nodeId + ", " + describe(cause), cause);
    }

    /**
     * 解包 tools/call 结果：优先 structuredContent，否则把文本内容按 JSON 解析，
     * 解析不了就返回原始文本。工具明确报错（isError）时抛 IllegalStateException。
     *
     * <p>非文本内容不再被丢弃：{@code resource_link} 转成产物引用描述符，
     * {@code image} / {@code embedded_resource} 里的内联二进制先归集到服务端产物存储再转成 URL。
     * 这样任务结果里只留引用，base64 不会进 Lob 字段被 16000 字符上限截断毁掉。</p>
     */
    private Object toValue(Integer nodeId, String toolName, McpSchema.CallToolResult result) {
        StringBuilder text = new StringBuilder();
        List<Map<String, Object>> artifacts = new ArrayList<>();
        for (McpSchema.Content content : result.content()) {
            if (content instanceof McpSchema.TextContent textContent) {
                text.append(textContent.text());
            } else if (content instanceof McpSchema.ResourceLink link) {
                artifacts.add(describeLink(link));
            } else if (content instanceof McpSchema.ImageContent image) {
                artifacts.add(ingestBinary(nodeId, toolName, image.data(), image.mimeType(), null, "image"));
            } else if (content instanceof McpSchema.EmbeddedResource embedded) {
                artifacts.add(describeEmbedded(nodeId, toolName, embedded));
            }
        }
        if (Boolean.TRUE.equals(result.isError())) {
            throw new IllegalStateException("节点 MCP 工具执行失败：node=" + nodeId
                    + ", tool=" + toolName + ", " + text);
        }
        Object value = result.structuredContent() != null
                ? result.structuredContent()
                : parseText(text.toString());
        if (artifacts.isEmpty()) {
            return value;
        }
        return attachArtifacts(value, artifacts);
    }

    private Object parseText(String text) {
        try {
            return json.readValue(text, Object.class);
        } catch (Exception ignored) {
            return text;
        }
    }

    /** 把产物引用挂到业务结果上：Map 直接加 artifacts 键，非 Map 包一层 result 保留原值。 */
    @SuppressWarnings("unchecked")
    private static Object attachArtifacts(Object value, List<Map<String, Object>> artifacts) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            merged.putAll((Map<String, Object>) map);
        } else {
            merged.put("result", value);
        }
        merged.put("artifacts", artifacts);
        return merged;
    }

    /** resource_link 只携带引用，原样转成描述符；节点放在 _meta 里的补充信息一并透出。 */
    private static Map<String, Object> describeLink(McpSchema.ResourceLink link) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "resource_link");
        item.put("uri", link.uri());
        item.put("name", link.name());
        if (link.title() != null) {
            item.put("title", link.title());
        }
        if (link.description() != null) {
            item.put("description", link.description());
        }
        if (link.mimeType() != null) {
            item.put("mime_type", link.mimeType());
        }
        if (link.size() != null) {
            item.put("size", link.size());
        }
        if (link.meta() != null) {
            for (String key : List.of("sha256", "file_name", "node_uri", "purpose", "uploaded")) {
                Object extra = link.meta().get(key);
                if (extra != null) {
                    item.put(key, extra);
                }
            }
        }
        return item;
    }

    private Map<String, Object> describeEmbedded(Integer nodeId, String toolName, McpSchema.EmbeddedResource embedded) {
        McpSchema.ResourceContents contents = embedded.resource();
        if (contents instanceof McpSchema.BlobResourceContents blob) {
            return ingestBinary(nodeId, toolName, blob.blob(), blob.mimeType(), blob.uri(), "blob");
        }
        if (contents instanceof McpSchema.TextResourceContents textContents) {
            String mimeType = textContents.mimeType() == null ? "text/plain" : textContents.mimeType();
            byte[] bytes = textContents.text().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String base64 = Base64.getEncoder().encodeToString(bytes);
            return ingestBinary(nodeId, toolName, base64, mimeType, textContents.uri(), "text");
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "embedded_resource");
        item.put("ingest_failed", true);
        item.put("reason", "未知的资源内容类型");
        return item;
    }

    /**
     * 内联二进制归集：解码 base64 后按 MIME（或 uri 扩展名）落盘，返回可访问 URL。
     * 归集失败时只保留元数据并标记原因，绝不把 base64 原文塞进结果——那正是会被截断毁掉的东西。
     */
    private Map<String, Object> ingestBinary(Integer nodeId, String toolName, String base64,
                                             String mimeType, String uriHint, String type) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", type);
        if (mimeType != null) {
            item.put("mime_type", mimeType);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(stripDataUriPrefix(base64));
        } catch (RuntimeException e) {
            log.warn("内联产物 base64 解码失败 node={}, tool={}: {}", nodeId, toolName, e.getMessage());
            item.put("ingest_failed", true);
            item.put("reason", "base64 解码失败");
            return item;
        }
        item.put("size", bytes.length);
        String extension = ContentAddressedFiles.extensionForMime(mimeType);
        if (extension.isEmpty()) {
            extension = extensionFromUri(uriHint);
        }
        if (extension.isEmpty()) {
            log.warn("内联产物无法确定扩展名，仅保留元数据 node={}, tool={}, mime={}", nodeId, toolName, mimeType);
            item.put("ingest_failed", true);
            item.put("reason", "无法确定产物扩展名");
            return item;
        }
        try {
            ArtifactService.StoredArtifact stored = artifactService.storeBytes(bytes, extension, null);
            item.put("uri", stored.url());
            item.put("file_name", stored.fileName());
            item.put("sha256", stored.sha256());
            item.put("mime_type", stored.contentType());
            item.put("size", stored.size());
        } catch (RuntimeException e) {
            log.warn("内联产物归集失败 node={}, tool={}: {}", nodeId, toolName, e.getMessage());
            item.put("ingest_failed", true);
            item.put("reason", e.getMessage());
        }
        return item;
    }

    /** 兼容个别客户端把 data URI 整串塞进 data 字段的情况。 */
    private static String stripDataUriPrefix(String base64) {
        String raw = base64 == null ? "" : base64.trim();
        if (raw.startsWith("data:")) {
            int comma = raw.indexOf(',');
            if (comma >= 0) {
                return raw.substring(comma + 1);
            }
        }
        return raw;
    }

    private static String extensionFromUri(String uri) {
        if (uri == null || uri.isBlank()) {
            return "";
        }
        String path = uri.split("[?#]")[0];
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return "";
        }
        String candidate = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        try {
            return ContentAddressedFiles.normalizeExtension(candidate);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    @Override
    @PreDestroy
    public void close() {
        mcpClient.destroyAll();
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