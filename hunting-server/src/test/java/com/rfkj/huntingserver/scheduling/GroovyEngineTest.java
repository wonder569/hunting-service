package com.rfkj.huntingserver.scheduling;

import org.junit.jupiter.api.Test;
import java.io.StringWriter;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroovyEngineTest {
    private final GroovyEngine engine = new GroovyEngine();
    private ScheduledGroovyTask task(String source) {
        var task = new ScheduledGroovyTask(); task.setId(1); task.setTitle("测试任务");
        task.setParamsJson("{\"keyword\":\"中文\"}"); task.setScriptContent(source); return task;
    }
    @Test void injectsContextAndPreservesUtf8Output() throws Exception {
        var clients = new TaskMcpClients(new SchedulerMcpProperties());
        var output = new StringWriter();
        var result = engine.execute(task("println params.keyword; return [id: task.id, title: task.title, servers: mcpClient.names().size(), alias: mcpClient.is(mcpClients)]"), clients, output);
        assertTrue(output.toString().contains("中文"));
        assertEquals(Map.of("id", 1, "title", "测试任务", "servers", 0, "alias", true), result);
    }
    @Test void routesCallsToDifferentMcpServers() throws Exception {
        var clients = mock(TaskMcpClients.class);
        engine.execute(task("mcpClient.callTool('east', 'search', [keyword: params.keyword]); mcpClients.listTools('west')"), clients, new StringWriter());
        verify(clients).callTool("east", "search", Map.of("keyword", "中文"));
        verify(clients).listTools("west");
    }
    @Test void rejectsBadSourceAndInvalidParams() {
        assertThrows(Exception.class, () -> engine.validate("def = broken"));
        assertThrows(Exception.class, () -> engine.validate("class OnlyClass {}"));
        assertThrows(IllegalArgumentException.class, () -> engine.parseParams("[]"));
        assertThrows(IllegalArgumentException.class, () -> engine.parseParams("null"));
        assertEquals(Map.of(), engine.parseParams("{}"));
    }
    @Test void validationDoesNotExecuteScript() {
        assertDoesNotThrow(() -> engine.validate("throw new RuntimeException('not during save')"));
    }
    @Test void outputIsBounded() throws Exception {
        var writer = new ScheduledTaskExecutor.BoundedWriter(); writer.write("x".repeat(100000));
        assertTrue(writer.toString().length() < 65600);
        assertTrue(writer.toString().contains("已截断"));
    }
    @Test void unknownMcpServerFailsClearly() {
        try (var clients = new TaskMcpClients(new SchedulerMcpProperties())) {
            assertThrows(IllegalArgumentException.class, () -> clients.client("missing"));
        }
    }
}
