package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.EdgeNodeForm;
import com.rfkj.huntingserver.dto.OptionDto;
import com.rfkj.huntingserver.service.crud.EdgeNodeCrudService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin/api/edge-nodes")
@RequiredArgsConstructor
public class EdgeNodeCommandApiController {

    private final EdgeNodeCrudService edgeNodeCrudService;

    @GetMapping("/options")
    public List<OptionDto> options() {
        return edgeNodeCrudService.options();
    }

    @GetMapping("/{id}")
    public EdgeNodeForm detail(@PathVariable Integer id) {
        return edgeNodeCrudService.detail(id);
    }

    @PostMapping
    public EdgeNodeForm create(@RequestBody EdgeNodeForm form) {
        return edgeNodeCrudService.create(form);
    }

    @PutMapping("/{id}")
    public EdgeNodeForm update(@PathVariable Integer id, @RequestBody EdgeNodeForm form) {
        return edgeNodeCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        edgeNodeCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
