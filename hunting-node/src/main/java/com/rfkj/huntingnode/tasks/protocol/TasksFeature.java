package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpFeature;
import io.modelcontextprotocol.modern.server.McpHeader;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import reactor.core.publisher.Mono;
import java.util.Map;
import java.util.Set;

public final class TasksFeature implements McpFeature {
    public static final String OWNER_CONTEXT_KEY = "hunting.tasks.owner";
    private final SqliteTaskStore store;
    private final TaskExecutor executor;

    public TasksFeature(SqliteTaskStore store, TaskExecutor executor) {
        this.store = store;
        this.executor = executor;
    }

    @Override
    public Set<String> methods() {
        return Set.of("tasks/get", "tasks/update", "tasks/cancel", "hunting/tasks/find-submission");
    }

    @Override
    public void capabilities(McpSchema.ServerCapabilities.Builder builder) {
        builder.extension(TaskResults.EXTENSION, Map.of());
        builder.extension("io.rfkj.hunting/task-submission", Map.of());
    }

    public static boolean supported(McpRequestContext context) {
        return !"2025-11-25".equals(context.protocolVersion())
                && context.clientCapabilities().extensions() != null
                && context.clientCapabilities().extensions().containsKey(TaskResults.EXTENSION);
    }

    public static void requireSupport(McpRequestContext context) {
        if (!supported(context)) {
            throw McpException.missingClientCapability(McpSchema.ClientCapabilities.builder()
                    .extensions(Map.of(TaskResults.EXTENSION, Map.of())).build());
        }
    }

    public static String owner(McpRequestContext context) {
        Object owner = context.transportContext().get(OWNER_CONTEXT_KEY);
        if (!(owner instanceof String value) || value.isBlank()) {
            throw new McpException(-32603, "Authenticated task authorization context unavailable");
        }
        return value;
    }

    @Override
    public Mono<? extends McpAsyncResponse<? extends McpSchema.Result>> handle(McpRequestContext context, Object raw) {
        return Mono.fromCallable(() -> {
            requireSupport(context);
            if ("hunting/tasks/find-submission".equals(context.method())) {
                if (!(raw instanceof Map<?, ?> lookup) || !(lookup.get("submissionKey") instanceof String key)
                        || key.isBlank() || key.length() > 128) {
                    throw McpException.invalidParams("submissionKey must be a non-blank string of at most 128 characters");
                }
                var found = executor.replaySubmission(owner(context), key);
                if (found == null) throw McpException.invalidParams("Submission not found");
                return McpAsyncResponse.result(found);
            }
            if (!(raw instanceof Map<?, ?> params) || !(params.get("taskId") instanceof String taskId)
                    || taskId.isBlank()) {
                throw McpException.invalidParams("taskId must be a non-empty string");
            }
            validateHeader(context, taskId);
            String owner = owner(context);
            SqliteTaskStore.Entry entry = store.get(taskId, owner);
            if (entry == null) {
                throw McpException.invalidParams("Task not found or expired");
            }
            return switch (context.method()) {
                case "tasks/get" -> McpAsyncResponse.result(TaskResults.detailed(entry, executor.isExecuting(taskId)));
                case "tasks/cancel" -> {
                    executor.cancel(taskId, owner);
                    yield McpAsyncResponse.result(new TaskResults.Acknowledgement());
                }
                case "tasks/update" -> {
                    if (!(params.get("inputResponses") instanceof Map<?, ?> responses)
                            || responses.keySet().stream().anyMatch(key -> !(key instanceof String))) {
                        throw McpException.invalidParams("inputResponses must be an object");
                    }
                    if (responses.entrySet().stream().anyMatch(response ->
                            entry.inputRequests().containsKey(response.getKey())
                                    && !(response.getValue() instanceof Map<?, ?>))) {
                        throw McpException.invalidParams("Outstanding input responses must be objects");
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> inputs = (Map<String, Object>) responses;
                    store.acceptInputResponses(taskId, owner, inputs);
                    yield McpAsyncResponse.result(new TaskResults.Acknowledgement());
                }
                default -> throw new McpException(-32601, "Method not found");
            };
        });
    }

    @Override
    public McpSchema.SubscriptionFilter honouredSubscriptions(McpRequestContext context,
                                                              McpSchema.SubscriptionFilter requested) {
        if (requested.fields().containsKey("taskIds")) {
            requireSupport(context);
        }
        return McpSchema.SubscriptionFilter.EMPTY;
    }

    private static void validateHeader(McpRequestContext context, String taskId) {
        Object raw = context.transportContext().get(McpHeaders.TRANSPORT_CONTEXT_KEY);
        if (raw == McpHeaders.NOT_MIRRORED) {
            return;
        }
        if (!(raw instanceof McpHeaders headers)) {
            throw new McpException(-32603, "Task routing headers unavailable");
        }
        McpHeader name = headers.get("Mcp-Name");
        if (name == null || name.isMalformed() || !taskId.equals(name.value())) {
            throw new McpException(McpSchema.ErrorCodes.HEADER_MISMATCH,
                    "Mcp-Name must match params.taskId");
        }
    }
}
