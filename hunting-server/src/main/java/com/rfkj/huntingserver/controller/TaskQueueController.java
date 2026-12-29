package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.dto.TaskAttemptRequest;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.service.TaskQueueService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 服务端任务队列的管理入口：查看执行段、向队列补充执行段。
 * 实际调度由 {@code TaskDispatcher} 在后台完成。
 */
@RestController
@RequestMapping("/api/task-attempts")
public class TaskQueueController {

    private final TaskQueueService taskQueueService;

    public TaskQueueController(TaskQueueService taskQueueService) {
        this.taskQueueService = taskQueueService;
    }

    @GetMapping
    public PageResult<TaskAttempt> page(@RequestParam Map<String, String> params) {
        return taskQueueService.page(params);
    }

    @GetMapping("/{id}")
    public TaskAttempt detail(@PathVariable Long id) {
        return taskQueueService.findById(id);
    }

    @PostMapping
    public TaskAttempt enqueue(@RequestBody TaskAttemptRequest request) {
        return taskQueueService.enqueue(request);
    }

    public record ReviewResolution(String status, String reason) { }

    @PostMapping("/{id}/review-resolution")
    public Map<String, Boolean> resolveReview(@PathVariable Long id, @RequestBody ReviewResolution resolution) {
        taskQueueService.resolveReview(id, resolution.status(), resolution.reason());
        return Map.of("success", true);
    }

    @GetMapping("/by-task/{taskId}")
    public List<TaskAttempt> byTask(@PathVariable String taskId) {
        return taskQueueService.findByTaskId(taskId);
    }
}
