package com.rfkj.huntingserver.scheduling;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.*;

/** One execution owns its clients; no connection or credential leaks across scripts. */
public class TaskMcpClients implements AutoCloseable {
    private final Map<String, SchedulerMcpProperties.Server> servers;
    private final Map<String, McpSyncClient> clients = new HashMap<>();
    public TaskMcpClients(SchedulerMcpProperties properties) { this.servers = properties.getServers(); }
    public Set<String> names() { return Set.copyOf(servers.keySet()); }
    public synchronized McpSyncClient client(String name) {
        if (clients.containsKey(name)) return clients.get(name);
        var config = servers.get(name);
        if (config == null) throw new IllegalArgumentException("未配置 MCP Server: " + name);
        URI uri = URI.create(config.getUrl());
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null)
            throw new IllegalArgumentException("MCP URL 必须为 HTTP(S) 地址");
        var request = HttpRequest.newBuilder();
        config.getHeaders().forEach(request::header);
        var transport = HttpClientStreamableHttpTransport.builder(config.getUrl())
                .endpoint(config.getEndpoint()).requestBuilder(request)
                .connectTimeout(Duration.ofSeconds(10)).build();
        var timeout = Duration.ofSeconds(Math.max(1, config.getTimeoutSeconds()));
        var client = McpClient.sync(transport).requestTimeout(timeout).initializationTimeout(timeout).build();
        try {
            client.initialize();
            clients.put(name, client);
            return client;
        } catch (RuntimeException e) {
            client.close();
            throw e;
        }
    }
    public McpSchema.ListToolsResult listTools(String server) { return client(server).listTools(); }
    public McpSchema.CallToolResult callTool(String server, String tool, Map<String, Object> arguments) {
        var result = client(server).callTool(new McpSchema.CallToolRequest(tool, arguments));
        if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException("MCP 工具执行失败: " + server + "/" + tool);
        return result;
    }
    @Override public synchronized void close() {
        clients.values().forEach(client -> { try { client.close(); } catch (RuntimeException ignored) { } });
        clients.clear();
    }
}
