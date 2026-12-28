package com.rfkj.huntingnode.tasks.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.modelcontextprotocol.modern.McpSchema;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore.Entry;
import java.util.Map;

public final class TaskResults {
    public static final String EXTENSION = "io.modelcontextprotocol/tasks";

    private TaskResults() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TaskResult(String resultType, String taskId, String status, String statusMessage,
                             String createdAt, String lastUpdatedAt,
                             @JsonInclude(JsonInclude.Include.ALWAYS) Long ttlMs,
                             long pollIntervalMs, Map<String, Object> result, Map<String, Object> error,
                             Map<String, Object> inputRequests,
                             @JsonProperty("_meta") Map<String, Object> meta)
            implements McpSchema.CallToolOutcome {
    }

    public record Acknowledgement(String resultType, @JsonProperty("_meta")
            @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> meta) implements McpSchema.Result {
        public Acknowledgement() {
            this("complete", null);
        }
    }

    public static TaskResult created(Entry entry) {
        return convert(entry, "task", false);
    }

    public static TaskResult detailed(Entry entry, boolean executing) {
        TaskResult result = convert(entry, "complete", true);
        // Only a deadline failure may be visible while the actual tool is still executing.
        // Keep ordinary terminal results immutable and wire-compatible.
        if (!"failed".equals(result.status()) || result.statusMessage() == null
                || !result.statusMessage().startsWith("Task execution deadline exceeded")) {
            return result;
        }
        return new TaskResult(result.resultType(), result.taskId(), result.status(), result.statusMessage(),
                result.createdAt(), result.lastUpdatedAt(), result.ttlMs(), result.pollIntervalMs(), result.result(),
                result.error(), result.inputRequests(), Map.of("hunting/executing", executing));
    }

    private static TaskResult convert(Entry entry, String resultType, boolean detailed) {
        return new TaskResult(resultType, entry.taskId(), entry.status(), entry.statusMessage(), entry.createdAt(),
                entry.lastUpdatedAt(), entry.ttlMs(), entry.pollIntervalMs(),
                detailed && "completed".equals(entry.status()) ? entry.result() : null,
                detailed && "failed".equals(entry.status()) ? entry.error() : null,
                detailed && "input_required".equals(entry.status()) ? entry.inputRequests() : null, null);
    }
}
