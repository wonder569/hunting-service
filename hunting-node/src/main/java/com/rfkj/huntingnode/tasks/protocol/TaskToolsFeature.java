package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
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
        if (!"tools/call".equals(context.method()) || !(params instanceof Map<?, ?> raw)
                || !(raw.get("name") instanceof String name) || "health-check".equals(name)
                || !(tools.contains("*") || tools.contains(name)) || !TasksFeature.supported(context)
                || context.isRetry()) {
            return delegate.handle(context, params);
        }
        McpSyncTool tool = repository.find(context, name);
        if (tool == null) {
            return delegate.handle(context, params);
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
        return Mono.fromCallable(() -> McpAsyncResponse.result(executor.submit(TasksFeature.owner(context), context,
                continuation -> {
                    Map<String, Object> next = new LinkedHashMap<>(original);
                    next.putAll(continuation);
                    return snapshot.handle(context, next);
                })));
    }
}
