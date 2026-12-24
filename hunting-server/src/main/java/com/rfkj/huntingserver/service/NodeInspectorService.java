package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import com.rfkj.huntingserver.web.ApiException;
import io.modelcontextprotocol.modern.McpSchema;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** 单次、无重试的 MODERN MCP 调试请求，不进入业务客户端或调度链路。 */
@Service
public class NodeInspectorService {
    static final int MAX_REQUEST_BYTES = 256 * 1024;
    static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final Set<String> METHODS = Set.of("server/discover", "tools/list", "tools/call",
            "resources/list", "resources/templates/list", "resources/read", "prompts/list", "prompts/get",
            "tasks/get", "tasks/update", "tasks/cancel");
    private static final Set<String> INPUT_FIELDS = Set.of("method", "params", "capabilities");
    private final EdgeNodeRepo nodes;
    private final GroovySchedulerProperties properties;
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final HttpClient client;

    public NodeInspectorService(EdgeNodeRepo nodes, GroovySchedulerProperties properties) {
        this.nodes = nodes;
        this.properties = properties;
        this.client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(Math.clamp(properties.getMcpInitializationTimeoutSeconds(), 1, 120)))
                .build();
    }

    @jakarta.annotation.PreDestroy
    public void close() {
        client.close();
    }

    public record InspectorResult(Map<String, Object> request, Map<String, Object> response,
                                  int status, long durationMs) { }

    public InspectorResult request(Integer nodeId, Map<String, Object> input) {
        if (input == null || !INPUT_FIELDS.containsAll(input.keySet())) {
            throw ApiException.badRequest("请求只允许 method、params、capabilities");
        }
        if (!(input.get("method") instanceof String method) || !METHODS.contains(method)) {
            throw ApiException.badRequest("不支持的 Inspector method");
        }
        Map<String, Object> params = object(input, "params");
        Map<String, Object> capabilities = object(input, "capabilities");
        String nameKey = switch (method) {
            case "tools/call", "prompts/get" -> "name";
            case "resources/read" -> "uri";
            case "tasks/get", "tasks/update", "tasks/cancel" -> "taskId";
            default -> null;
        };
        String name = null;
        if (nameKey != null) {
            if (!(params.get(nameKey) instanceof String value) || value.isBlank()) {
                throw ApiException.badRequest("params." + nameKey + " 必须是非空字符串");
            }
            name = value;
        }
        Map<String, Object> meta = object(params, "_meta");
        meta.put(McpSchema.MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION);
        meta.put(McpSchema.MetaKeys.CLIENT_CAPABILITIES, capabilities);
        params.put("_meta", meta);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", UUID.randomUUID().toString());
        envelope.put("method", method);
        envelope.put("params", params);
        byte[] bytes;
        try {
            bytes = json.writeValueAsBytes(envelope);
        } catch (IOException | IllegalArgumentException e) {
            throw ApiException.badRequest("Inspector 请求无法序列化");
        }
        if (bytes.length > MAX_REQUEST_BYTES) {
            throw new ApiException(413, "Inspector 请求超过 256 KiB");
        }
        if (nodeId == null || nodeId <= 0) {
            throw ApiException.badRequest("nodeId 必须是正整数");
        }
        EdgeNode node = nodes.findById(nodeId).orElseThrow(() -> ApiException.notFound("节点不存在"));
        URI endpoint = endpoint(node);
        String token = node.getApiKey();
        if (token == null || token.isBlank()) {
            throw ApiException.badRequest("节点未配置 API Key");
        }
        int timeout = Math.clamp(properties.getMcpRequestTimeoutSeconds(), 1, 120);
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .header("Mcp-Method", method).header("MCP-Protocol-Version", McpSchema.LATEST_PROTOCOL_VERSION)
                    .header("X-MCP-Token", token).POST(HttpRequest.BodyPublishers.ofByteArray(bytes));
            if (name != null) {
                builder.header("Mcp-Name", headerValue(name));
            }
            request = builder.build();
        } catch (IllegalArgumentException e) {
            // 不传播底层异常，避免配置中的密钥或 URL 出现在 API 错误中。
            throw ApiException.badRequest("节点 MCP 请求配置无效");
        }
        long start = System.nanoTime();
        AtomicReference<InputStream> body = new AtomicReference<>();
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        var future = executor.submit(() -> {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                body.set(stream);
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                byte[] responseBytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (responseBytes.length > MAX_RESPONSE_BYTES) {
                    throw ApiException.badGateway("节点 MCP 响应超过 8 MiB");
                }
                Map<String, Object> rpc;
                try {
                    rpc = json.readValue(responseBytes, new TypeReference<LinkedHashMap<String, Object>>() { });
                } catch (IOException e) {
                    throw ApiException.badGateway("节点 MCP 响应不是合法 JSON 对象");
                }
                if (rpc == null) {
                    throw ApiException.badGateway("节点 MCP 响应不是合法 JSON 对象");
                }
                return new InspectorResult(envelope, rpc, response.statusCode(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            }
        });
        try {
            // HttpRequest.timeout 不覆盖 ofInputStream 的后续读取；总期限同时限制响应体停滞。
            return future.get(timeout, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new ApiException(504, "节点 MCP 请求超时（未重试，节点可能已执行）");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.badGateway("节点 MCP 请求被中断（未重试）");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ApiException api) {
                throw api;
            }
            if (e.getCause() instanceof java.net.http.HttpTimeoutException) {
                throw new ApiException(504, "节点 MCP 请求超时（未重试，节点可能已执行）");
            }
            throw ApiException.badGateway("节点 MCP 连接或读取失败（未重试，节点可能已执行）");
        } finally {
            future.cancel(true);
            InputStream stream = body.get();
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // 不记录响应或传输异常，避免意外泄露节点密钥。
                }
            }
            executor.shutdownNow();
        }
    }

    private static Map<String, Object> object(Map<String, Object> source, String key) {
        if (!source.containsKey(key)) {
            return new LinkedHashMap<>();
        }
        if (!(source.get(key) instanceof Map<?, ?> value)) {
            throw ApiException.badRequest(key + " 必须是 JSON 对象");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        value.forEach((k, v) -> {
            if (!(k instanceof String text)) {
                throw ApiException.badRequest(key + " 必须是 JSON 对象");
            }
            result.put(text, v);
        });
        return result;
    }

    private URI endpoint(EdgeNode node) {
        try {
            String base = node.getNodeUrl().trim();
            URI uri = URI.create(base);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
            String path = properties.getNodeMcpEndpoint();
            path = path == null || path.isBlank() ? "/mcp" : path.trim();
            if (!path.startsWith("/")) {
                path = "/" + path;
            }
            URI target = URI.create((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path);
            if (!uri.getRawAuthority().equals(target.getRawAuthority()) || target.getRawQuery() != null
                    || target.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
            return target;
        } catch (IllegalArgumentException | NullPointerException e) {
            throw ApiException.badRequest("节点 MCP 地址配置无效");
        }
    }

    /** MODERN 路由头：不可直接表达的值按协议以 UTF-8 Base64 包装。 */
    private static String headerValue(String value) {
        boolean plain = value.equals(value.strip())
                && !(value.startsWith("=?base64?") && value.endsWith("?="))
                && value.chars().allMatch(c -> (c >= 0x20 && c <= 0x7e) || c == '\t');
        return plain ? value : "=?base64?" + Base64.getEncoder()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "?=";
    }
}
