package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.NodeToolItem;
import com.rfkj.huntingserver.dto.NodeToolSyncResult;
import com.rfkj.huntingserver.dto.NodeToolsView;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.scheduling.NodeMcpClients;
import com.rfkj.huntingserver.web.ApiException;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 节点工具管理服务：读取节点实时注册的 MCP 工具，并触发全量脚本同步。
 */
@Service
public class NodeToolService {

    private final EdgeNodeRepo nodes;
    private final NodeMcpClients nodeMcpClients;
    private final GroovyToolSyncService toolSyncService;

    public NodeToolService(EdgeNodeRepo nodes,
                           NodeMcpClients nodeMcpClients,
                           GroovyToolSyncService toolSyncService) {
        this.nodes = nodes;
        this.nodeMcpClients = nodeMcpClients;
        this.toolSyncService = toolSyncService;
    }

    public NodeToolsView listTools(Integer nodeId) {
        EdgeNode node = nodes.findById(nodeId)
                .orElseThrow(() -> ApiException.notFound("节点不存在，可能已被删除"));
        List<NodeToolItem> tools;
        try {
            tools = new ArrayList<>();
            for (McpSchema.Tool tool : nodeMcpClients.listToolDefinitions(nodeId)) {
                tools.add(new NodeToolItem(tool.name(), tool.title(), tool.description(),
                        tool.inputSchema(), isSystemTool(tool.name())));
            }
            tools.sort((left, right) -> {
                int bySystem = Boolean.compare(left.system(), right.system());
                if (bySystem != 0) {
                    return bySystem;
                }
                String leftName = left.name() == null ? "" : left.name();
                String rightName = right.name() == null ? "" : right.name();
                return leftName.compareToIgnoreCase(rightName);
            });
        } catch (Exception e) {
            throw ApiException.badGateway("读取节点工具失败（节点：" + node.getNodeName()
                    + "，URL：" + node.getNodeUrl() + "）：" + message(e));
        }
        return new NodeToolsView(nodeId, node.getNodeName(), node.getNodeUrl(), tools, Instant.now());
    }

    public NodeToolSyncResult syncTools(Integer nodeId) {
        return toolSyncService.syncAllToNode(nodeId);
    }

    private static boolean isSystemTool(String name) {
        return name != null && (name.startsWith("node_job_") || "hello-check".equals(name));
    }

    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String rootText = root.getMessage();
        if (rootText == null || rootText.isBlank()) {
            rootText = root.getClass().getSimpleName();
        }
        String top = throwable.getMessage();
        if (top == null || top.isBlank()) {
            return rootText;
        }
        if (root == throwable || top.contains(rootText)) {
            return top;
        }
        return top + "（根因：" + rootText + "）";
    }
}
