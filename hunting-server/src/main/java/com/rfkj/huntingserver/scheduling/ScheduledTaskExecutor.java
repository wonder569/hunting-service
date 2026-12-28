package com.rfkj.huntingserver.scheduling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.entity.ScheduledTask;
import com.rfkj.huntingserver.entity.ScheduledTaskLog;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.mcpclient.McpClient;
import com.rfkj.huntingserver.mcpclient.McpClientManage;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.repo.ScheduledTaskLogRepo;
import com.rfkj.huntingserver.repo.ScheduledTaskRepo;
import com.rfkj.huntingserver.service.CandidateResultIngestor;
import com.rfkj.huntingserver.service.TaskQueueService;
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

/**
 * 执行数据库中的 Groovy 定时任务，并把每次运行落库到 {@link ScheduledTaskLog}。
 *
 * <p>脚本可用的绑定变量：</p>
 * <ul>
 *   <li>{@code ctxService} / {@code services}：账号道具配额、渠道/账号/节点/任务查询、队列入队；</li>
 *   <li>{@code mcp} / {@code mcpClients}：{@link NodeMcpClients}，按账号同步调用节点工具（推荐）；</li>
 *   <li>{@code mcpClient}：{@link McpClient}，按 nodeId 或账号+渠道取池化 MCP 连接；</li>
 *   <li>{@code mcpClientManage}：旧脚本的 {@code borrow(...)} 租约写法，连接由池管理，close 不真正关闭；</li>
 *   <li>{@code taskQueue}：{@link TaskQueueService}，把执行段交给 TaskDispatcher 异步调度；</li>
 *   <li>{@code params} / {@code task} / {@code out}：由 {@link GroovyEngine} 注入，脚本不可覆盖。</li>
 * </ul>
 *
 * <p>无论成功失败都会写入日志记录（状态、耗时、脚本输出、错误消息）；
 * 成功时额外生成一条 {@code ScheduledTask} 业务任务记录保存脚本返回值。</p>
 */
@Service
public class ScheduledTaskExecutor {

    private static final Logger log = LoggerFactory.getLogger(ScheduledTaskExecutor.class);

    private final ScheduledTaskRepo tasks;
    private final ScheduledTaskLogRepo logs;
    private final GroovyEngine engine;
    private final GroovyTaskServices ctxService;
    private final GroovySchedulerProperties properties;
    private final TaskService taskService;
    private final McpClient mcpClient;
    private final McpClientManage mcpClientManage;
    private final NodeMcpClients nodeClients;
    private final TaskQueueService taskQueue;
    private final CandidateResultIngestor candidateResults;
    // 脚本返回值序列化为纯 JSON，与 TaskService/GroovyEngine 一样用独立 mapper
    private final ObjectMapper json = new ObjectMapper();

    public ScheduledTaskExecutor(ScheduledTaskRepo tasks,
                                 ScheduledTaskLogRepo logs,
                                 GroovyEngine engine,
                                 GroovyTaskServices ctxService,
                                 GroovySchedulerProperties properties,
                                 TaskService taskService,
                                 McpClient mcpClient,
                                 McpClientManage mcpClientManage,
                                 NodeMcpClients nodeClients,
                                 TaskQueueService taskQueue,
                                 CandidateResultIngestor candidateResults) {
        this.tasks = tasks;
        this.logs = logs;
        this.engine = engine;
        this.ctxService = ctxService;
        this.properties = properties;
        this.taskService = taskService;
        this.mcpClient = mcpClient;
        this.mcpClientManage = mcpClientManage;
        this.nodeClients = nodeClients;
        this.taskQueue = taskQueue;
        this.candidateResults = candidateResults;
    }

    public void execute(Integer id, boolean manual) {
        ScheduledTask task = tasks.findById(id).orElse(null);
        if (task == null || (!manual && !task.isEnabled())) {
            return;
        }
        log.info("开始执行定时任务 id={}, title={}, manual={}", id, task.getTitle(), manual);
        ScheduledTaskLog record = new ScheduledTaskLog();
        record.setTaskId(task.getId());
        record.setTaskTitle(truncate(task.getTitle(), 120));
        record.setTriggerType(manual ? "MANUAL" : "CRON");
        record.setStatus("RUNNING");
        record.setStartedAt(Instant.now());
        // 先落 RUNNING，进程中途崩溃也能在日志里看到这次运行
        logs.saveAndFlush(record);

        BoundedWriter output = new BoundedWriter(Math.max(1024, properties.getMaxOutputChars()));
        try {
            Object result = engine.execute(task, bindings(), output);
            if (result != null) {
                output.append("\nreturn: ").append(String.valueOf(result));
            }
            record.setStatus("SUCCESS");
            saveRunResult(task, result);
        } catch (Throwable e) {
            record.setStatus("FAILED");
            record.setErrorMessage(limit(e.getClass().getSimpleName() + ": " + e.getMessage(), 16000));
            log.error("定时任务执行失败 id={}, title={}", id, task.getTitle(), e);
            if (e instanceof VirtualMachineError error) {
                throw error;
            }
            throw new RuntimeException("定时任务执行失败：" + task.getTitle(), e);
        } finally {
            record.setFinishedAt(Instant.now());
            record.setDurationMs(Duration.between(record.getStartedAt(), record.getFinishedAt()).toMillis());
            record.setOutput(output.toString());
            logs.saveAndFlush(record);
        }
    }

    private Map<String, Object> bindings() {
        Map<String, Object> environment = new LinkedHashMap<>();
        environment.put("ctxService", ctxService);
        environment.put("services", ctxService);
        environment.put("mcp", nodeClients);
        environment.put("mcpClients", nodeClients);
        environment.put("mcpClient", mcpClient);
        environment.put("mcpClientManage", mcpClientManage);
        environment.put("taskQueue", taskQueue);
        return environment;
    }

    /** 脚本返回值作为一次运行的业务任务结果保存，供任务列表与结果接口查看。 */
    private void saveRunResult(ScheduledTask task, Object result) throws Exception {
        String runId = UUID.randomUUID().toString();
        Task taskInfo = new Task();
        taskInfo.setTaskId(runId);
        taskInfo.setTraceId(runId);
        taskInfo.setParamsPayload(task.getParamsJson());
        taskInfo.setTaskType("ScheduledTask");
        taskInfo.setTaskStatus("SUCCESS");
        taskInfo.setResultPayload(result == null ? null : json.writeValueAsString(result));
        taskService.create(taskInfo);
        candidateResults.ingestScheduled(runId, result);
    }

    static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "\n[已截断]";
    }

    /** 硬截断到列宽，不追加提示语（用于 taskTitle 这类有长度限制的列）。 */
    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 脚本输出上限，超出部分丢弃并标记，避免一次运行写爆日志表。 */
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
}