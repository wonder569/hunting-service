package com.rfkj.huntingnode.runtime.groovy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.runtime.artifact.ArtifactManage;
import com.rfkj.huntingnode.runtime.browser.BrowserCore;
import com.rfkj.huntingnode.runtime.operate.BrowserManage;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import io.modelcontextprotocol.modern.McpSchema;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * GroovyCore：动态编译并执行 Groovy Tool 脚本。
 *
 * <p>脚本顶层运行后返回 Map：{@code [name, description, inputSchema, handler]}。
 * <b>顶层只在编译时执行一次</b>，得到的 handler 闭包随工具定义一起缓存；调用时不再重跑顶层，
 * 避免顶层副作用（建目录、发请求、改全局状态）每次调用都重复执行。</p>
 *
 * <p>每次调用仍会新建一个脚本实例作为闭包的 owner，并注入本次的 browserManage/artifacts/tools/args/context/log，
 * 再把缓存的 handler {@code rehydrate} 到该实例上：闭包内按名字取变量时解析到本次调用的 Binding，
 * 因此并发调用之间不会串用参数或会话上下文。注入变量：browserManage、artifacts、args、tools、log。</p>
 *
 * <p>类加载器生命周期与工具注册表一致：工具被替换/移除/清空时关闭对应的 GroovyClassLoader，
 * 但会等该工具上正在执行的调用结束再关，避免热更新打断在途调用。编译失败时立即关闭加载器，
 * 否则坏脚本每轮轮询都会泄漏一个加载器与一批 Groovy 类（metaspace 持续增长）。</p>
 */
@Component
public class GroovyCore {

    private static final Logger log = LoggerFactory.getLogger(GroovyCore.class);

    private final BrowserCore browserCore;
    private final ArtifactManage artifactManage;

    /** toolName -> 已编译工具 */
    private final ConcurrentHashMap<String, CompiledTool> tools = new ConcurrentHashMap<>();

    public GroovyCore(BrowserCore browserCore, ArtifactManage artifactManage) {
        this.browserCore = browserCore;
        this.artifactManage = artifactManage;
    }

    /**
     * 编译并注册脚本，返回工具名。同名工具会被新编译结果替换（热更新语义），
     * 被替换掉的旧版本在没有在途调用后关闭类加载器。
     */
    public synchronized String compileAndRegister(String source) {
        CompiledTool tool = compile(source);
        CompiledTool previous = tools.put(tool.name, tool);
        if (previous != null && previous != tool) {
            retire(previous);
        }
        return tool.name;
    }

