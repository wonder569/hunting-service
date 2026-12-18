package com.rfkj.huntingnode.runtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingcommon.utils.CommonStringUtils;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 *
 */
@Slf4j
@Component
public class ToolsManage implements ToolCallbackProvider {


    @Value("${hunting.tools.source.url:http://127.0.0.1:18080/internal/groovy-tools}")
    private URI pullUri;
    @Value("${hunting.tools.source.token:${GROOVY_TOOLS_WEBHOOK_TOKEN:12345678}}")
    private String token;
    @Value("${hunting.tools.source.enabled:true}")
    private boolean pullEnabled;
    @Value("${hunting.tools.poll.enabled:true}")
    private boolean pollEnabled;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(500))
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    private final GroovyClassLoader gcl = new GroovyClassLoader();
    private final ConcurrentHashMap<String, Class<?>> classCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, RegisteredScript> registeredScripts = new ConcurrentHashMap<>();
    private final List<McpSchema.Tool> toolsSchema = new ArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final BrowserManage browserManage;
    private final FileManage fileManage;
    private final ObjectProvider<InMemorySyncToolRepository> modernToolRepository;
    private final Set<String> modernToolNames = Collections.synchronizedSet(new LinkedHashSet<>());

    public ToolsManage(BrowserManage browserManage,
                      FileManage fileManage,
                      ObjectProvider<InMemorySyncToolRepository> modernToolRepository) {
        this.browserManage = browserManage;
        this.fileManage = fileManage;
        this.modernToolRepository = modernToolRepository;
    }

    public Class<?> getOrCompile(String scriptKey, String scriptBody) {
        if (scriptKey == null || scriptKey.isBlank()) {
            throw new IllegalArgumentException("脚本 key 不能为空");
        }
        if (scriptBody == null || scriptBody.isBlank()) {
            throw new IllegalArgumentException("Groovy 工具脚本不能为空");
        }
        return classCache.computeIfAbsent(scriptKey,
                k -> gcl.parseClass(scriptBody, "db-tool-" + sanitizeKey(k) + ".groovy"));
    }










    @Override
    public ToolCallback[] getToolCallbacks() {
        List<McpSchema.Tool> snapshot;
        synchronized (toolsSchema) {
            snapshot = new ArrayList<>(toolsSchema);
        }
        return snapshot.stream().map(tool -> new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name(tool.name()).description(tool.description())
                        .inputSchema(toJson(tool.inputSchema())).build();
            }

            @Override
            public String call(String input) {
                try {
                    ObjectMapper mapper = new ObjectMapper();
                    Map<String, Object> args = mapper.readValue(input, new TypeReference<>() {});
                    McpSchema.CallToolResult result = dispatch(new McpSchema.CallToolRequest(tool.name(), args));
                    return mapper.writeValueAsString(result);
                } catch (Exception e) {
                    throw new IllegalArgumentException("工具输入不是有效 JSON 或工具调用失败", e);
                }
            }
        }).toArray(ToolCallback[]::new);
    }



    public McpSchema.CallToolResult dispatch(McpSchema.CallToolRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            return errorResult("工具名不能为空");
        }
        RegisteredScript script = findByName(request.name());
        if (script == null) {
            return errorResult("工具不存在或已停用: " + request.name());
        }
        try {
            Map<String, Object> args = request.arguments() == null
                    ? Collections.emptyMap()
                    : request.arguments();
            Object value = script.handler().call(new HashMap<>(args));
            return successResult(value);
        } catch (Exception e) {
            Throwable root = rootCause(e);
            log.warn("Groovy 工具调用失败 name={}, scriptId={}, reason={}",
                    request.name(), script.id(), root.getMessage());
            return errorResult(root.getMessage() == null
                    ? root.getClass().getSimpleName()
                    : root.getMessage());
        }
    }




    public Class<?> updateGroovy(String scriptBody){
        if (scriptBody == null || scriptBody.isBlank()) {
            throw new IllegalArgumentException("Groovy 工具脚本不能为空");
        }
        String md5 = CommonStringUtils.md5(scriptBody);
        return getOrCompile(md5, scriptBody);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void pullOnStartup() {
        if (!pullEnabled) {
            log.info("启动 Groovy 工具拉取已禁用");
            return;
        }

        try {
            HttpRequest request = HttpRequest.newBuilder(pullUri)
                    .timeout(Duration.ofMillis(3000))
                    .header("Accept", "application/json")
                    .header("X-Webhook-Token", token)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
            }
            PullResponse payload = mapper.readValue(response.body(), PullResponse.class);
            List<ToolScript> scriptsList = payload.scripts();
            if(scriptsList.isEmpty()){
                log.info("没有查询到groovy脚本");
            }
            sync(scriptsList);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("启动拉取 Groovy 工具被中断: source={}", pullUri);
        } catch (Exception e) {
            log.warn("启动拉取 Groovy 工具失败，不阻止节点启动: source={}, reason={}", pullUri, e.getMessage());
        }
    }

    @Scheduled(
            fixedDelayString = "${hunting.tools.poll.interval-ms:30000}",
            initialDelayString = "${hunting.tools.poll.interval-ms:30000}")
    public void pollOnSchedule() {
        if (!pullEnabled || !pollEnabled) {
            return;
        }
        pullOnStartup();
    }


    @PostConstruct
    public void init() {
        log.info("Initializing ToolsManage");
        pullOnStartup();
    }

    @PreDestroy
    public void destroy() {
        classCache.clear();
        registeredScripts.clear();
        synchronized (toolsSchema) {
            toolsSchema.clear();
        }
        try {
            gcl.close();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        log.info("清理缓存成功");
    }


    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("工具输入 Schema 无法序列化", e);
        }
    }

    /** 用服务端快照对账；快照中不存在的数据库工具会被卸载。 */
    public synchronized void sync(List<ToolScript> scripts) {
        Map<Integer, RegisteredScript> next = new LinkedHashMap<>(registeredScripts);
        Set<Integer> receivedIds = new LinkedHashSet<>();
        for (ToolScript script : scripts == null ? List.<ToolScript>of() : scripts) {
            if (script == null) {
                continue;
            }
            if (script.id() == null) {
                log.warn("跳过缺少 id 的 Groovy 工具快照");
                continue;
            }
            receivedIds.add(script.id());
            RegisteredScript candidate;
            try {
                candidate = compile(script);
            } catch (Exception e) {
                RegisteredScript old = next.get(script.id());
                log.warn("Groovy 工具编译失败，保留旧版本 id={}, name={}, reason={}",
                        script.id(), script.title(), rootMessage(e));
                continue;
            }
            RegisteredScript nameOwner = findByName(next.values(), candidate.name());
            if (nameOwner != null && !nameOwner.id().equals(candidate.id())) {
                log.warn("Groovy 工具名冲突，保留旧版本 id={}, name={}",
                        candidate.id(), candidate.name());
                continue;
            }
            RegisteredScript old = next.put(script.id(), candidate);
            if (old != null && old.md5() != null
                    && !old.md5().equals(candidate.md5())
                    && next.values().stream().noneMatch(item -> old.md5().equals(item.md5()))) {
                classCache.remove(old.md5());
            }
        }
        for (Iterator<Map.Entry<Integer, RegisteredScript>> it = next.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Integer, RegisteredScript> entry = it.next();
            if (!receivedIds.contains(entry.getKey())) {
                RegisteredScript removed = entry.getValue();
                it.remove();
                if (removed != null && removed.md5() != null
                        && next.values().stream().noneMatch(item -> removed.md5().equals(item.md5()))) {
                    classCache.remove(removed.md5());
                }
                log.info("卸载 Groovy 工具 id={}, name={}", entry.getKey(), removed == null ? "" : removed.name());
            }
        }
        registeredScripts.clear();
        registeredScripts.putAll(next);
        rebuildToolSchemas(next.values());
        log.info("Groovy 工具快照同步完成: scripts={}, tools={}",
                receivedIds.size(), toolsSchema.size());
    }

    /** 增量新增或更新一个脚本；编译失败时保留旧版本。 */
    public synchronized void upsert(ToolScript script) {
        if (script == null || script.id() == null) {
            throw new IllegalArgumentException("Groovy 工具 id不能为空");
        }
        RegisteredScript candidate;
        try {
            candidate = compile(script);
        } catch (Exception e) {
            throw new IllegalArgumentException("Groovy 工具编译失败: " + rootMessage(e), e);
        }
        RegisteredScript nameOwner = findByName(registeredScripts.values(), candidate.name());
        if (nameOwner != null && !nameOwner.id().equals(candidate.id())) {
            throw new IllegalArgumentException("Groovy 工具名已被其他脚本占用: " + candidate.name());
        }
        RegisteredScript old = registeredScripts.put(script.id(), candidate);
        if (old != null && old.md5() != null
                && !old.md5().equals(candidate.md5())
                && registeredScripts.values().stream().noneMatch(item -> old.md5().equals(item.md5()))) {
            classCache.remove(old.md5());
        }
        rebuildToolSchemas(registeredScripts.values());
        log.info("Groovy 工具热更新成功 id={}, name={}, md5={}",
                script.id(), candidate.name(), candidate.md5());
    }

    /** 按脚本 MD5 删除。 */
    public synchronized void remove(String scriptKey) {
        if (scriptKey == null || scriptKey.isBlank()) {
            return;
        }
        RegisteredScript removed = registeredScripts.values().stream()
                .filter(item -> scriptKey.equalsIgnoreCase(item.md5()))
                .findFirst()
                .orElse(null);
        if (removed == null) {
            classCache.remove(scriptKey);
            rebuildToolSchemas(registeredScripts.values());
            return;
        }
        remove(removed.id());
    }

    /** 按脚本 ID 删除。 */
    public synchronized void remove(Integer scriptId) {
        if (scriptId == null) {
            return;
        }
        RegisteredScript removed = registeredScripts.remove(scriptId);
        if (removed == null) {
            rebuildToolSchemas(registeredScripts.values());
            return;
        }
        if (removed.md5() != null
                && registeredScripts.values().stream().noneMatch(item -> removed.md5().equals(item.md5()))) {
            classCache.remove(removed.md5());
        }
        rebuildToolSchemas(registeredScripts.values());
        log.info("卸载 Groovy 工具 id={}, name={}", scriptId, removed.name());
    }

    private RegisteredScript compile(ToolScript script) {
        if (script.scriptContent() == null || script.scriptContent().isBlank()) {
            throw new IllegalArgumentException("Groovy 工具脚本不能为空");
        }
        String finalMd5 = CommonStringUtils.md5(script.scriptContent());
        Class<?> scriptClass = classCache.computeIfAbsent(finalMd5,
                k -> gcl.parseClass(script.scriptContent(), "db-tool-" + script.id() + ".groovy"));

        Binding binding = new Binding();
        binding.setVariable("browserManage", browserManage);
        binding.setVariable("fileManage", fileManage);
        Script groovyScript;
        try {
            groovyScript = (Script) scriptClass.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Groovy 工具实例化失败: " + rootMessage(e), e);
        }
        groovyScript.setBinding(binding);
        Object value = groovyScript.run();
        if (!(value instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("Groovy 工具脚本必须返回包含 name / description / inputSchema / handler 的 Map");
        }

        String name = stringValue(raw.get("name"));
        if (name.isBlank()) {
            throw new IllegalArgumentException("Groovy 工具 name 不能为空");
        }
        String description = stringValue(raw.get("description"));
        if (description.isBlank()) {
            description = script.description() == null ? "" : script.description();
        }
        Object rawSchema = raw.get("inputSchema");
        if (!(rawSchema instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Groovy 工具 inputSchema 必须是 Map");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> inputSchema = normalizeSchema((Map<?, ?>) rawSchema);
        Object rawHandler = raw.get("handler");
        if (!(rawHandler instanceof Closure<?> handler)) {
            throw new IllegalArgumentException("Groovy 工具 handler 必须是 Closure");
        }

        McpSchema.Tool tool = McpSchema.Tool.builder(name, inputSchema)
                .title(script.title())
                .description(description)
                .build();
        classCache.put(finalMd5, scriptClass);
        return new RegisteredScript(script.id(), name, description, finalMd5,
                script.version(), tool, handler);
    }

    private void rebuildToolSchemas(Collection<RegisteredScript> scripts) {
        List<McpSchema.Tool> next = scripts == null ? List.of()
                : scripts.stream()
                .map(RegisteredScript::tool)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(McpSchema.Tool::name,
                        String.CASE_INSENSITIVE_ORDER))
                .toList();
        synchronized (toolsSchema) {
            toolsSchema.clear();
            toolsSchema.addAll(next);
        }
        syncModernToolRepository(scripts);
    }

    private void syncModernToolRepository(Collection<RegisteredScript> scripts) {
        InMemorySyncToolRepository repository = modernToolRepository.getIfAvailable();
        if (repository == null) {
            return;
        }
        synchronized (modernToolNames) {
            for (String name : modernToolNames) {
                repository.remove(name);
            }
            modernToolNames.clear();
            for (RegisteredScript script : scripts == null ? List.<RegisteredScript>of() : scripts) {
                io.modelcontextprotocol.modern.McpSchema.Tool definition =
                        io.modelcontextprotocol.modern.McpSchema.Tool.builder(
                                script.name(), script.tool().inputSchema()).description(script.description()).build();
                io.modelcontextprotocol.modern.server.feature.McpSyncTool modernTool =
                        io.modelcontextprotocol.modern.server.feature.McpSyncTool.of(
                                definition,
                                (context, request) -> {
                                    McpSchema.CallToolResult result = dispatch(
                                            new McpSchema.CallToolRequest(request.name(), request.arguments()));
                                    io.modelcontextprotocol.modern.McpSchema.CallToolResult.Builder builder =
                                            io.modelcontextprotocol.modern.McpSchema.CallToolResult.builder()
                                                    .isError(Boolean.TRUE.equals(result.isError()))
                                                    .structuredContent(result.structuredContent());
                                    for (McpSchema.Content content : result.content()) {
                                        if (content instanceof McpSchema.TextContent text) {
                                            builder.addContent(new io.modelcontextprotocol.modern.McpSchema.TextContent(
                                                    null, text.text(), Collections.emptyMap()));
                                        }
                                    }
                                    return io.modelcontextprotocol.modern.server.McpSyncResponse.result(builder.build());
                                });
                repository.add(modernTool);
                modernToolNames.add(script.name());
            }
        }
    }

    private RegisteredScript findByName(String name) {
        if (name == null) {
            return null;
        }
        return findByName(registeredScripts.values(), name);
    }

    private RegisteredScript findByName(Collection<RegisteredScript> scripts, String name) {
        if (scripts == null || name == null) {
            return null;
        }
        for (RegisteredScript script : scripts) {
            if (script.name().equals(name)) {
                return script;
            }
        }
        return null;
    }

    private McpSchema.CallToolResult successResult(Object value) {
        try {
            String json = value == null ? "null" : mapper.writeValueAsString(value);
            Map<String, Object> structured = value instanceof Map<?, ?> raw
                    ? castStringMap(raw)
                    : null;
            boolean isError = false;
            if (value instanceof Map<?, ?> raw) {
                Object ok = raw.get("ok");
                isError = Boolean.FALSE.equals(ok)
                        || "false".equalsIgnoreCase(String.valueOf(ok));
            }
            return new McpSchema.CallToolResult(
                    List.of(new McpSchema.TextContent(json)),
                    isError,
                    structured,
                    Collections.emptyMap());
        } catch (Exception e) {
            return errorResult("工具结果序列化失败: " + rootMessage(e));
        }
    }

    private McpSchema.CallToolResult errorResult(String message) {
        String text = message == null || message.isBlank() ? "工具调用失败" : message;
        return new McpSchema.CallToolResult(
                List.of(new McpSchema.TextContent(text)),
                true,
                null,
                Collections.emptyMap());
    }

    private Map<String, Object> castStringMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private Map<String, Object> normalizeSchema(Map<?, ?> source) {
        return castStringMap(source);
    }

    private String stringValue(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private String sanitizeKey(String key) {
        return key.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    private static String rootMessage(Throwable throwable) {
        Throwable root = rootCause(throwable);
        String message = root.getMessage();
        return message == null || message.isBlank() ? root.getClass().getSimpleName() : message;
    }

    private record RegisteredScript(Integer id, String name, String description, String md5,
                                    String version, McpSchema.Tool tool, Closure<?> handler) {
    }


    public record ToolScript(Integer id, String title, String description, String md5,
                             String version, String scriptContent) {
    }

    /** 与服务端 /internal/groovy-tools 响应结构保持一致。 */
    private record PullResponse(List<ToolScript> scripts, Long timestamp) {
    }

}
