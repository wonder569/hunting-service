package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.dto.ScheduledTaskForm;
import com.rfkj.huntingserver.entity.ScheduledTask;
import com.rfkj.huntingserver.entity.ScheduledTaskLog;
import com.rfkj.huntingserver.service.ScheduledTaskService;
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
@RequestMapping("/api/scheduled-tasks")
public class ScheduledTaskController {

    private final ScheduledTaskService service;

    public ScheduledTaskController(ScheduledTaskService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ScheduledTask> page(@RequestParam Map<String, String> params) {
        return service.page(params);
    }

    @GetMapping("/{id}")
    public ScheduledTask detail(@PathVariable Integer id) {
        return service.detail(id);
    }

    @PostMapping
    public ScheduledTask create(@RequestBody ScheduledTaskForm form) {
        return service.save(null, form);
    }

    @PutMapping("/{id}")
    public ScheduledTask update(@PathVariable Integer id, @RequestBody ScheduledTaskForm form) {
        return service.save(id, form);
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) {
        service.delete(id);
        return Map.of("success", true);
    }

    @PostMapping("/{id}/toggle")
    public ScheduledTask toggle(@PathVariable Integer id) {
        return service.toggle(id);
    }

    @PostMapping("/{id}/run")
    public Map<String, Boolean> run(@PathVariable Integer id) {
        service.runNow(id);
        return Map.of("queued", true);
    }

    @GetMapping("/{id}/logs")
    public PageResult<ScheduledTaskLog> logs(@PathVariable Integer id,
                                             @RequestParam Map<String, String> params) {
        return service.logs(id, params);
    }
}
