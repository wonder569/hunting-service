package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.ctxprovider.DynamicMcpToolPublisher;
import com.rfkj.huntingnode.ctxprovider.DynamicToolDefinition;
import com.rfkj.huntingnode.ctxprovider.ScriptCompiler;
import com.rfkj.huntingnode.ctxprovider.ScriptPolicy;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.Script;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数据库 Groovy 工具管理器。
 *
 * <p>节点启动完成后从中心服务拉取一次全部启用脚本，之后由 Webhook 做增量更新。
 * 拉取失败不会阻止节点启动，服务恢复后仍可通过服务端全量同步或 Webhook 更新。</p>
 */
@Component
public class DataBaseToolsManage {

    private static final Logger log = LoggerFactory.getLogger(DataBaseToolsManage.class);
    private static final Pattern IMPORT_PATTERN = Pattern.compile(
            "(?m)^\\s*import\\s+(?!static\\s+)([\\w.$]+)(?:\\s+as\\s+\\w+)?\\s*;?\\s*$");

    private final DynamicMcpToolPublisher publisher;
    private final ScriptCompiler compiler;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;
    private final boolean pullEnabled;
    private final URI pullUri;
    private final String token;
    private final int readTimeoutMs;

    /** 数据库脚本 id -> 实际 MCP 工具名。 */
    private final Map<Integer, String> namesById = new LinkedHashMap<>();
    private final Map<String, Integer> idsByName = new LinkedHashMap<>();

