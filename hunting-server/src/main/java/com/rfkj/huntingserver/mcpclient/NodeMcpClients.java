package com.rfkj.huntingserver.mcpclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.McpJsonDefaults;
import com.rfkj.huntingcommon.utils.ContentAddressedFiles;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.service.ArtifactService;
import io.modelcontextprotocol.modern.JsonRpc;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.McpTransportRequest;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 节点 MCP 调用门面：账号/渠道解析、参数注入、结果解包与工具清单读取。
 *
 * <p>连接由 {@link McpClient} 统一池化（按 nodeId + 配置签名），本类不再自己维护客户端缓存。
 * 节点使用 2026-07-28 MODERN 无状态协议：每个请求独立携带协议版本与能力声明，没有会话，
 * 普通业务调用由服务端注入账号和渠道后同步执行；MQ 寻人执行段另外接入节点 Tasks 扩展。</p>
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
        return callToolForAccount(null, accountId, toolName, arguments);
    }

    public Object callToolForAccount(Integer expectedNodeId, Integer accountId, String toolName,
                                     Map<String, Object> arguments) {
        Account account = requireAccount(accountId);
        String tool = requireToolName(toolName);
        Channel channel = requireChannel(account);
        Integer nodeId = account.getRelateEdgeNode();
        if (expectedNodeId != null && !expectedNodeId.equals(nodeId)) {
            throw new IllegalStateException("调度后账号绑定的节点发生变更");
        }
        Map<String, Object> args = withAccountArguments(account, channel, arguments);
        McpSyncClient client;
        try {
            client = mcpClient.forNode(nodeId);
        } catch (RuntimeException e) {
            // 连接建立/初始化失败同样属于传输问题：结果未知，允许调度器重试
            throw new NodeTransportException("连接节点 MCP 失败：node=" + nodeId + ", " + describe(e), e);
        }
        return invoke(nodeId, tool, args, client);
    }

    private static final String TASKS_EXTENSION = "io.modelcontextprotocol/tasks";
    private static final Duration TASK_RPC_TIMEOUT = Duration.ofSeconds(10);

    /** Submit only through the node selected for this attempt; never infer task IDs from jobKey. */
    public NodeTask submitTask(Integer nodeId, Integer accountId, String toolName, Map<String, Object> arguments) {
        return submitTask(nodeId, accountId, toolName, arguments, null);
    }

    /** Read-only recovery: never create a task if the original submission is absent. */
    public NodeTask findSubmittedTask(Integer nodeId, String key) {
        var reply = taskRpc(nodeId, "hunting/tasks/find-submission", null, Map.of("submissionKey", key));
        String taskId = reply.path("taskId").asText("");
        if (taskId.isBlank() || taskId.length() > 64) {
            throw new NodeTransportException("节点尚未确认此提交", null);
        }
        return new NodeTask(taskId, null);
    }

    public boolean supportsIdempotentSubmission(Integer nodeId) {
        var capabilities = mcpClient.forNode(nodeId).discover().capabilities();
        return capabilities != null && capabilities.extensions() != null
                && capabilities.extensions().containsKey("io.rfkj.hunting/task-submission");
    }

    public NodeTask submitTask(Integer nodeId, Integer accountId, String toolName,
                               Map<String, Object> arguments, String submissionKey) {
        Account account = requireAccount(accountId);
        if (!nodeId.equals(account.getRelateEdgeNode())) {
            throw new IllegalStateException("调度后账号绑定的节点发生变更");
        }
        String tool = requireToolName(toolName);
        Map<String, Object> args = withAccountArguments(account, requireChannel(account), arguments);
        var reply = taskRpc(nodeId, "tools/call", tool, Map.of("name", tool, "arguments", args), submissionKey);
        if ("task".equals(reply.path("resultType").asText())) {
            String taskId = reply.path("taskId").asText("");
            if (taskId.isBlank() || taskId.length() > 64) {
                throw new NodeTransportException("节点未返回可持久化的 MCP taskId", null);
            }
            return new NodeTask(taskId, null);
        }
        // A node may be configured to run this tool synchronously. A complete reply proves
        // the call returned, but there was no remotely cancellable ID while it was executing.
        return new NodeTask(null, toolResult(nodeId, tool, reply));
    }

    public record NodeTask(String id, Object immediateResult) { }
    public record NodeTaskStatus(String status, String message, JsonNode result, Boolean executing) {
        public boolean terminal() {
            // Older nodes publish a deadline failure before worker exit. Do not interpret
            // that particular outcome as stopped without the optional execution marker.
            if (Boolean.TRUE.equals(executing) || (executing == null && "failed".equals(status)
                    && message != null && message.startsWith("Task execution deadline exceeded"))) {
                return false;
            }
            return "completed".equals(status) || "cancelled".equals(status) || "failed".equals(status);
        }
    }

    public NodeTaskStatus getTask(Integer nodeId, String taskId) {
        var result = taskRpc(nodeId, "tasks/get", taskId, Map.of("taskId", taskId));
        if (!taskId.equals(result.path("taskId").asText()) || !result.path("status").isTextual()) {
            throw new NodeTransportException("节点返回的 MCP 任务身份或状态无效", null);
        }
        JsonNode executing = result.path("_meta").path("hunting/executing");
        return new NodeTaskStatus(result.path("status").asText(), result.path("statusMessage").asText(null),
                result.path("result"), executing.isBoolean() ? executing.booleanValue() : null);
    }

    public void cancelTask(Integer nodeId, String taskId) {
        taskRpc(nodeId, "tasks/cancel", taskId, Map.of("taskId", taskId));
    }

    public Object toolResult(Integer nodeId, String toolName, JsonNode result) {
        if (!result.isObject() || (!result.has("content") && !result.has("structuredContent"))) {
            throw new IllegalStateException("节点返回了不支持的工具结果，工具可能需要交互输入");
        }
        return toValue(nodeId, toolName, McpJsonDefaults.getMapper()
                .convertValue(json.convertValue(result, Map.class), McpSchema.CallToolResult.class));
    }

    private JsonNode taskRpc(Integer nodeId, String method, String name, Map<String, Object> params) {
        return taskRpc(nodeId, method, name, params, null);
    }

    private JsonNode taskRpc(Integer nodeId, String method, String name, Map<String, Object> params, String submissionKey) {
        String version = McpSchema.LATEST_PROTOCOL_VERSION;
        String id = UUID.randomUUID().toString();
        Map<String, Object> body = new LinkedHashMap<>(params);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(McpSchema.MetaKeys.PROTOCOL_VERSION, version);
        meta.put(McpSchema.MetaKeys.CLIENT_CAPABILITIES, Map.of("extensions", Map.of(TASKS_EXTENSION, Map.of())));
        if (submissionKey != null) meta.put("hunting/submissionKey", submissionKey);
        body.put("_meta", meta);
        var builder = McpTransportRequest.builder(new JsonRpc.JSONRPCRequest(method, id, body), version)
                .roundTimeout(TASK_RPC_TIMEOUT);
        if (name != null) builder.name(name);
        var request = builder.build();
        JsonRpc.JSONRPCResponse response;
        try {
            response = mcpClient.transportForNode(nodeId).exchange(request)
                    .ofType(JsonRpc.JSONRPCResponse.class).blockFirst(TASK_RPC_TIMEOUT);
        } catch (RuntimeException e) {
            throw new NodeTransportException("节点 MCP Tasks 传输失败：" + method, e);
        }
        if (response == null || !id.equals(response.id())) {
            throw new NodeTransportException("节点 MCP Tasks 响应缺失或无法关联：" + method, null);
        }
        if (response.error() != null) {
            throw new McpException(response.error());
        }
        return json.valueToTree(response.result());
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
        return callTool(nodeId, toolName, Map.of("msg", "节点健康检查"));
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
            List<McpSchema.Tool> tools = new ArrayList<>(client.listTools().list().tools());
            touch(nodeId);
            return tools;
        } catch (RuntimeException e) {
            throw nodeReadFailure("读取节点工具", nodeId, e);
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
            return new ArrayList<>(client.resources().list().resources());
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
            return new ArrayList<>(client.resourceTemplates().list().resourceTemplates());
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
            return client.resource(uri.trim()).read();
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
            return new ArrayList<>(client.prompts().list().prompts());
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
        Map<String, String> promptArguments = new LinkedHashMap<>();
        if (arguments != null) {
            for (Map.Entry<String, Object> entry : arguments.entrySet()) {
                if(entry.getValue() != null && entry.getKey() != null) {
                    promptArguments.put(entry.getKey(), entry.getValue().toString());
                }
            }
        }
        try {
            return client.prompt(name.trim()).arguments(promptArguments).get();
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
            result = client.tool(toolName).arguments(args).call();
        } catch (McpException e) {
            // 节点已给出 JSON-RPC 错误响应：结果已知，不按传输失败重试
            log.warn("调用节点 MCP 工具被拒绝 node={}, tool={}: {}", nodeId, toolName, describe(e));
            throw new IllegalStateException("节点 MCP 工具执行失败：node=" + nodeId
                    + ", tool=" + toolName + ", " + describe(e), e);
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
        McpSchema.ServerCapabilities capabilities = client.discover().capabilities();
        return capabilities != null && capabilities.resources() != null;
    }

    private static boolean supportsPrompts(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.discover().capabilities();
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