    public CompiledTool compile(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("Groovy 脚本不能为空");
        }
        GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader());
        Class<?> scriptClass;
        try {
            scriptClass = loader.parseClass(source, "HuntingTool_" + UUID.randomUUID() + ".groovy");
        } catch (Exception e) {
            closeQuietly(loader);
            throw new IllegalArgumentException("Groovy 脚本编译失败: " + rootMessage(e), e);
        }
        try {
            if (!Script.class.isAssignableFrom(scriptClass)) {
                throw new IllegalArgumentException("Groovy 脚本必须为脚本类");
            }
            // 顶层执行一次获取工具元数据与 handler（校验契约）
            Binding probe = newBinding(Map.of(), new HashMap<>());
            Map<String, Object> definition = runTopLevel(scriptClass, probe);
            String name = str(definition.get("name"));
            String description = str(definition.get("description"));
            if (name == null) throw new IllegalArgumentException("脚本缺少 name");
            Object schema = definition.get("inputSchema");
            if (schema == null) throw new IllegalArgumentException("脚本缺少 inputSchema");
            if (!(definition.get("handler") instanceof Closure<?> handler)) {
                throw new IllegalArgumentException("脚本缺少 handler 闭包");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> inputSchema = schema instanceof Map<?, ?> m
                    ? Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, Object>) m))
                    : Map.of("type", "object");
            return new CompiledTool(name, description, inputSchema, scriptClass, loader, source, handler);
        } catch (RuntimeException e) {
            closeQuietly(loader);
            throw e;
        }
    }

    /**
     * 调用已注册工具：复用编译期缓存的 handler，但把它 rehydrate 到本次调用新建的脚本实例上，
     * args 为业务参数，context 为会话级上下文。
     */
    public Object invoke(String toolName, Map<String, Object> args, Map<String, Object> context) {
        return invoke(requireTool(toolName), args, context);
    }

    public Object invoke(CompiledTool tool, Map<String, Object> args, Map<String, Object> context) {
        synchronized (this) {
            if (tool.retired) {
                throw new IllegalStateException("工具版本已更新，请重新调用: " + tool.name);
            }
            tool.active++;
        }
        try {
            Map<String, Object> safeArgs = args == null ? Map.of() : args;
            Map<String, Object> safeContext = context == null ? new HashMap<>() : context;
            Binding binding = newBinding(safeArgs, safeContext);
            Script owner = InvokerHelper.createScript(tool.scriptClass, binding);
            Closure<?> handler = tool.handler.rehydrate(owner, owner, owner);
            handler.setResolveStrategy(Closure.OWNER_FIRST);
            return handler.call(safeArgs);
        } finally {
            release(tool);
        }
    }

    public CompiledTool requireTool(String toolName) {
        CompiledTool tool = tools.get(toolName);
        if (tool == null) throw new IllegalArgumentException("未注册的工具: " + toolName);
        return tool;
    }

    public boolean hasTool(String toolName) {
        return tools.containsKey(toolName);
    }

    public Map<String, CompiledTool> getTools() {
        return Collections.unmodifiableMap(tools);
    }

    public synchronized CompiledTool remove(String toolName) {
        CompiledTool tool = tools.remove(toolName);
        if (tool != null) {
            retire(tool);
        }
        return tool;
    }

    public synchronized void clear() {
        for (CompiledTool tool : tools.values()) {
            retire(tool);
        }
        tools.clear();
    }

    @PreDestroy
    public synchronized void shutdown() {
        clear();
    }

    private void release(CompiledTool tool) {
        synchronized (this) {
            tool.active--;
            if (tool.active <= 0 && tool.retired) {
                closeQuietly(tool.classLoader);
            }
        }
    }

    /** 标记退役；没有在途调用时立即关闭类加载器，否则等最后一次调用结束再关。调用方需持锁。 */
    private void retire(CompiledTool tool) {
        tool.retired = true;
        if (tool.active <= 0) {
            closeQuietly(tool.classLoader);
        }
    }

    private static void closeQuietly(GroovyClassLoader loader) {
        try {
            loader.clearCache();
            loader.close();
        } catch (IOException | RuntimeException e) {
            log.warn("关闭 Groovy 类加载器失败: {}", rootMessage(e));
        }
    }

    private Binding newBinding(Map<String, Object> args, Map<String, Object> context) {
        Binding binding = new Binding();
        binding.setVariable("browserManage", new BrowserManage(browserCore));
        binding.setVariable("artifacts", artifactManage);
        binding.setVariable("args", args);
        binding.setVariable("tools", new ToolFacade((GroovyToolDispatcher.Tools) context.get("tools")));
        binding.setVariable("log", log);
        return binding;
    }

    /**
     * 脚本侧 tools 绑定：包装 {@link GroovyToolDispatcher.Tools}，调用后直接返回解析好的 JSON 对象
     * （Map / List / 基本类型）；文本不是 JSON 时返回原始文本，多段内容（含产物链接等）时原样返回
     * {@code CallToolResult} 以免丢失信息。
     */
    static final class ToolFacade {

        private static final ObjectMapper MAPPER = new ObjectMapper();

        private final GroovyToolDispatcher.Tools delegate;

        ToolFacade(GroovyToolDispatcher.Tools delegate) {
            this.delegate = delegate;
        }

        public Object call(String name) {
            return call(name, Map.of());
        }

        @SuppressWarnings("unchecked")
        public Object call(String name, Object args) {
            if (delegate == null) {
                throw new IllegalStateException("tools 不可用：当前调用没有工具调度上下文");
            }
            Map<String, Object> params;
            if (args == null) {
                params = Map.of();
            } else if (args instanceof Map<?, ?> map) {
                params = (Map<String, Object>) map;
            } else if (args instanceof java.util.Collection<?> collection && collection.isEmpty()) {
                // Groovy 中 [] 是空 ArrayList，按无参数处理
                params = Map.of();
            } else {
                throw new IllegalArgumentException("tools.call 的第二个参数必须是 Map 或空列表，实际为: "
                        + args.getClass().getSimpleName());
            }
            McpSchema.CallToolResult result = delegate.call(name, params);
            List<McpSchema.Content> content = result.content();
            if (content == null || content.isEmpty()) {
                return null;
            }
            if (content.size() == 1 && content.get(0) instanceof McpSchema.TextContent textContent) {
                String text = textContent.text();
                if (text == null || text.isBlank()) {
                    return null;
                }
                try {
                    return MAPPER.readValue(text, Object.class);
                } catch (Exception ignored) {
                    return text;
                }
            }
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> runTopLevel(Class<?> scriptClass, Binding binding) {
        Script script = InvokerHelper.createScript((Class<Script>) scriptClass, binding);
        Object result;
        try {
            result = script.run();
        } catch (Exception e) {
            throw new IllegalArgumentException("Groovy 脚本顶层执行失败: " + rootMessage(e), e);
        }
        if (!(result instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("脚本顶层必须返回 Map: [name, description, inputSchema, handler]");
        }
        return (Map<String, Object>) map;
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

    /** 已编译工具定义：元数据与 handler 闭包在编译期确定，调用期只读。 */
    public static final class CompiledTool {
        public final String name;
        public final String description;
        public final Map<String, Object> inputSchema;
        public final Class<?> scriptClass;
        public final GroovyClassLoader classLoader;
        public final String source;
        /** 编译期顶层返回的 handler；每次调用 rehydrate 出副本，不直接调用它。 */
        final Closure<?> handler;
        /** 在途调用数与退役标记，只在 GroovyCore 的锁内读写。 */
        int active;
        boolean retired;

        CompiledTool(String name, String description, Map<String, Object> inputSchema,
                     Class<?> scriptClass, GroovyClassLoader classLoader, String source,
                     Closure<?> handler) {
            this.name = name;
            this.description = description;
            this.inputSchema = inputSchema;
            this.scriptClass = scriptClass;
            this.classLoader = classLoader;
            this.source = source;
            this.handler = handler;
        }
    }
}