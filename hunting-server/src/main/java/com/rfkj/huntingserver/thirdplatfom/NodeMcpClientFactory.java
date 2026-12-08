package com.rfkj.huntingserver.thirdplatfom;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import java.net.URI;
import java.net.http.HttpRequest;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class NodeMcpClientFactory {
    private final ConcurrentHashMap<String, ClientHolder> clients = new ConcurrentHashMap<>();

    /** nodeUrl accepts either an origin or a full MCP endpoint (including proxy prefixes). */
    public McpSyncClient getOrCreate(String nodeUrl, String nodeToken) {
        Assert.hasText(nodeUrl, "nodeUrl must not be empty");
        Assert.hasText(nodeToken, "nodeToken must not be empty");

        URI uri = URI.create(nodeUrl.trim());
        String path = uri.getRawPath();
        String endpoint = path == null || path.isEmpty() || "/".equals(path) ? "/mcp" : path;
        String origin = uri.getScheme() + "://" + uri.getRawAuthority();
        String cacheKey = origin + endpoint;
        String tokenFingerprint = fingerprint(nodeToken.trim());

        ClientHolder holder = clients.computeIfAbsent(cacheKey, ignored -> new ClientHolder());
        synchronized (holder) {
            if (holder.client != null && tokenFingerprint.equals(holder.tokenFingerprint)) {
                return holder.client;
            }

            if (holder.client != null) {
                holder.client.close();
                holder.client = null;
                holder.tokenFingerprint = null;
            }

            var transportBuilder = HttpClientStreamableHttpTransport.builder(origin)
                    .endpoint(endpoint)
                    .connectTimeout(Duration.ofSeconds(10));
            transportBuilder.requestBuilder(HttpRequest.newBuilder()
                    .header("Authorization", "Bearer " + nodeToken.trim()));

            McpSyncClient client = McpClient.sync(transportBuilder.build())
                    .requestTimeout(Duration.ofSeconds(20))
                    .initializationTimeout(Duration.ofSeconds(20))
                    .build();
            try {
                client.initialize();
            } catch (RuntimeException exception) {
                client.close();
                throw exception;
            }

            holder.client = client;
            holder.tokenFingerprint = tokenFingerprint;
            return client;
        }
    }

    @PreDestroy
    public void closeAll() {
        RuntimeException failure = null;
        for (ClientHolder holder : clients.values()) {
            synchronized (holder) {
                if (holder.client == null) {
                    continue;
                }
                try {
                    holder.client.close();
                } catch (RuntimeException exception) {
                    if (failure == null) {
                        failure = exception;
                    } else {
                        failure.addSuppressed(exception);
                    }
                } finally {
                    holder.client = null;
                    holder.tokenFingerprint = null;
                }
            }
        }
        clients.clear();
        if (failure != null) {
            throw failure;
        }
    }

    private static String fingerprint(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static final class ClientHolder {
        private McpSyncClient client;
        private String tokenFingerprint;
    }
}
