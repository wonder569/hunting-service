package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.HuntingUpload;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.service.HuntingFulfillService;
import com.rfkj.huntingserver.service.HuntingFulfillService.UploadReconciliation;
import com.rfkj.huntingserver.service.TaskService;
import com.rfkj.huntingserver.web.ApiException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskService taskService;
    private final HuntingFulfillService fulfill;

    public TaskController(TaskService taskService, HuntingFulfillService fulfill) {
        this.taskService = taskService;
        this.fulfill = fulfill;
    }

    @GetMapping
    public PageResult<Task> page(@RequestParam Map<String, String> params) {
        return taskService.page(params);
    }

    @GetMapping("/{id}")
    public Task detail(@PathVariable Integer id) {
        return taskService.findById(id);
    }

    @PostMapping("/{id}/hunting-callback/retry")
    public Task retryCallback(@PathVariable Integer id) {
        return fulfill.retryBlockedCallback(id);
    }

    @GetMapping("/{id}/hunting-uploads/unknown")
    public List<HuntingUpload> unknownUploads(@PathVariable Integer id, @RequestParam(defaultValue = "0") int page) {
        if (page < 0) {
            throw ApiException.badRequest("页码不能为负数");
        }
        return fulfill.unknownUploads(id, page);
    }

    @PostMapping("/{id}/hunting-uploads/{uploadId}/reconcile")
    public HuntingUpload reconcileUpload(@PathVariable Integer id, @PathVariable Long uploadId,
                                         @RequestBody ReconciliationRequest request, Principal operator) {
        return fulfill.reconcileUpload(id, uploadId, request.action(), request.expectedAttempts(),
                request.assetId(), operator.getName());
    }

    public record ReconciliationRequest(UploadReconciliation action, Integer expectedAttempts, String assetId) {}

    @PostMapping
    public Task create(@RequestBody Task task) {
        return taskService.create(task);
    }

    @PutMapping("/{id}")
    public Task update(@PathVariable Integer id, @RequestBody Task task) {
        return taskService.update(id, task);
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable Integer id) {
        taskService.delete(id);
        return Map.of("success", true);
    }
}
