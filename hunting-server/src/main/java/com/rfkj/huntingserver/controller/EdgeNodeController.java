package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.service.EdgeNodeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/edge-nodes")
public class EdgeNodeController {

    private final EdgeNodeService edgeNodeService;

    public EdgeNodeController(EdgeNodeService edgeNodeService) {
        this.edgeNodeService = edgeNodeService;
    }

    @GetMapping
    public PageResult<EdgeNode> page(@RequestParam Map<String, String> params) {
        return edgeNodeService.page(params);
    }

    @GetMapping("/{id}")
    public EdgeNode detail(@PathVariable Integer id) {
        return edgeNodeService.findById(id);
    }

    @PostMapping
    public EdgeNode create(@RequestBody EdgeNode edgeNode) {
        return edgeNodeService.create(edgeNode);
    }

    @PutMapping("/{id}")
    public EdgeNode update(@PathVariable Integer id, @RequestBody EdgeNode edgeNode) {
        return edgeNodeService.update(id, edgeNode);
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) {
        edgeNodeService.delete(id);
        return Map.of("success", true);
    }
}