    public DataBaseToolsManage(DynamicMcpToolPublisher publisher,
                               ScriptCompiler compiler,
                               ObjectMapper mapper,
                               @Value("${hunting.tools.source.enabled:true}") boolean pullEnabled,
                               @Value("${hunting.tools.source.url:http://127.0.0.1:18080/internal/groovy-tools}") String pullUrl,
                               @Value("${hunting.tools.source.token:${GROOVY_TOOLS_WEBHOOK_TOKEN:12345678}}") String token,
                               @Value("${hunting.tools.source.connect-timeout-ms:2000}") int connectTimeoutMs,
                               @Value("${hunting.tools.source.read-timeout-ms:5000}") int readTimeoutMs) {
        this.publisher = publisher;
        this.compiler = compiler;
        this.mapper = mapper;
        this.pullEnabled = pullEnabled;
        this.pullUri = URI.create(pullUrl);
        this.token = token == null ? "" : token;
        this.readTimeoutMs = Math.max(200, readTimeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(200, connectTimeoutMs)))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void pullOnStartup() {
        if (!pullEnabled) {
            log.info("启动拉取 Groovy 工具已禁用");
            return;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(pullUri)
                    .timeout(Duration.ofMillis(readTimeoutMs))
                    .header("Accept", "application/json")
                    .header("X-Webhook-Token", token)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + response.statusCode() + ": " + limit(response.body(), 300));
            }
            PullResponse payload = mapper.readValue(response.body(), PullResponse.class);
            sync(payload == null || payload.scripts() == null ? List.of() : payload.scripts());
            log.info("启动拉取 Groovy 工具完成: source={}, scripts={}, tools={}",
                    pullUri, payload == null || payload.scripts() == null ? 0 : payload.scripts().size(), toolNames().size());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("启动拉取 Groovy 工具被中断: source={}", pullUri);
        } catch (Exception e) {
            log.warn("启动拉取 Groovy 工具失败，不阻止节点启动: source={}, reason={}", pullUri, message(e));
        }
    }

    /** 用服务端快照对账；快照中不存在的数据库工具会被卸载。 */
    public synchronized void sync(List<ToolScript> scripts) {
        Set<Integer> receivedIds = new LinkedHashSet<>();
        for (ToolScript script : scripts == null ? List.<ToolScript>of() : scripts) {
            if (script == null || script.id() == null) {
                log.warn("忽略 id 为空的 Groovy 工具配置");
                continue;
            }
            receivedIds.add(script.id());
            try {
                upsertInternal(script);
            } catch (RuntimeException e) {
                log.warn("加载 Groovy 工具失败: id={}, title={}, reason={}",
                        script.id(), script.title(), message(e), e);
            }
        }

        List<Integer> removedIds = namesById.keySet().stream()
                .filter(id -> !receivedIds.contains(id))
                .toList();
        removedIds.forEach(this::removeInternal);
    }

    public synchronized void upsert(ToolScript script) {
        if (script == null || script.id() == null) {
            throw new IllegalArgumentException("Groovy 工具 id 不能为空");
        }
        upsertInternal(script);
    }

    public synchronized void remove(Integer id) {
        if (id != null) {
            removeInternal(id);
        }
    }

    public synchronized List<String> toolNames() {
        return new ArrayList<>(idsByName.keySet());
    }

    private void upsertInternal(ToolScript script) {
        DynamicToolDefinition definition = toDefinition(script);
        String newName = definition.name();
        Integer owner = idsByName.get(newName);
        if (owner != null && !owner.equals(script.id())) {
            throw new IllegalArgumentException("MCP 工具名重复: " + newName + "，脚本 id=" + owner + " 与 " + script.id());
        }

        String oldName = namesById.get(script.id());
        publisher.register(definition);
        if (oldName != null && !oldName.equals(newName)) {
            publisher.unregister(oldName);
            idsByName.remove(oldName);
        }
        namesById.put(script.id(), newName);
        idsByName.put(newName, script.id());
        log.info("Groovy 工具已加载: id={}, name={}, version={}", script.id(), newName, script.version());
    }

    private void removeInternal(Integer id) {
        String name = namesById.remove(id);
        if (name == null) {
            return;
        }
        idsByName.remove(name);
        publisher.unregister(name);
        log.info("Groovy 工具已卸载: id={}, name={}", id, name);
    }

    private DynamicToolDefinition toDefinition(ToolScript source) {
        String content = source.scriptContent();
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Groovy 脚本正文不能为空");
        }

        ScriptPolicy policy = new ScriptPolicy(0, importsOf(content), true, 1024 * 1024);
        Map<?, ?> metadata = evaluateMetadata(content, policy);
        String name = text(metadata.get("name"));
        if (name.isBlank()) {
            name = text(source.title());
        }
        String description = text(metadata.get("description"));
        if (description.isBlank()) {
            description = text(source.description());
        }
        Map<String, Object> inputSchema = stringKeyMap(metadata.get("inputSchema"));
        if (!(metadata.get("handler") instanceof Closure<?>)) {
            throw new IllegalArgumentException("Groovy 工具必须返回包含 handler Closure 的 Map");
        }
        return new DynamicToolDefinition(name, description, inputSchema, content, policy, source.version());
    }

    private Map<?, ?> evaluateMetadata(String content, ScriptPolicy policy) {
        try {
            Class<? extends Script> scriptClass = compiler.compile(content, policy);
            Script instance = scriptClass.getDeclaredConstructor().newInstance();
            Binding binding = new Binding();
            binding.setVariable("args", Map.of());
            binding.setVariable("log", log);
            instance.setBinding(binding);
            Object result = instance.run();
            if (!(result instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Groovy 工具必须返回元数据 Map");
            }
            return map;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("实例化 Groovy 工具失败", e);
        }
    }

    private static List<String> importsOf(String script) {
        LinkedHashSet<String> imports = new LinkedHashSet<>();
        Matcher matcher = IMPORT_PATTERN.matcher(script);
        while (matcher.find()) {
            imports.add(matcher.group(1));
        }
        return List.copyOf(imports);
    }

    private static Map<String, Object> stringKeyMap(Object value) {
        if (!(value instanceof Map<?, ?> source)) {
            return Map.of("type", "object", "properties", Map.of());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, item) -> result.put(String.valueOf(key), normalizeMap(item)));
        return result;
    }

    private static Object normalizeMap(Object value) {
        if (value instanceof Map<?, ?> source) {
            Map<String, Object> result = new LinkedHashMap<>();
            source.forEach((key, item) -> result.put(String.valueOf(key), normalizeMap(item)));
            return result;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(DataBaseToolsManage::normalizeMap).toList();
        }
        return value;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String message(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String value = current.getMessage();
        return value == null || value.isBlank() ? current.getClass().getSimpleName() : value;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }

    public record ToolScript(Integer id, String title, String description, String md5,
                             String version, String scriptContent) {
    }

    /** 与服务端 /internal/groovy-tools 响应结构保持一致。 */
    private record PullResponse(List<ToolScript> scripts, Long timestamp) {
    }
}
