package com.rfkj.huntingnode.tasks.config;

import com.rfkj.huntingnode.tasks.execution.TaskExecutor;
import com.rfkj.huntingnode.tasks.protocol.TaskToolsFeature;
import com.rfkj.huntingnode.tasks.protocol.TasksFeature;
import com.rfkj.huntingnode.tasks.store.SqliteTaskStore;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.HmacRequestStateCodec;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.RequestStateCodec;
import io.modelcontextprotocol.modern.server.feature.McpChangeFeed;
import io.modelcontextprotocol.modern.server.feature.McpSyncPromptRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncResourceRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.PromptsFeature;
import io.modelcontextprotocol.modern.server.feature.ResourcesFeature;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerModernProperties;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.servlet.function.ServerRequest;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = "protocol", havingValue = "MODERN")
public class TasksConfiguration {
    @Bean(destroyMethod = "close")
    public SqliteTaskStore sqliteTaskStore(
            @Value("${hunting.tasks.database:${user.home}/.hunting/tasks/tasks.sqlite}") String path) {
        return new SqliteTaskStore(Path.of(path));
    }

    @Bean(destroyMethod = "close")
    public TaskExecutor taskExecutor(SqliteTaskStore store,
            @Value("${hunting.tasks.ttl-ms:86400000}") long ttl,
            @Value("${hunting.tasks.poll-interval-ms:1000}") long poll,
            @Value("${hunting.tasks.max-concurrent:16}") int concurrency,
            @Value("${hunting.tasks.execution-timeout-ms:3600000}") long timeout) {
        if (ttl < -1 || poll < 1 || concurrency < 1 || timeout < 1) {
            throw new IllegalArgumentException("Invalid task lifecycle configuration");
        }
        return new TaskExecutor(store, ttl == -1 ? null : ttl, poll, concurrency, Duration.ofMillis(timeout));
    }

    @Bean
    public TaskMaintenance taskMaintenance(TaskExecutor executor) {
        return new TaskMaintenance(executor);
    }

    @Bean
    public McpTransportContextExtractor<ServerRequest> taskAuthorizationContext() {
        return request -> {
            Object principal = request.servletRequest().getAttribute(TasksFeature.OWNER_CONTEXT_KEY);
            if (!(principal instanceof String owner) || owner.isBlank()) {
                throw new IllegalStateException("Authenticated MCP owner missing");
            }
            return McpTransportContext.create(Map.of(TasksFeature.OWNER_CONTEXT_KEY, owner));
        };
    }

    @Bean
    public McpServer tasksMcpServer(@Qualifier("mcpServerJsonMapper") JsonMapper json,
            McpServerProperties properties, McpServerModernProperties modern,
            McpSyncToolRepository tools, ObjectProvider<McpSyncResourceRepository> resources,
            ObjectProvider<McpSyncPromptRepository> prompts, McpChangeFeed changes,
            ObjectProvider<RequestStateCodec> codecs,
            ObjectProvider<McpServerCustomizer<McpServer.Builder>> customizers,
            SqliteTaskStore store, TaskExecutor executor,
            @Value("${hunting.tasks.tools:*}") String taskTools) {
        McpJsonMapper mapper = new JacksonMcpJsonMapper(json);
        Set<String> names = Arrays.stream(taskTools.split(",")).map(String::trim)
                .filter(name -> !name.isEmpty()).collect(Collectors.toSet());
        long ttl = modern.getListTtl().toMillis();
        McpSchema.CacheScope cache = modern.getListCacheScope();
        McpServer.Builder builder = McpServer.builder()
                .serverInfo(McpSchema.Implementation.builder(properties.getName(), properties.getVersion()).build())
                .instructions(properties.getInstructions()).supportedVersions(modern.getSupportedVersions())
                .jsonMapper(mapper)
                .discoverCache(modern.getDiscoverTtl().toMillis(), modern.getDiscoverCacheScope())
                .feature(new TaskToolsFeature(tools, mapper, McpJsonDefaults.getSchemaValidator(), ttl, cache,
                        executor, names))
                .feature(new TasksFeature(store, executor));
        resources.ifAvailable(repository -> builder.feature(ResourcesFeature.ofSync(repository, mapper, ttl, cache)));
        prompts.ifAvailable(repository -> builder.feature(PromptsFeature.ofSync(repository, mapper, ttl, cache)));
        if (modern.isSubscriptions()) {
            builder.subscriptions(changes);
        }
        RequestStateCodec codec = codecs.getIfAvailable();
        if (codec == null) {
            HmacRequestStateCodec.Builder state = HmacRequestStateCodec.builder().jsonMapper(mapper);
            String secret = modern.getRequestStateSecret();
            if (secret != null && !secret.isBlank()) {
                byte[] key = secret.getBytes(StandardCharsets.UTF_8);
                if (key.length < 32) {
                    throw new IllegalArgumentException("MCP request state secret requires at least 32 bytes");
                }
                state.key(key);
            }
            if (modern.getRequestStateTtl() != null) {
                state.ttl(modern.getRequestStateTtl());
            }
            codec = state.build();
        }
        builder.requestStateCodec(codec);
        customizers.orderedStream().forEach(customizer -> customizer.customize(builder));
        return builder.build();
    }

    public static final class TaskMaintenance {
        private final TaskExecutor executor;
        TaskMaintenance(TaskExecutor executor) {
            this.executor = executor;
        }
        @Scheduled(fixedDelayString = "${hunting.tasks.purge-interval-ms:60000}")
        public void purge() {
            executor.maintain();
        }
    }
}
