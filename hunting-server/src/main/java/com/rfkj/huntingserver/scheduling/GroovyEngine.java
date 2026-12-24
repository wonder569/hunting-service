package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.ScheduledTask;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import groovy.lang.Binding;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.util.Map;

/**
 * 数据库中的 Groovy 定时任务在内存中编译执行。
 * 脚本是受信任的管理员代码，不做沙箱隔离。
 */
@Component
public class GroovyEngine {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public Map<String, Object> parseParams(String json) {
        try {
            Map<String, Object> result = objectMapper.readValue(
                    json == null || json.isBlank() ? "{}" : json,
                    new TypeReference<>() {
                    });
            if (result == null) {
                throw new IllegalArgumentException("参数不能为 null");
            }
            return result;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("参数必须是 JSON 对象", e);
        }
    }

    public void validate(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("Groovy 脚本不能为空");
        }
        try (GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(source, "ScheduledTask.groovy");
            if (!Script.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException("请输入可执行的 Groovy 脚本，不能只有类定义");
            }
        } catch (CompilationFailedException e) {
            // Groovy 编译错误是 RuntimeException，不接住会把整段编译诊断直接抛给调用方
            throw new IllegalArgumentException("Groovy 脚本编译失败：" + rootMessage(e), e);
        } catch (IOException e) {
            throw new IllegalArgumentException("Groovy 脚本编译失败：" + rootMessage(e), e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String message = cur.getMessage();
        return message == null || message.isBlank() ? cur.getClass().getSimpleName() : message.trim();
    }

    /**
     * 执行定时任务脚本。environment 中的对象会直接成为 Groovy 变量，
     * 由调用方决定暴露哪些 MCP/任务结果/服务能力。
     */
    public Object execute(ScheduledTask task,
                          Map<String, Object> environment,
                          Writer output) throws Exception {
        Binding binding = new Binding();
        if (environment != null) {
            for (Map.Entry<String, Object> entry : environment.entrySet()) {
                binding.setVariable(entry.getKey(), entry.getValue());
            }
        }
        // params/task/out 是执行引擎保留变量，不允许被调用方覆盖。
        binding.setVariable("params", parseParams(task.getParamsJson()));
        binding.setVariable("task", Map.of("id", task.getId(), "title", task.getTitle()));
        PrintWriter out = new PrintWriter(output, true);
        binding.setVariable("out", out);
        try (GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(task.getScriptContent(), "Task" + task.getId() + ".groovy");
            try {
                return InvokerHelper.createScript(type, binding).run();
            } finally {
                out.flush();
            }
        }
    }
}
