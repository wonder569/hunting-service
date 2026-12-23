package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.mcpclient.McpClient;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import java.io.Writer;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class ScheduledTaskExecutor {
    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskExecutor.class);
    private final ScheduledTaskRepo tasks;
    private final GroovyEngine engine;
    private final GroovyTaskServices ctxService;
    private final GroovySchedulerProperties properties;
    private final TaskService taskService;
    private final McpClient mcpClient;

    public void execute(Integer id, boolean manual) {
        log.info("Executing task {}", id);
        ScheduledTask task = tasks.findById(id).orElse(null);
        if (task == null || (!manual && !task.isEnabled())) {
            return;
        }
        BoundedWriter output = new BoundedWriter(Math.max(1024, properties.getMaxOutputChars()));
        // 解析处理Groovy脚本开始运行任务
        try {
            Map<String, Object> environment = new LinkedHashMap<>();
            environment.put("ctxService", ctxService);
            environment.put("mcpClient", mcpClient);
            // 向Groovy环境注入Java对象引用，可以直接使用
            // Groovy 脚本大概执行如下内容
            // 获取还有道具的账号，遍历账号执行调用Tools 执行，账号和渠道以及节点的相关逻辑不向Groovy开放
            Object groovyResult = engine.execute(task, environment, output);
            Task taskInfo = new Task();
            taskInfo.setTaskId(String.valueOf(UUID.randomUUID()));
            taskInfo.setParamsPayload(task.getParamsJson());
            taskInfo.setTaskType("ScheduledTask");
            taskInfo.setTaskStatus("RESOLVED");
            taskInfo.setResultPayload(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(groovyResult));
            taskService.create(taskInfo);
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new RuntimeException(e);
        }
//        try (NodeMcpClients clients = new NodeMcpClients(edgeNodes, accounts, channels, properties)) {
//            Map<String, Object> environment = new LinkedHashMap<>();
//            // 兼容当前 mcp 变量以及旧实现中的 mcpClient/mcpClients 命名。
//            environment.put("mcp", clients);
//            environment.put("mcpClient", clients);
//            environment.put("mcpClients", clients);
//            // Java 侧 MCP Server 资源管理入口，按节点管理 tools/resources/prompts。
//            environment.put("mcpServer", new McpServerResourceManager(clients, edgeNodes));
//            environment.put("services", services);
//            // 寻人任务结果读写；同时也可通过 services.taskResults 访问。
//            environment.put("taskResults", taskResults);
//            environment.put("taskResult", taskResults);
//            Object result = engine.execute(task, environment, output);
//            if (result != null) {
//                output.append("\nreturn: ").append(String.valueOf(result));
//            }
//            record.setStatus("SUCCESS");
//        } catch (Throwable e) {
//            record.setStatus("FAILED");
//            record.setErrorMessage(limit(e.getClass().getSimpleName() + ": " + e.getMessage(), 16000));
//            log.error("定时任务执行失败 id={}, title={}", id, task.getTitle(), e);
//            if (e instanceof VirtualMachineError error) {
//                throw error;
//            }
//        } finally {
//            record.setFinishedAt(Instant.now());
//            record.setDurationMs(Duration.between(record.getStartedAt(), record.getFinishedAt()).toMillis());
//            record.setOutput(output.toString());
//            logs.saveAndFlush(record);
//        }
    }

    static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "\n[已截断]";
    }


    static class BoundedWriter extends Writer {
        private final StringBuilder value = new StringBuilder();
        private final int maxChars;
        private boolean truncated;

        BoundedWriter(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            int remaining = Math.max(0, maxChars - value.length());
            int write = Math.min(remaining, length);
            value.append(chars, offset, write);
            if (write < length) {
                truncated = true;
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        @Override
        public String toString() {
            return value + (truncated ? "\n[输出已截断]" : "");
        }
    }

    public ScheduledTaskExecutor(ScheduledTaskRepo tasks, GroovyEngine engine, GroovyTaskServices ctxService, GroovySchedulerProperties properties, TaskService taskService, McpClient mcpClient) {
        this.tasks = tasks;
        this.engine = engine;
        this.ctxService = ctxService;
        this.properties = properties;
        this.taskService = taskService;
        this.mcpClient = mcpClient;
    }
}
