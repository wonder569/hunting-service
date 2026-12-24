package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.controller.NodeInspectorController;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.scheduling.GroovySchedulerProperties;
import com.rfkj.huntingserver.web.ApiException;
import com.rfkj.huntingserver.web.ApiExceptionHandler;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.modern.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class NodeInspectorServiceTest {
    private static final String TOKEN = "private-inspector-test-key";
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private EdgeNodeRepo nodes;
    private EdgeNode node;
    private GroovySchedulerProperties properties;
    private NodeInspectorService service;
    private MockMvc mvc;
    private java.util.concurrent.ExecutorService serverExecutor;
    private final AtomicReference<Headers> headers = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> verb = new AtomicReference<>();
    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private String response = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"resultType\":\"task\",\"taskId\":\"t1\",\"futureField\":{\"x\":true}}}";
    private int status = 200;
    private boolean stall;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(serverExecutor);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            headers.set(exchange.getRequestHeaders());
            path.set(exchange.getRequestURI().toString());
            verb.set(exchange.getRequestMethod());
            sent.set(json.readTree(exchange.getRequestBody()));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (status == 307) {
                exchange.getResponseHeaders().set("Location", "/redirect-target");
            }
            try {
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, stall ? 0 : bytes.length);
                if (stall) {
                    exchange.getResponseBody().write('{');
                    exchange.getResponseBody().flush();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    exchange.getResponseBody().write(bytes);
                }
            } finally {
                exchange.close();
            }
        });
        server.start();
        node = new EdgeNode();
        node.setId(7);
        node.setNodeUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/base/");
        node.setEndpoint("https://unused.invalid");
        node.setApiKey(TOKEN);
        nodes = mock(EdgeNodeRepo.class);
        when(nodes.findById(7)).thenReturn(Optional.of(node));
        properties = new GroovySchedulerProperties();
        properties.setNodeMcpEndpoint("/modern");
        service = new NodeInspectorService(nodes, properties);
        mvc = MockMvcBuilders.standaloneSetup(new NodeInspectorController(service))
                .setControllerAdvice(new ApiExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        server.stop(0);
        serverExecutor.shutdownNow();
        service.close();
    }

    @Test
    void controllerRoutesRawEnvelopesAndKeepsTaskAndSecretsOut() throws Exception {
        String body = """
                {"method":"tools/call","params":{"name":"browser","arguments":{"x":1},
                "_meta":{"mrtr":{"state":"keep"},"io.modelcontextprotocol/protocolVersion":"old"}},
                "capabilities":{"tasks":{},"experimental":{"future":true}}}
                """;
        var rest = mvc.perform(post("/api/edge-nodes/7/inspector/request")
                .contentType("application/json").content(body)).andReturn().getResponse();
        assertEquals(200, rest.getStatus());
        JsonNode result = json.readTree(rest.getContentAsString());
        assertEquals("task", result.at("/response/result/resultType").asText());
        assertEquals("t1", result.at("/response/result/taskId").asText());
        assertTrue(result.at("/response/result/futureField/x").asBoolean());
        assertEquals(sent.get(), result.get("request"));
        assertEquals(200, result.get("status").asInt());
        assertTrue(result.get("durationMs").asLong() >= 0);
        assertFalse(rest.getContentAsString().contains(TOKEN));
        assertFalse(rest.getContentAsString().contains("X-MCP-Token"));
        assertEquals("/base/modern", path.get());
        assertEquals("POST", verb.get());
        assertEquals("application/json", headers.get().getFirst("Accept"));
        assertEquals("application/json", headers.get().getFirst("Content-Type"));
        assertEquals(TOKEN, headers.get().getFirst("X-MCP-Token"));
        assertNull(headers.get().getFirst("X-API-Key"));
        assertNull(headers.get().getFirst("Authorization"));
        assertEquals("tools/call", headers.get().getFirst("Mcp-Method"));
        assertEquals("browser", headers.get().getFirst("Mcp-Name"));
        assertEquals(McpSchema.LATEST_PROTOCOL_VERSION, headers.get().getFirst("MCP-Protocol-Version"));
        JsonNode meta = sent.get().at("/params/_meta");
        assertEquals(McpSchema.LATEST_PROTOCOL_VERSION, meta.get(McpSchema.MetaKeys.PROTOCOL_VERSION).asText());
        assertTrue(meta.get(McpSchema.MetaKeys.CLIENT_CAPABILITIES).at("/experimental/future").asBoolean());
        assertEquals("keep", meta.at("/mrtr/state").asText());
        assertEquals(1, calls.get());
        verify(nodes).findById(7);
        verifyNoMoreInteractions(nodes);
    }

    @Test
    void allWhitelistedMethodsMirrorNamesAndCarryMetadata() {
        for (String method : List.of("server/discover", "tools/list", "tools/call", "resources/list",
                "resources/templates/list", "resources/read", "prompts/list", "prompts/get",
                "tasks/get", "tasks/update", "tasks/cancel")) {
            String key = switch (method) {
                case "tools/call", "prompts/get" -> "name";
                case "resources/read" -> "uri";
                case "tasks/get", "tasks/update", "tasks/cancel" -> "taskId";
                default -> null;
            };
            service.request(7, Map.of("method", method, "params", key == null ? Map.of() : Map.of(key, "target")));
            assertEquals(method, headers.get().getFirst("Mcp-Method"));
            assertEquals(key == null ? null : "target", headers.get().getFirst("Mcp-Name"));
            assertTrue(sent.get().at("/params/_meta").get(McpSchema.MetaKeys.CLIENT_CAPABILITIES).isObject());
        }
        assertEquals(11, calls.get());
    }

    @Test
    void unicodeNameUsesModernBase64Header() {
        service.request(7, Map.of("method", "prompts/get", "params", Map.of("name", "中文")));
        assertEquals("=?base64?5Lit5paH?=", headers.get().getFirst("Mcp-Name"));
        assertEquals("中文", sent.get().at("/params/name").asText());
    }

    @Test
    void protocolErrorIsRest200WithOriginalHttpStatusAndNoRetry() throws Exception {
        status = 400;
        response = "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32022,\"message\":\"unsupported\",\"data\":{\"supported\":[\"old\"]}}}";
        var rest = mvc.perform(post("/api/edge-nodes/7/inspector/request")
                .contentType("application/json").content("{\"method\":\"server/discover\"}"))
                .andReturn().getResponse();
        assertEquals(200, rest.getStatus());
        JsonNode result = json.readTree(rest.getContentAsString());
        assertEquals(400, result.get("status").asInt());
        assertEquals(json.readTree(response), result.get("response"));
        assertEquals(1, calls.get());
    }

    @Test
    void redirectIsNeverFollowed() {
        status = 307;
        var result = service.request(7, Map.of("method", "tools/list"));
        assertEquals(307, result.status());
        assertEquals(1, calls.get());
        assertEquals("/base/modern", path.get());
    }

    @Test
    void rejectsInvalidMethodsObjectsAndMissingRequiredParamsBeforeNodeLookup() {
        for (Map<String, Object> input : List.<Map<String, Object>>of(Map.of(), Map.of("method", "initialize"),
                Map.of("method", 2), Map.of("method", "subscriptions/listen"),
                Map.of("method", "tools/list", "params", List.of()),
                Map.of("method", "tools/list", "capabilities", "bad"),
                Map.of("method", "tools/list", "params", Map.of("_meta", 1)),
                Map.of("method", "tools/call"), Map.of("method", "prompts/get", "params", Map.of("name", " ")),
                Map.of("method", "resources/read"), Map.of("method", "tasks/get"),
                Map.of("method", "tasks/update"), Map.of("method", "tasks/cancel"),
                Map.of("method", "tools/list", "url", "http://127.0.0.1/"),
                Map.of("method", "tools/list", "headers", Map.of("X-MCP-Token", "bad")))) {
            assertEquals(400, assertThrows(ApiException.class, () -> service.request(7, input)).getStatus());
        }
        Map<String, Object> explicitNull = new LinkedHashMap<>();
        explicitNull.put("method", "tools/list");
        explicitNull.put("capabilities", null);
        assertEquals(400, assertThrows(ApiException.class, () -> service.request(7, explicitNull)).getStatus());
        assertEquals(0, calls.get());
        verifyNoInteractions(nodes);
    }

    @Test
    void controllerRejectsMalformedBoundaryInput() throws Exception {
        for (String body : List.of("{}", "{\"method\":\"bad\"}", "{\"method\":\"tools/list\",\"params\":[]}",
                "{\"method\":\"tools/list\",\"capabilities\":null}", "[]", "null", "{")) {
            assertEquals(400, mvc.perform(post("/api/edge-nodes/7/inspector/request")
                    .contentType("application/json").content(body)).andReturn().getResponse().getStatus(), body);
        }
        assertEquals(0, calls.get());
    }

    @Test
    void invalidJsonAndNonObjectResponsesBecome502() {
        for (String invalid : List.of("not-json", "[]", "null", "42", "\"text\"", "{} {}", "")) {
            response = invalid;
            assertEquals(502, assertThrows(ApiException.class,
                    () -> service.request(7, Map.of("method", "tools/list"))).getStatus(), invalid);
        }
        assertEquals(7, calls.get());
    }

    @Test
    void requestSizeIsLimitedInUtf8BytesBeforeNetwork() {
        var input = Map.<String, Object>of("method", "tools/call", "params",
                Map.of("name", "tool", "arguments", Map.of("data", "中".repeat(90_000))));
        assertEquals(413, assertThrows(ApiException.class, () -> service.request(7, input)).getStatus());
        verifyNoInteractions(nodes);
        assertEquals(0, calls.get());
    }

    @Test
    void responseSizeIsBounded() {
        response = "{\"data\":\"" + "a".repeat(NodeInspectorService.MAX_RESPONSE_BYTES) + "\"}";
        assertEquals(502, assertThrows(ApiException.class,
                () -> service.request(7, Map.of("method", "tools/list"))).getStatus());
        assertEquals(1, calls.get());
    }

    @Test
    void nodeConfigurationErrorsDoNotExposeSecrets() {
        assertEquals(404, assertThrows(ApiException.class,
                () -> service.request(8, Map.of("method", "tools/list"))).getStatus());
        for (String url : List.of("not-a-url", "file:///tmp/test", "http://user:secret@127.0.0.1/", "http://127.0.0.1/?x=1")) {
            node.setNodeUrl(url);
            ApiException error = assertThrows(ApiException.class,
                    () -> service.request(7, Map.of("method", "tools/list")));
            assertEquals(400, error.getStatus());
            assertFalse(error.getMessage().contains(url));
            assertFalse(error.getMessage().contains(TOKEN));
        }
        assertEquals(0, calls.get());
    }

    @Test
    void invalidTokenIsSanitized() {
        node.setApiKey(TOKEN + "\r\nInjected: bad");
        ApiException error = assertThrows(ApiException.class,
                () -> service.request(7, Map.of("method", "tools/list")));
        assertEquals(400, error.getStatus());
        assertFalse(error.getMessage().contains(TOKEN));
        assertEquals(0, calls.get());
    }

    @Test
    void stalledResponseBodyHasTotalTimeoutAndNoRetry() {
        stall = true;
        properties.setMcpRequestTimeoutSeconds(1);
        long start = System.nanoTime();
        assertEquals(504, assertThrows(ApiException.class,
                () -> service.request(7, Map.of("method", "tools/list"))).getStatus());
        assertTrue(System.nanoTime() - start < java.time.Duration.ofSeconds(5).toNanos());
        assertEquals(1, calls.get());
    }

    @Test
    void interruptionRestoresFlag() {
        Thread.currentThread().interrupt();
        try {
            assertEquals(502, assertThrows(ApiException.class,
                    () -> service.request(7, Map.of("method", "tools/list"))).getStatus());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void connectionFailureUsesApiExceptionWithoutRetry() {
        server.stop(0);
        ApiException error = assertThrows(ApiException.class,
                () -> service.request(7, Map.of("method", "tools/list")));
        assertEquals(502, error.getStatus());
        assertFalse(error.getMessage().contains(TOKEN));
        assertEquals(0, calls.get());
    }
}
