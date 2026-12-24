package com.rfkj.huntingnode.tasks.execution;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;

public final class TaskExecution {
    private static final ThreadLocal<TaskExecution> CURRENT = new ThreadLocal<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String taskId;
    private final String owner;
    private final SqliteTaskStore store;
    private final McpRequestContext context;
    private final long deadline;

    TaskExecution(String taskId, String owner, SqliteTaskStore store, McpRequestContext context, long deadline) {
        this.taskId = taskId;
        this.owner = owner;
        this.store = store;
        this.context = context;
        this.deadline = deadline;
    }

    static void bind(TaskExecution execution) {
        CURRENT.set(execution);
    }

    static void clear() {
        CURRENT.remove();
    }

    public static TaskExecution current() {
        return CURRENT.get();
    }

    public String taskId() {
        return taskId;
    }

    public void checkCancelled() {
        if (System.nanoTime() >= deadline) {
            throw new McpException(-32603, "Task execution deadline exceeded");
        }
        if (Thread.currentThread().isInterrupted() || store.isCancelRequested(taskId)) {
            throw new CancellationException("Task cancellation requested");
        }
        if (store.get(taskId, owner) == null) {
            throw new CancellationException("Task expired");
        }
    }

    public Map<String, Object> requestInput(Map<String, McpSchema.InputRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new IllegalArgumentException("Input requests must not be empty");
        }
        Map<String, String> keys = new LinkedHashMap<>();
        Map<String, Object> pending = new LinkedHashMap<>();
        requests.forEach((key, request) -> {
            requireCapability(request);
            String unique = UUID.randomUUID().toString();
            keys.put(key, unique);
            pending.put(unique, JSON.convertValue(request, new TypeReference<Map<String, Object>>() {}));
        });
        checkCancelled();
        if (!store.setInputRequests(taskId, pending)) {
            throw new CancellationException("Task is no longer active");
        }
        Map<String, Object> answered = new LinkedHashMap<>();
        while (true) {
            checkCancelled();
            answered.putAll(store.takeInputResponses(taskId));
            if (answered.keySet().containsAll(keys.values())) {
                Map<String, Object> result = new LinkedHashMap<>();
                keys.forEach((key, unique) -> result.put(key, answered.get(unique)));
                return result;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException("Task interrupted");
            }
        }
    }

    private void requireCapability(McpSchema.InputRequest request) {
        McpSchema.ClientCapabilities declared = context.clientCapabilities();
        McpSchema.ClientCapabilities.Builder required = McpSchema.ClientCapabilities.builder();
        boolean available;
        switch (request.method()) {
            case "elicitation/create" -> {
                boolean url = request instanceof McpSchema.ElicitInputRequest elicit
                        && elicit.params() instanceof McpSchema.ElicitUrlRequest;
                available = url ? declared.supportsElicitationUrl() : declared.supportsElicitationForm();
                required.elicitation(new McpSchema.ClientCapabilities.Elicitation(
                        url ? null : new McpSchema.ClientCapabilities.Elicitation.Form(),
                        url ? new McpSchema.ClientCapabilities.Elicitation.Url() : null));
            }
            case "sampling/createMessage" -> {
                available = declared.supportsSampling();
                required.sampling();
            }
            case "roots/list" -> {
                available = declared.supportsRoots();
                required.roots();
            }
            default -> throw McpException.invalidParams("Unsupported task input method: " + request.method());
        }
        if (!available) {
            throw McpException.missingClientCapability(required.build());
        }
    }
}
