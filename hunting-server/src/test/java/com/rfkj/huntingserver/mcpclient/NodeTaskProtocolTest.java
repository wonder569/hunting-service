package com.rfkj.huntingserver.mcpclient;

import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.service.ArtifactService;
import io.modelcontextprotocol.modern.JsonRpc;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpTransportRequest;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NodeTaskProtocolTest {
    @Test
    void deadlineStatusDoesNotReleaseNodeWhileItsWorkerIsStillExecuting() {
        String message = "Task execution deadline exceeded; external side effects may have occurred";
        assertFalse(new NodeMcpClients.NodeTaskStatus("failed", message, null, null).terminal());
        assertFalse(new NodeMcpClients.NodeTaskStatus("failed", message, null, true).terminal());
        assertTrue(new NodeMcpClients.NodeTaskStatus("failed", message, null, false).terminal());
    }

    @Test
    void submitsWithTasksCapabilityAndCancelsOnlyExactNodeAssignedId() {
        var transport = mock(HttpClientMcpTransport.class);
        var manager = mock(McpClient.class);
        var accounts = mock(AccountRepo.class);
        var channels = mock(ChannelRepo.class);
        var account = new Account();
        account.setAccountNumber("account");
        account.setRelateEdgeNode(7);
        account.setRelateChannel(3);
        var channel = new Channel();
        channel.setChannelUrl("https://example.invalid");
        when(accounts.findById(2)).thenReturn(Optional.of(account));
        when(channels.findById(3)).thenReturn(Optional.of(channel));
        when(manager.transportForNode(7)).thenReturn(transport);
        var calls = new ArrayList<McpTransportRequest>();
        when(transport.exchange(any())).thenAnswer(call -> {
            McpTransportRequest request = call.getArgument(0);
            calls.add(request);
            var result = switch (request.method()) {
                case "tools/call", "hunting/tasks/find-submission" ->
                        Map.of("resultType", "task", "taskId", "node-task-13", "status", "working");
                case "tasks/cancel" -> Map.of("resultType", "complete");
                case "tasks/get" -> Map.of("resultType", "complete", "taskId", "node-task-13", "status", "cancelled");
                default -> throw new AssertionError(request.method());
            };
            return Flux.just(JsonRpc.JSONRPCResponse.result(request.message().id(), result));
        });
        var client = new NodeMcpClients(mock(EdgeNodeRepo.class), accounts, channels, manager, mock(ArtifactService.class));
        var submitted = client.submitTask(7, 2, "collect", Map.of("account", "must-not-win"), "stable-key");
        assertEquals(submitted.id(), client.findSubmittedTask(7, "stable-key").id());
        client.cancelTask(7, submitted.id());
        assertTrue(client.getTask(7, submitted.id()).terminal());
        assertEquals(List.of("tools/call", "hunting/tasks/find-submission", "tasks/cancel", "tasks/get"),
                calls.stream().map(McpTransportRequest::method).toList());
        assertEquals("collect", calls.getFirst().name());
        assertEquals("stable-key", assertInstanceOf(Map.class, calls.get(1).message().params()).get("submissionKey"));
        assertEquals("node-task-13", calls.get(2).name());
        for (McpTransportRequest request : calls) {
            var params = assertInstanceOf(Map.class, request.message().params());
            var meta = assertInstanceOf(Map.class, params.get("_meta"));
            assertEquals(McpSchema.LATEST_PROTOCOL_VERSION, meta.get(McpSchema.MetaKeys.PROTOCOL_VERSION));
            assertEquals(Map.of("extensions", Map.of("io.modelcontextprotocol/tasks", Map.of())),
                    meta.get(McpSchema.MetaKeys.CLIENT_CAPABILITIES));
        }
        var submitParams = assertInstanceOf(Map.class, calls.getFirst().message().params());
        assertEquals("account", assertInstanceOf(Map.class, submitParams.get("arguments")).get("account"));
        assertEquals("stable-key", assertInstanceOf(Map.class, submitParams.get("_meta")).get("hunting/submissionKey"));
        assertEquals("node-task-13", assertInstanceOf(Map.class, calls.get(2).message().params()).get("taskId"));
    }
}
