package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.AgentPlatformProperties;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway.Progress;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway.ResumeUpload;
import com.rfkj.huntingserver.gateway.HttpAgentPlatformGateway;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AgentPlatformGatewayTest {
    @Test
    void sendsAuthenticatedCallbackAndMultipartWithExactProtocolFields() throws Exception {
        List<Request> requests = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getRawPath();
            String response = path.endsWith("/unknown/candidates") ? "{\"code\":\"0\"}"
                    : path.endsWith("/candidates") ? "{\"code\":0,\"data\":{\"asset_id\":\"asset-1\"}}" : "{\"code\":0}";
            requests.add(new Request(path, exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(bytes);
            }
        });
        server.start();
        try {
            var props = new AgentPlatformProperties();
            props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            props.setApiKey("test-only");
            var gateway = new HttpAgentPlatformGateway(props);
            assertTrue(gateway.callback("task 1", "hunting", new Progress(5, 2, 1), "sample").success());
            var upload = gateway.uploadCandidate("task 1", new ResumeUpload("channel-url", "123", "测试",
                    "candidate-url", "resume.png", "image/png", "original-file".getBytes(StandardCharsets.UTF_8)));
            assertTrue(upload.success());
            assertEquals("asset-1", upload.assetId());
            assertEquals(2, requests.size());
            var callback = requests.getFirst();
            assertEquals("/api/v1/talent-assets/smart-search/tasks/task%201/hunting-callback", callback.path());
            assertEquals("Bearer test-only", callback.authorization());
            assertTrue(callback.body().contains("\"target_count\":5,\"found_count\":2,\"uploaded_count\":1"));
            var multipart = requests.getLast();
            assertEquals("/api/v1/internal/hunting/tasks/task%201/candidates", multipart.path());
            assertEquals("Bearer test-only", multipart.authorization());
            assertTrue(multipart.contentType().startsWith("multipart/form-data; boundary="));
            assertTrue(multipart.body().contains("name=\"source\"\r\n\r\nchannel-url"));
            assertTrue(multipart.body().contains("name=\"external_id\"\r\n\r\n123"));
            assertTrue(multipart.body().contains("name=\"name\"\r\n\r\n测试"));
            assertTrue(multipart.body().contains("name=\"source_url\"\r\n\r\ncandidate-url"));
            assertTrue(multipart.body().contains("name=\"file\"; filename=\"resume.png\"\r\nContent-Type: image/png\r\n\r\noriginal-file"));

            var uncertain = gateway.uploadCandidate("unknown", new ResumeUpload("channel-url", "456", "测试",
                    null, "resume.png", "image/png", new byte[]{1}));
            assertFalse(uncertain.success());
            assertTrue(uncertain.retryable());
        } finally {
            server.stop(0);
        }
    }

    private record Request(String path, String authorization, String contentType, String body) {}
}
