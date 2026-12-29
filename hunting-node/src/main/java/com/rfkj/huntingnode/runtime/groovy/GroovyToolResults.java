package com.rfkj.huntingnode.runtime.groovy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.runtime.artifact.ArtifactStore;
import io.modelcontextprotocol.modern.McpSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 把 Groovy 脚本的原始返回值翻译成 MCP {@link McpSchema.CallToolResult}。
 *
 * <p>Spring AI 的 {@code McpToolUtils} 只能把 ToolCallback 的 String 返回值包成 TextContent，
 * 装不下 {@code resource_link}。这里绕开它，按脚本返回的 Map 结构拆成混合内容：</p>
 * <ul>
 *   <li>业务字段（去掉 {@code artifacts} 键）序列化成一段 TextContent JSON；</li>
 *   <li>{@code artifacts} 列表里每个产物描述单独出一条内容：有 {@code uri} 就发 ResourceLink，
 *       只有 {@code data}（base64）才内联成 ImageContent / EmbeddedResource。</li>
 * </ul>
 *
 * <p>服务端 {@code NodeMcpClients.toValue} 会把这些内容重新拼回
 * {@code {...业务字段, artifacts:[...]}}，脚本作者看到的返回结构不变。
 * <b>产物二进制绝不放进业务 JSON</b>：任务结果入库有 16000 字符截断，base64 一旦被截断就不可恢复。</p>
 */
final class GroovyToolResults {

    private static final Logger log = LoggerFactory.getLogger(GroovyToolResults.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 脚本返回值中约定的产物列表键，与服务端重新挂载时使用的键一致。 */
    static final String ARTIFACTS_KEY = "artifacts";

    private GroovyToolResults() {
    }

    /** 与 ToolCallback 的 String 通道共用同一套序列化语义。 */
    static String toJson(Object result, String toolName) {
        if (result == null) return "null";
        if (result instanceof String s) return s;
        try {
            return MAPPER.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("序列化工具返回结果失败: " + toolName, e);
        }
    }

    /**
     * 正常返回：业务 JSON 文本 + 每个产物一条资源内容。
     * 没有产物时退化为单条 TextContent，与改造前完全一致。
     */
    static McpSchema.CallToolResult toCallToolResult(Object rawResult, String toolName) {
        if (rawResult instanceof McpSchema.CallToolResult result) return result;
        List<McpSchema.Content> content = new ArrayList<>();
        Object business = rawResult;
        List<Map<String, Object>> artifacts = extractArtifacts(rawResult);
        if (artifacts != null) {
            business = withoutArtifacts(asMap(rawResult));
            for (Map<String, Object> artifact : artifacts) {
                McpSchema.Content item = toContent(artifact, toolName);
                if (item != null) content.add(item);
            }
        }
        // 文本放在最前：多数客户端按顺序读第一段文本作为工具结果
        content.add(0, McpSchema.TextContent.builder(toJson(business, toolName)).build());
        return McpSchema.CallToolResult.builder()
                .content(content)
                .isError(false)
                .build();
    }

    /** 失败返回：与 McpToolUtils 的异常语义保持一致（isError + 文本原因）。 */
    static McpSchema.CallToolResult errorResult(Throwable error, String toolName) {
        String message = rootMessage(error);
        log.warn("Groovy 工具执行失败: tool={}, msg={}", toolName, message);
        return McpSchema.CallToolResult.builder()
                .content(List.of(McpSchema.TextContent.builder(toolName + " 执行失败: " + message).build()))
                .isError(true)
                .build();
    }

    /** 取出非空的产物描述列表；没有产物或结构不符时返回 null。 */
    private static List<Map<String, Object>> extractArtifacts(Object rawResult) {
        if (!(rawResult instanceof Map<?, ?> map)) return null;
        if (!(map.get(ARTIFACTS_KEY) instanceof List<?> list) || list.isEmpty()) return null;
        List<Map<String, Object>> artifacts = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                artifacts.add(asMap(m));
            } else {
                log.warn("忽略非 Map 的产物描述: {}", item == null ? "null" : item.getClass().getSimpleName());
            }
        }
        return artifacts.isEmpty() ? null : artifacts;
    }

    private static Map<String, Object> withoutArtifacts(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>(source);
        copy.remove(ARTIFACTS_KEY);
        return copy;
    }

    /**
     * 单个产物描述 → MCP 内容。
     * 优先 ResourceLink（引用服务端持久化 URL 或节点本地 URI），其次才是内联 base64。
     */
    private static McpSchema.Content toContent(Map<String, Object> artifact, String toolName) {
        String uri = str(artifact.get("uri"));
        String mimeType = str(artifact.get("mime_type"));
        String fileName = str(artifact.get("file_name"));
        String displayName = str(artifact.get("name"));
        if (uri != null) {
            // ResourceLink 的 name 与 uri 都是必填。name 用脚本传入的展示名，
            // 服务端 describeLink 会把它原样放回描述符的 name 键，脚本作者看到的字段不变；
            // 稳定的内容寻址文件名走 _meta.file_name，供机器侧使用。
            String name = firstNonBlank(displayName, fileName, "artifact");
            McpSchema.ResourceLink.Builder builder = McpSchema.ResourceLink.builder(uri, name);
            String description = str(artifact.get("description"));
            if (description != null) builder.description(description);
            if (mimeType != null) builder.mimeType(mimeType);
            Long size = size(artifact.get("size"));
            if (size != null) builder.size(size);
            Map<String, Object> meta = linkMeta(artifact, fileName);
            if (!meta.isEmpty()) builder.meta(meta);
            return builder.build();
        }
        String data = str(artifact.get("data"));
        if (data == null) {
            log.warn("产物描述既无 uri 也无 data，已跳过: tool={}, keys={}", toolName, artifact.keySet());
            return null;
        }
        String effectiveMime = mimeType == null ? "application/octet-stream" : mimeType;
        if (effectiveMime.startsWith("image/")) {
            return McpSchema.ImageContent.builder(data, effectiveMime).build();
        }
        String blobUri = ArtifactStore.LOCAL_URI_SCHEME + ":///" + (fileName == null ? "inline" : fileName);
        return McpSchema.EmbeddedResource.builder(
                McpSchema.BlobResourceContents.builder(blobUri, data).mimeType(effectiveMime).build()
        ).build();
    }

    /** 透传服务端入库需要的溯源字段，缺失的键不写入。 */
    private static Map<String, Object> linkMeta(Map<String, Object> artifact, String fileName) {
        Map<String, Object> meta = new LinkedHashMap<>();
        putIfPresent(meta, "sha256", artifact.get("sha256"));
        putIfPresent(meta, "file_name", fileName);
        putIfPresent(meta, "node_uri", artifact.get("node_uri"));
        putIfPresent(meta, "purpose", artifact.get("purpose"));
        putIfPresent(meta, "uploaded", artifact.get("uploaded"));
        return meta;
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value == null) return;
        if (value instanceof String s && s.isBlank()) return;
        target.put(key, value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static Long size(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) return candidate;
        }
        return null;
    }

    private static String str(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() != null ? cur.getMessage() : cur.getClass().getSimpleName();
    }
}