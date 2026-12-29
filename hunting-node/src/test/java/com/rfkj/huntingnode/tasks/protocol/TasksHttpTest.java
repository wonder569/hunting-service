package com.rfkj.huntingnode.tasks.protocol;

import com.rfkj.huntingnode.HuntingNodeApplication;
import com.rfkj.huntingnode.filter.McpAuthFilter;
import com.rfkj.huntingnode.tasks.execution.TaskExecution;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.ai.mcp.modern.InMemorySyncToolRepository;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcModernServerTransport;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Real embedded HTTP server, production configuration/filter/extractor, SDK dispatcher and SQLite worker. */
@Timeout(30)
class TasksHttpTest {
    private static final String ENDPOINT = "/tasks-http-test/mcp";
    private static final String ECHO = "http-test-echo";
    private static final Map<String, Object> CAPABILITIES = Map.of(
            "extensions", Map.of(TaskResults.EXTENSION, Map.of()));
    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();
    private static final AtomicInteger IDS = new AtomicInteger();
    private static ConfigurableApplicationContext context;
    private static Path directory;
    private static HttpClient client;
    private static URI endpoint;

    @BeforeAll
    static void startNode() throws Exception {
        directory = Files.createTempDirectory("hunting-tasks-http-");
        try {
            // Command-line properties override application.yml AND ambient NODE_* environment settings.
            context = new SpringApplicationBuilder(HuntingNodeApplication.class).run(
                    "--server.address=127.0.0.1", "--server.port=0",
                    "--spring.ai.mcp.server.protocol=MODERN",
                    "--spring.ai.mcp.server.modern.mcp-endpoint=" + ENDPOINT,
                    "--spring.ai.mcp.server.capabilities.tool=true",
                    "--spring.ai.mcp.server.capabilities.resource=true",
                    "--hunting.tasks.database=" + directory.resolve("tasks.sqlite"),
                    "--hunting.tasks.tools=" + ECHO,
                    "--hunting.tasks.poll-interval-ms=10",
                    "--hunting.tasks.execution-timeout-ms=10000",
                    "--hunting.tools.source.enabled=false", "--hunting.tools.poll.enabled=false",
                    "--hunting.tools.webhook.enabled=false",
                    "--app.browser.idle-evict-enabled=false",
                    "--hunting.artifacts.upload.enabled=false",
                    "--hunting.artifacts.local-dir=" + directory.resolve("artifacts"));
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            assertTrue(port > 0);
            assertNotEquals(9011, port, "Must not use the existing node's port");
            endpoint = URI.create("http://127.0.0.1:" + port + ENDPOINT);
            client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                    .version(HttpClient.Version.HTTP_1_1).build();
            context.getBean(InMemorySyncToolRepository.class).add(McpSyncTool.of(
                    McpSchema.Tool.builder(ECHO, Map.of("type", "object", "properties",
                            Map.of("message", Map.of("type", "string")), "required", List.of("message"))).build(),
                    (requestContext, request) -> {
                        // Fail the task if the real filter -> extractor -> transport context chain is broken.
                        assertEquals("node-shared-credential",
                                requestContext.transportContext().get(TasksFeature.OWNER_CONTEXT_KEY));
                        assertInstanceOf(McpHeaders.class,
                                requestContext.transportContext().get(McpHeaders.TRANSPORT_CONTEXT_KEY));
                        assertNotNull(TaskExecution.current(), "Echo must run through the task executor");
                        return McpSyncResponse.result(McpSchema.CallToolResult.builder()
                                .addContent(McpSchema.TextContent.builder(
                                        (String) request.arguments().get("message")).build()).build());
                    }));
        } catch (Exception | AssertionError failure) {
            try {
                stopNode();
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @AfterAll
    static void stopNode() throws Exception {
        try {
            if (client != null) {
                client.close();
                client = null;
            }
        } finally {
            try {
                if (context != null) {
                    context.close();
                    context = null;
                }
            } finally {
                if (directory != null && Files.exists(directory)) {
                    try (var paths = Files.walk(directory)) {
                        for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                            Files.delete(path);
                        }
                    }
                }
            }
        }
    }

    @Test
    void productionBeansDiscoverToolsAndResourcesRemainAssembled() throws Exception {
        assertEquals(1, context.getBeansOfType(McpServer.class).size());
        assertSame(context.getBean("tasksMcpServer"), context.getBean(McpServer.class));
        assertNotNull(context.getBean("taskAuthorizationContext", McpTransportContextExtractor.class));
        assertNotNull(context.getBean(McpAuthFilter.class));
        assertNotNull(context.getBean(WebMvcModernServerTransport.class));
        Map<String, Object> discovered = result(rpc("server/discover", Map.of(), CAPABILITIES));
        Map<String, Object> capabilities = object(discovered.get("capabilities"));
        assertEquals(Map.of(), object(capabilities.get("extensions")).get(TaskResults.EXTENSION));
        assertEquals(Map.of(), object(capabilities.get("extensions")).get("io.rfkj.hunting/task-submission"));
        assertTrue(capabilities.containsKey("tools"));
        assertTrue(capabilities.containsKey("resources"));
        List<?> tools = assertInstanceOf(List.class, result(rpc("tools/list", Map.of(), CAPABILITIES)).get("tools"));
        assertTrue(tools.stream().map(TasksHttpTest::object)
                .anyMatch(tool -> "health-check".equals(tool.get("name"))), "Built-in tool must survive custom server");
        assertTrue(tools.stream().map(TasksHttpTest::object).anyMatch(tool -> ECHO.equals(tool.get("name"))));
        List<?> templates = assertInstanceOf(List.class,
                result(rpc("resources/templates/list", Map.of(), CAPABILITIES)).get("resourceTemplates"));
        assertTrue(templates.stream().map(TasksHttpTest::object)
                .anyMatch(template -> "hunting-artifact:///{fileName}".equals(template.get("uriTemplate"))),
                "Production artifact resource template must survive custom server");
    }

    @Test
    void httpToolCallCreatesTaskAndGetPollsToCompleted() throws Exception {
        String taskId = createTask("HTTP echo round trip");
        Map<String, Object> completed = awaitCompleted(taskId);
        assertEquals("complete", completed.get("resultType"));
        Map<String, Object> output = object(completed.get("result"));
        assertEquals("HTTP echo round trip", object(((List<?>) output.get("content")).getFirst()).get("text"));
        assertNotEquals(Boolean.TRUE, output.get("isError"));
    }

    @Test
    void httpSubmissionKeyIsForwardedAndFirstArgumentsWin() throws Exception {
        Map<String, Object> meta = Map.of(TaskToolsFeature.SUBMISSION_KEY, "http-echo-submission");
        Map<String, Object> first = result(rpc("tools/call", Map.of("name", ECHO, "_meta", meta,
                "arguments", Map.of("message", "first")), CAPABILITIES));
        Map<String, Object> duplicate = result(rpc("tools/call", Map.of("name", ECHO, "_meta", meta,
                "arguments", Map.of("message", "duplicate")), CAPABILITIES));
        String taskId = assertInstanceOf(String.class, first.get("taskId"));
        assertEquals("task", duplicate.get("resultType"));
        assertEquals(taskId, duplicate.get("taskId"));
        assertEquals(taskId, result(rpc("hunting/tasks/find-submission",
                Map.of("submissionKey", "http-echo-submission"), CAPABILITIES)).get("taskId"));
        Map<String, Object> output = object(awaitCompleted(taskId).get("result"));
        assertEquals("first", object(((List<?>) output.get("content")).getFirst()).get("text"));
    }

    @Test
    void missingExtensionIsRejectedPerRequestWithoutLeakingPriorCapabilities() throws Exception {
        String taskId = createTask("capabilities are request-local");
        Map<String, Object> params = Map.of("taskId", taskId, "inputResponses", Map.of());
        for (String method : List.of("tasks/get", "tasks/update", "tasks/cancel")) {
            assertError(400, -32021, rpc(method, params, Map.of()));
        }
        assertEquals("completed", awaitCompleted(taskId).get("status"));
        assertError(400, -32021, rpc("tasks/get", params, Map.of()));
    }

    @Test
    void mismatchedOrMissingRoutingHeadersAreRejected() throws Exception {
        String taskId = createTask("header checks");
        Map<String, Object> params = Map.of("taskId", taskId);
        assertError(400, -32020, send("tasks/get", params, CAPABILITIES, "12345678", "tasks/get", "wrong-task"));
        assertError(400, -32020, send("tasks/get", params, CAPABILITIES, "12345678", "tasks/get", null));
        assertError(400, -32020, send("tasks/get", params, CAPABILITIES, "12345678", "tasks/cancel", taskId));
        assertError(400, -32020, send("tasks/get", params, CAPABILITIES, "12345678", null, taskId));
        assertError(400, -32020, send("tools/call", Map.of("name", ECHO, "arguments", Map.of("message", "no")),
                CAPABILITIES, "12345678", "tools/call", "wrong-tool"));
        assertEquals("completed", awaitCompleted(taskId).get("status"));
    }

    @Test
    void configuredCustomEndpointIsProtectedByRealAuthFilter() throws Exception {
        assertNotEquals("/mcp", endpoint.getPath());
        assertEquals(401, send("server/discover", Map.of(), CAPABILITIES, null, "server/discover", null).statusCode());
        assertEquals(401, send("server/discover", Map.of(), CAPABILITIES, "invalid", "server/discover", null).statusCode());
        assertEquals("complete", result(rpc("server/discover", Map.of(), CAPABILITIES)).get("resultType"));
    }

    private static String createTask(String message) throws Exception {
        Map<String, Object> created = result(rpc("tools/call",
                Map.of("name", ECHO, "arguments", Map.of("message", message)), CAPABILITIES));
        assertEquals("task", created.get("resultType"));
        assertEquals("working", created.get("status"));
        String id = assertInstanceOf(String.class, created.get("taskId"));
        assertFalse(id.isBlank());
        return id;
    }

    private static Map<String, Object> awaitCompleted(String taskId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Map<String, Object> last;
        do {
            last = result(rpc("tasks/get", Map.of("taskId", taskId), CAPABILITIES));
            if ("completed".equals(last.get("status"))) {
                return last;
            }
            assertFalse(List.of("failed", "cancelled").contains(last.get("status")), "Unexpected terminal task: " + last);
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Task did not complete: " + last);
    }

    private static HttpResponse<String> rpc(String method, Map<String, Object> params,
                                             Map<String, Object> capabilities) throws Exception {
        Object name = params.containsKey("taskId") ? params.get("taskId") : params.get("name");
        return send(method, params, capabilities, "12345678", method, name instanceof String value ? value : null);
    }

    private static HttpResponse<String> send(String method, Map<String, Object> params,
            Map<String, Object> capabilities, String token, String methodHeader, String nameHeader) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(params);
        Map<String, Object> meta = new LinkedHashMap<>();
        if (params.get("_meta") instanceof Map<?, ?> extra) {
            extra.forEach((key, value) -> meta.put((String) key, value));
        }
        meta.put(McpSchema.MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION);
        meta.put(McpSchema.MetaKeys.CLIENT_CAPABILITIES, capabilities);
        body.put("_meta", meta);
        int id = IDS.incrementAndGet();
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", McpSchema.LATEST_PROTOCOL_VERSION);
        if (token != null) request.header("X-MCP-Token", token);
        if (methodHeader != null) request.header("Mcp-Method", methodHeader);
        if (nameHeader != null) request.header("Mcp-Name", nameHeader);
        HttpResponse<String> response = client.send(request.POST(HttpRequest.BodyPublishers.ofString(
                JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", body))))
                .build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 401) {
            Map<String, Object> envelope = parse(response);
            assertEquals("2.0", envelope.get("jsonrpc"));
            assertEquals(id, ((Number) envelope.get("id")).intValue(), "Response must correlate with HTTP request");
        }
        return response;
    }

    private static Map<String, Object> result(HttpResponse<String> response) throws IOException {
        assertEquals(200, response.statusCode(), response.body());
        Map<String, Object> envelope = parse(response);
        assertFalse(envelope.containsKey("error"), response.body());
        return object(envelope.get("result"));
    }

    private static void assertError(int status, int code, HttpResponse<String> response) throws IOException {
        assertEquals(status, response.statusCode(), response.body());
        Map<String, Object> envelope = parse(response);
        assertEquals(code, ((Number) object(envelope.get("error")).get("code")).intValue(), response.body());
        assertNull(envelope.get("result"));
    }

    private static Map<String, Object> parse(HttpResponse<String> response) throws IOException {
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"),
                "Expected JSON HTTP response: " + response.statusCode() + " " + response.body());
        return object(JSON.readValue(response.body(), Map.class));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return (Map<String, Object>) assertInstanceOf(Map.class, value);
    }
}
