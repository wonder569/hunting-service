package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.web.ApiException;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

/**
 * 节点工具脚本入库前的编译 + 契约校验。
 *
 * <p>脚本库是全局的：保存后会立刻推送到所有节点，节点编译失败时保留旧版本且不报错回服务端，
 * 结果是「脚本已保存但工具没更新」这种静默不一致。这里在入库前先编译一次，把语法错误挡在 API 层。</p>
 *
 * <p>除编译与脚本类校验外，还执行顶层并把顶层契约（name / description / inputSchema / handler）
 * 一起校验：这些字段依赖节点注入的 {@code browserManage}，这里用一个 no-op 桩满足顶层执行，
 * 使 AI 生成的脚本只要缺字段或 handler 不是闭包，就能在入库前被拦截，而不是推到节点后静默失败。</p>
 *
 * <p>每次校验用独立的 GroovyClassLoader 并在结束时关闭，不留类加载器。</p>
 */
@Component
public class GroovyScriptValidator {

    /** 校验脚本正文，失败抛 400，错误消息带 Groovy 编译诊断的根因。 */
    public ToolMetadata validate(String content) {
        if (content == null || content.isBlank()) {
            throw ApiException.badRequest("Groovy 脚本正文不能为空");
        }
        try (GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(content, "GroovyTool.groovy");
            if (!Script.class.isAssignableFrom(type)) {
                throw ApiException.badRequest("工具脚本必须是可执行的 Groovy 脚本（顶层返回工具定义），不能只有类定义");
            }
            return validateContract(type);
        } catch (CompilationFailedException e) {
            throw ApiException.badRequest("Groovy 脚本编译失败：" + rootMessage(e));
        } catch (IOException e) {
            throw ApiException.badRequest("Groovy 脚本编译失败：" + rootMessage(e));
        }
    }

    /**
     * 执行顶层并校验工具契约四元组。顶层可能调用 {@code browserManage}/{@code artifacts}
     * 等注入变量，这里用空的 Binding 让未定义的变量解析为 null，脚本若在顶层直接使用它们
     * 会抛出 NPE/类型错误，同样视为非法脚本（顶层应只做声明，副作用应放在 handler 内）。
     */
    @SuppressWarnings("unchecked")
    private ToolMetadata validateContract(Class<?> scriptClass) {
        Binding binding = new Binding();
        binding.setVariable("browserManage", null);
        binding.setVariable("artifacts", null);
        binding.setVariable("args", Map.of());
        binding.setVariable("context", Map.of());
        Script script = InvokerHelper.createScript((Class<Script>) scriptClass, binding);
        Object result;
        try {
            result = script.run();
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("Groovy 脚本顶层执行失败：" + rootMessage(e));
        }
        if (!(result instanceof Map<?, ?> definition)) {
            throw ApiException.badRequest("工具脚本顶层必须返回 Map: [name, description, inputSchema, handler]");
        }
        Map<String, Object> map = (Map<String, Object>) definition;
        String name = str(map.get("name"));
        if (name == null) {
            throw ApiException.badRequest("工具脚本缺少 name");
        }
        String title = str(map.get("title"));
        Object description = map.get("description");
        if (description == null) {
            throw ApiException.badRequest("工具脚本缺少 description");
        }
        Object schema = map.get("inputSchema");
        if (schema == null) {
            throw ApiException.badRequest("工具脚本缺少 inputSchema");
        }
        if (!(schema instanceof Map<?, ?>)) {
            throw ApiException.badRequest("工具脚本 inputSchema 必须是 JSON Schema 对象");
        }
        if (!(map.get("handler") instanceof Closure<?>)) {
            throw ApiException.badRequest("工具脚本缺少 handler 闭包");
        }
        return new ToolMetadata(title == null ? name : title, str(description));
    }

    public record ToolMetadata(String title, String description) {}

    private static String str(Object value) {
        if (value == null) return null;
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String message = cur.getMessage();
        return message == null || message.isBlank() ? cur.getClass().getSimpleName() : message.trim();
    }
}
