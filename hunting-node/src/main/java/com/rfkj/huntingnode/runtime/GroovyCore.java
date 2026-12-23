package com.rfkj.huntingnode.runtime;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GroovyCore：动态编译并执行 Groovy Tool 脚本。
 *
 * <p>脚本顶层运行后返回 Map：{@code [name, description, inputSchema, handler]}。
 * 编译结果缓存脚本 Class；每次调用重新创建脚本实例与 Binding，避免脚本实例成员跨会话串用。
 * 注入变量：browserManage、args、context、log。</p>
 */
@Component
public class GroovyCore {

    private static final Logger log = LoggerFactory.getLogger(GroovyCore.class);

    private final BrowserCore browserCore;

    /** toolName -> 已编译工具 */
    private final ConcurrentHashMap<String, CompiledTool> tools = new ConcurrentHashMap<>();

    public GroovyCore(BrowserCore browserCore) {
        this.browserCore = browserCore;
    }

    /**
     * 编译并注册脚本，返回工具名。同名工具会被新编译结果替换（热更新语义）。
     */
    public synchronized String compileAndRegister(String source) {
        CompiledTool tool = compile(source);
        tools.put(tool.name, tool);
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
            throw new IllegalArgumentException("Groovy 脚本编译失败: " + rootMessage(e), e);
        }
        if (!Script.class.isAssignableFrom(scriptClass)) {
            throw new IllegalArgumentException("Groovy 脚本必须为脚本类");
        }

        // 顶层执行一次获取工具元数据（校验契约）
        Binding probe = newBinding(Map.of(), new HashMap<>());
        Map<String, Object> definition = runTopLevel(scriptClass, probe);
        String name = str(definition.get("name"));
        String description = str(definition.get("description"));
        if (name == null) throw new IllegalArgumentException("脚本缺少 name");
        Object schema = definition.get("inputSchema");
        if (schema == null) throw new IllegalArgumentException("脚本缺少 inputSchema");
        if (!(definition.get("handler") instanceof Closure)) {
            throw new IllegalArgumentException("脚本缺少 handler 闭包");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> inputSchema = schema instanceof Map<?, ?> m
                ? Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, Object>) m))
                : Map.of("type", "object");
        return new CompiledTool(name, description, inputSchema, scriptClass, loader, source);
    }

    /**
     * 调用已注册工具，每次创建独立脚本实例；args 为业务参数，context 为会话级上下文。
     */
    @SuppressWarnings("unchecked")
    public Object invoke(String toolName, Map<String, Object> args, Map<String, Object> context) {
        CompiledTool tool = tools.get(toolName);
        if (tool == null) throw new IllegalArgumentException("未注册的工具: " + toolName);
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        Map<String, Object> safeContext = context == null ? new HashMap<>() : context;

        Binding binding = newBinding(safeArgs, safeContext);
        Object result = InvokerHelper.createScript(tool.scriptClass, binding).run();
        if (!(result instanceof Map<?, ?> definition)) {
            throw new IllegalStateException("脚本顶层必须返回 Map: " + toolName);
        }
        Object handler = ((Map<String, Object>) definition).get("handler");
        if (!(handler instanceof Closure<?> closure)) {
            throw new IllegalStateException("脚本缺少 handler 闭包: " + toolName);
        }
        return closure.call(safeArgs);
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

    public CompiledTool remove(String toolName) {
        return tools.remove(toolName);
    }

    public void clear() {
        tools.clear();
    }

    private Binding newBinding(Map<String, Object> args, Map<String, Object> context) {
        Binding binding = new Binding();
        binding.setVariable("browserManage", new BrowserManage(browserCore));
        binding.setVariable("args", args);
        binding.setVariable("context", context);
        binding.setVariable("log", log);
        return binding;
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
            throw new IllegalArgumentException("Groovy 脚本顶层必须返回 Map: [name, description, inputSchema, handler]");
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

    /** 已编译工具定义。 */
    public static final class CompiledTool {
        public final String name;
        public final String description;
        public final Map<String, Object> inputSchema;
        public final Class<?> scriptClass;
        public final GroovyClassLoader classLoader;
        public final String source;

        CompiledTool(String name, String description, Map<String, Object> inputSchema,
                     Class<?> scriptClass, GroovyClassLoader classLoader, String source) {
            this.name = name;
            this.description = description;
            this.inputSchema = inputSchema;
            this.scriptClass = scriptClass;
            this.classLoader = classLoader;
            this.source = source;
        }
    }
}
