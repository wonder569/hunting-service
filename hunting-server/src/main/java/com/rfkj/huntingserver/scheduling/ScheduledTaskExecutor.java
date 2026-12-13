package com.rfkj.huntingserver.scheduling;

import org.springframework.stereotype.Service;
import java.io.Writer;
import java.time.Instant;

@Service
public class ScheduledTaskExecutor {
    private final ScheduledTaskRepo tasks;
    private final ScheduledTaskLogRepo logs;
    private final GroovyEngine engine;
    private final SchedulerMcpProperties mcpProperties;
    public ScheduledTaskExecutor(ScheduledTaskRepo tasks, ScheduledTaskLogRepo logs, GroovyEngine engine, SchedulerMcpProperties mcpProperties) {
        this.tasks = tasks; this.logs = logs; this.engine = engine; this.mcpProperties = mcpProperties;
    }
    public void execute(Integer id, boolean manual) {
        var task = tasks.findById(id).orElse(null);
        if (task == null || (!manual && !task.isEnabled())) return;
        ScheduledTaskLog log = new ScheduledTaskLog();
        log.setTaskId(id); log.setTaskTitle(task.getTitle());
        log.setTriggerType(manual ? "MANUAL" : "CRON");
        log.setStatus("RUNNING"); log.setStartedAt(Instant.now());
        logs.saveAndFlush(log);
        BoundedWriter output = new BoundedWriter();
        try (var clients = new TaskMcpClients(mcpProperties)) {
            Object result = engine.execute(task, clients, output);
            if (result != null) output.append("\nreturn: ").append(String.valueOf(result));
            log.setStatus("SUCCESS");
        } catch (Throwable e) {
            log.setStatus("FAILED");
            log.setErrorMessage(limit(e.getClass().getSimpleName() + ": " + e.getMessage(), 16000));
            if (e instanceof VirtualMachineError error) throw error;
        } finally {
            log.setFinishedAt(Instant.now());
            log.setDurationMs(java.time.Duration.between(log.getStartedAt(), log.getFinishedAt()).toMillis());
            log.setOutput(output.toString());
            logs.saveAndFlush(log);
        }
    }
    static String limit(String value, int max) { return value.length() <= max ? value : value.substring(0, max) + "\n[已截断]"; }
    static class BoundedWriter extends Writer {
        private final StringBuilder value = new StringBuilder();
        private boolean truncated;
        @Override public void write(char[] chars, int offset, int length) {
            int remaining = Math.max(0, 65536 - value.length());
            value.append(chars, offset, Math.min(remaining, length));
            truncated |= length > remaining;
        }
        @Override public void flush() { }
        @Override public void close() { }
        @Override public String toString() { return value + (truncated ? "\n[输出已截断]" : ""); }
    }
}
