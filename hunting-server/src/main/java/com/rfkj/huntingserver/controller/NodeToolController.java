package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.NodeToolsView;
import com.rfkj.huntingserver.dto.NodeToolSyncResult;
import com.rfkj.huntingserver.service.NodeToolService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端查看节点实时工具并触发工具脚本同步。 */
@RestController
@RequestMapping("/api/edge-nodes/{nodeId}/tools")
public class NodeToolController {

    private final NodeToolService nodeToolService;

    public NodeToolController(NodeToolService nodeToolService) {
        this.nodeToolService = nodeToolService;
    }

    @GetMapping
    public NodeToolsView list(@PathVariable Integer nodeId) {
        return nodeToolService.listTools(nodeId);
    }

    @PostMapping("/sync")
    public NodeToolSyncResult sync(@PathVariable Integer nodeId) {
        return nodeToolService.syncTools(nodeId);
    }
}
