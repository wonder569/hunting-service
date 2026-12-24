package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.service.NodeInspectorService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 使用现有 anyRequest authenticated 规则保护，不接受调用方 URL 或请求头。 */
@RestController
@RequestMapping("/api/edge-nodes/{nodeId}/inspector")
public class NodeInspectorController {
    private final NodeInspectorService inspector;

    public NodeInspectorController(NodeInspectorService inspector) {
        this.inspector = inspector;
    }

    @PostMapping("/request")
    public NodeInspectorService.InspectorResult request(@PathVariable Integer nodeId,
                                                       @RequestBody Map<String, Object> body) {
        return inspector.request(nodeId, body);
    }
}
