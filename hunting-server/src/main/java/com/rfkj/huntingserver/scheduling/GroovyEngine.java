package com.rfkj.huntingserver.scheduling;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import groovy.lang.Binding;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.util.Map;

/** Database source is compiled in memory; scripts are trusted administrator code, NOT sandboxed. */
@Component
public class GroovyEngine {
    private final ObjectMapper mapper = new ObjectMapper();
    public Map<String, Object> parseParams(String json) {
        try {
            Map<String, Object> result = mapper.readValue(json == null || json.isBlank() ? "{}" : json, new TypeReference<>() { });
            if (result == null) throw new IllegalArgumentException("参数不能为 null");
            return result;
        } catch (Exception e) { throw new IllegalArgumentException("参数必须为 JSON 对象", e); }
    }
    public void validate(String source) {
        if (source == null || source.isBlank()) throw new IllegalArgumentException("Groovy 脚本不能为空");
        try (var loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(source, "ScheduledTask.groovy");
            if (!Script.class.isAssignableFrom(type)) throw new IllegalArgumentException("请输入可执行 Groovy 脚本，而非单独的类定义");
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
    public Object execute(ScheduledGroovyTask task, TaskMcpClients clients, Writer output) throws Exception {
        Binding binding = new Binding();
        binding.setVariable("mcpClient", clients);
        binding.setVariable("mcpClients", clients);
        binding.setVariable("params", parseParams(task.getParamsJson()));
        binding.setVariable("task", Map.of("id", task.getId(), "title", task.getTitle()));
        binding.setVariable("out", new PrintWriter(output, true));
        try (var loader = new GroovyClassLoader(getClass().getClassLoader())) {
            Class<?> type = loader.parseClass(task.getScriptContent(), "Task" + task.getId() + ".groovy");
            return InvokerHelper.createScript(type, binding).run();
        }
    }
}
