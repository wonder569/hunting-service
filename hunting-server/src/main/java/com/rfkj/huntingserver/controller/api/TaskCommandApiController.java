package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.TaskForm;
import com.rfkj.huntingserver.service.crud.TaskCrudService;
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

import java.util.Map;

@RestController
@RequestMapping("/admin/api/tasks")
@RequiredArgsConstructor
public class TaskCommandApiController {

    private final TaskCrudService taskCrudService;

    @GetMapping("/{id}")
    public TaskForm detail(@PathVariable Integer id) {
        return taskCrudService.detail(id);
    }

    @PostMapping
    public TaskForm create(@RequestBody TaskForm form) {
        return taskCrudService.create(form);
    }

    @PutMapping("/{id}")
    public TaskForm update(@PathVariable Integer id, @RequestBody TaskForm form) {
        return taskCrudService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Boolean>> delete(@PathVariable Integer id) {
        taskCrudService.delete(id);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
