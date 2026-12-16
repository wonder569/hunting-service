package com.rfkj.huntingserver.scheduling;

import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.List;
import java.util.Map;

/**
 * Groovy 定时任务可见的 MCP Server 资源管理入口。
 *
 * <p>节点（{@code t_edge_node}）在这里被当作 MCP Server 资源管理：可以查询节点清单，
 * 以及节点暴露的 tools、resources、resource templates、prompts。实际协议连接由本次
 * 执行创建的 {@link NodeMcpClients} 负责，脚本执行结束后连接随之关闭。</p>
 *
 * <p>服务参数可以是节点 ID、节点名称，或 {@link #servers()} 返回的节点对象。</p>
 */
public class McpServerResourceManager {

    private final NodeMcpClients clients;
    private final EdgeNodeRepo nodes;

    public McpServerResourceManager(NodeMcpClients clients, EdgeNodeRepo nodes) {
        this.clients = clients;
        this.nodes = nodes;
    }

    /**
     * 当前可用的 MCP Server 清单，不包含节点 API Key。
     */
    public List<Map<String, Object>> servers() {
        return clients.nodes();
    }

    public List<McpSchema.Tool> listTools(Object server) {
        return clients.listToolDefinitions(resolveNodeId(server));
    }

    public List<McpSchema.Resource> listResources(Object server) {
        return clients.listResources(resolveNodeId(server));
    }

    public List<McpSchema.ResourceTemplate> listResourceTemplates(Object server) {
        return clients.listResourceTemplates(resolveNodeId(server));
    }

    public McpSchema.ReadResourceResult readResource(Object server, String uri) {
        return clients.readResource(resolveNodeId(server), uri);
    }

    public List<McpSchema.Prompt> listPrompts(Object server) {
        return clients.listPrompts(resolveNodeId(server));
    }

    public McpSchema.GetPromptResult getPrompt(Object server,
                                               String name,
                                               Map<String, Object> arguments) {
        return clients.getPrompt(resolveNodeId(server), name, arguments);
    }

    public Object callTool(Object server, String toolName, Map<String, Object> arguments) {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("MCP 工具名称不能为空");
        }
        return clients.callTool(resolveNodeId(server), toolName.trim(), arguments);
    }

    private int resolveNodeId(Object server) {
        if (server == null) {
            throw new IllegalArgumentException("MCP Server 参数不能为空，请传节点 ID 或节点名称");
        }
        if (server instanceof Number number) {
            int nodeId = number.intValue();
            if (!nodes.existsById(nodeId)) {
                throw new IllegalArgumentException("节点不存在：" + nodeId);
            }
            return nodeId;
        }
        if (server instanceof CharSequence textValue) {
            String text = textValue.toString().trim();
            if (text.isEmpty()) {
                throw new IllegalArgumentException("MCP Server 名称不能为空");
            }
            EdgeNode node = nodes.findFirstByNodeName(text);
            if (node != null) {
                return node.getId();
            }
            try {
                int nodeId = Integer.parseInt(text);
                if (nodes.existsById(nodeId)) {
                    return nodeId;
                }
            } catch (NumberFormatException ignored) {
                // 不是数字时继续按名称不存在处理。
            }
            throw new IllegalArgumentException("节点不存在：" + text);
        }
        if (server instanceof EdgeNode node) {
            return node.getId();
        }
        if (server instanceof Map<?, ?> nodeMap) {
            Object id = nodeMap.get("id");
            if (id != null) {
                return resolveNodeId(id);
            }
            Object name = nodeMap.get("name");
            if (name != null) {
                return resolveNodeId(name.toString());
            }
        }
        throw new IllegalArgumentException("MCP Server 参数必须是节点 ID、节点名称或 servers() 返回的节点对象");
    }
}
