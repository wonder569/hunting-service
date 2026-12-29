package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpFeature;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import reactor.core.publisher.Mono;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class TaskToolsFeature implements McpFeature {
    public static final String SUBMISSION_KEY = "hunting/submissionKey";

    private final ToolsFeature delegate;
    private final McpSyncToolRepository repository;
    private final McpJsonMapper mapper;
    private final JsonSchemaValidator validator;
    private final long listTtl;
    private final McpSchema.CacheScope cacheScope;
    private final TaskExecutor executor;
    private final Set<String> tools;

    public TaskToolsFeature(McpSyncToolRepository repository, McpJsonMapper mapper, JsonSchemaValidator validator,
                            long listTtl, McpSchema.CacheScope cacheScope, TaskExecutor executor, Set<String> tools) {
        this.repository = repository;
        this.mapper = mapper;
        this.validator = validator;
        this.listTtl = listTtl;
        this.cacheScope = cacheScope;
        this.executor = executor;
        this.tools = Set.copyOf(tools);
        this.delegate = ToolsFeature.ofSync(repository, mapper, validator, listTtl, cacheScope);
    }

    @Override
    public Set<String> methods() {
        return delegate.methods();
    }

    @Override
    public Set<String> inputRequiredMethods() {
        return delegate.inputRequiredMethods();
    }

    @Override
    public void capabilities(McpSchema.ServerCapabilities.Builder builder) {
        delegate.capabilities(builder);
    }

    @Override
    public Mono<? extends McpAsyncResponse<? extends McpSchema.Result>> handle(McpRequestContext context, Object params) {
        if (!"tools/call".equals(context.method())) {
            return delegate.handle(context, params);
        }
        String key = null;
        if (context.meta().containsKey(SUBMISSION_KEY)) {
            if (!(context.meta().get(SUBMISSION_KEY) instanceof String value) || value.isBlank() || value.length() > 128) {
                return Mono.error(McpException.invalidParams(SUBMISSION_KEY + " must be a non-blank string of at most 128 characters"));
            }
            key = value;
            if (context.isRetry()) {
                return Mono.error(McpException.invalidParams(SUBMISSION_KEY + " is only valid on initial tools/call"));
            }
            TasksFeature.requireSupport(context);
        }
        if (!(params instanceof Map<?, ?> raw) || !(raw.get("name") instanceof String name)
                || (key != null && name.isBlank())) {
            return key == null ? delegate.handle(context, params)
                    : Mono.error(McpException.invalidParams("name must be a non-blank string"));
        }
        if ("health-check".equals(name) || !(tools.contains("*") || tools.contains(name))
                || !TasksFeature.supported(context) || context.isRetry()) {
            return key == null ? delegate.handle(context, params)
                    : Mono.error(McpException.invalidParams(SUBMISSION_KEY + " requires a Tasks-wrapped tool"));
        }
        String owner = key == null ? null : TasksFeature.owner(context);
        if (key != null) {
            // The first request wins even if the tool is no longer in the repository.
            TaskResults.TaskResult prior = executor.replaySubmission(owner, key);
            if (prior != null) {
                return Mono.just(McpAsyncResponse.result(prior));
            }
        }
        McpSyncTool tool = repository.find(context, name);
        if (tool == null) {
            return key == null ? delegate.handle(context, params)
                    : Mono.error(McpException.invalidParams("Unknown tool: " + name));
        }
        ToolsFeature snapshot = ToolsFeature.ofSync(new McpSyncToolRepository() {
            @Override
            public ToolsPage list(McpRequestContext ctx, String cursor) {
                return repository.list(ctx, cursor);
            }
            @Override
            public McpSyncTool find(McpRequestContext ctx, String requested) {
                return name.equals(requested) ? tool : null;
            }
        }, mapper, validator, listTtl, cacheScope);
        @SuppressWarnings("unchecked")
        Map<String, Object> original = mapper.convertValue(params, Map.class);
        String submissionKey = key;
        return Mono.fromCallable(() -> McpAsyncResponse.result(executor.submit(
                owner == null ? TasksFeature.owner(context) : owner, context, submissionKey,
                continuation -> {
                    Map<String, Object> next = new LinkedHashMap<>(original);
                    next.putAll(continuation);
                    return snapshot.handle(context, next);
                })));
    }
}
