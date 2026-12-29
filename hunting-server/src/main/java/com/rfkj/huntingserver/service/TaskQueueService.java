package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.dto.TaskAttemptRequest;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.scheduling.TaskDispatcher;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 服务端任务队列的入队、查询与任务状态汇总。
 *
 * <p>入队只保存“执行意图”，真正的账号/节点选择、工具调用、超时与重试由
 * {@link TaskDispatcher} 完成；脚本只需要 enqueue，不必自己处理节点独占。</p>
 */
@Service
public class TaskQueueService {

    private final TaskAttemptRepo attempts;
    private final TaskRepo tasks;
    private final ChannelRepo channels;
    private final ObjectMapper mapper = new ObjectMapper();

    public TaskQueueService(TaskAttemptRepo attempts,
                            TaskRepo tasks,
                            ChannelRepo channels) {
        this.attempts = attempts;
        this.tasks = tasks;
        this.channels = channels;
    }

    @Transactional
    public TaskAttempt enqueue(TaskAttemptRequest request) {
        if (request == null) {
            throw ApiException.badRequest("执行段请求不能为空");
        }
        String taskId = trim(request.taskId());
        if (taskId == null) {
            throw ApiException.badRequest("taskId 不能为空");
        }
        Task task = tasks.lockByTaskId(taskId);
        if (task == null) {
            throw ApiException.notFound("任务不存在：" + taskId);
        }
        if (collectionStopped(task)) {
            throw ApiException.conflict("寻人任务已停止：" + taskId);
        }
        if (attempts.findByTaskIdOrderByIdAsc(taskId).stream()
                .anyMatch(a -> TaskAttemptStatus.NEEDS_REVIEW.equals(a.getStatus()))) {
            throw ApiException.conflict("请先核实本任务中结果未知的执行段");
        }
        if (request.channelId() == null) {
            throw ApiException.badRequest("channelId 不能为空");
        }
        if (!channels.existsById(request.channelId())) {
            throw ApiException.notFound("渠道不存在：" + request.channelId());
        }
        String toolName = trim(request.toolName());
        if (toolName == null) {
            throw ApiException.badRequest("toolName 不能为空");
        }
        if (toolName.length() > 255) {
            throw ApiException.badRequest("toolName 长度不能超过 255");
        }

        String jobKey = trim(request.jobKey());
        if (jobKey == null) {
            jobKey = "job-" + UUID.randomUUID();
        }
        if (jobKey.length() > 128) {
            throw ApiException.badRequest("jobKey 长度不能超过 128");
        }
        if (attempts.existsByJobKey(jobKey)) {
            throw ApiException.conflict("jobKey 已存在：" + jobKey);
        }

        String argumentsPayload;
        try {
            argumentsPayload = mapper.writeValueAsString(
                    request.arguments() == null ? Map.of() : request.arguments());
        } catch (JsonProcessingException e) {
            throw ApiException.badRequest("arguments 无法序列化为 JSON");
        }

        TaskAttempt attempt = new TaskAttempt();
        attempt.setTaskId(taskId);
        attempt.setChannelId(request.channelId());
        attempt.setToolName(toolName);
        attempt.setArgumentsPayload(argumentsPayload);
        attempt.setJobKey(jobKey);
        attempt.setPriority(request.priority() == null ? 0 : request.priority());
        attempt.setStatus(TaskAttemptStatus.QUEUED);
        attempt.setSubmitCount(0);
        attempt.setQueuedAt(Instant.now());
        TaskAttempt saved = attempts.save(attempt);
        if (!TaskCancelService.managed(task) && !"REJECT".equals(task.getTaskStatus())) {
            task.setTaskStatus("RUNNING");
        }
        return saved;
    }

    public static boolean collectionStopped(Task task) {
        return TaskCancelService.managed(task) && (TaskCancelService.notStartedStopReason(task, Instant.now()) != null
                || !("PENDING".equals(task.getTaskStatus()) || "RUNNING".equals(task.getTaskStatus())));
    }

    @Transactional
    public void stopNotStartedCollection(String taskId) {
        if (collectionStopped(tasks.lockByTaskId(taskId))) {
            attempts.stopNotStartedCollection(taskId, Instant.now());
        }
    }

    @Transactional
    public void resolveReview(Long id, String status, String reason) {
        if (!List.of(TaskAttemptStatus.FAILED, TaskAttemptStatus.CANCELLED).contains(status == null ? "" : status)
                || reason == null || reason.isBlank() || reason.length() > 1000) {
            throw ApiException.badRequest("核实后只能结案为 FAILED 或 CANCELLED，并须填写不超过 1000 字的核实依据");
        }
        String taskId = findById(id).getTaskId();
        var task = tasks.lockByTaskId(taskId);
        if (attempts.resolveReview(id, status, reason.strip(), Instant.now()) == 0) {
            throw ApiException.conflict("执行段不处于待核实状态");
        }
        if (TaskCancelService.requested(task)) {
            var current = tasks.lockByTaskId(taskId);
            current.setLastFulfillAt(null);
        }
        rollupTaskStatus(taskId);
    }

    @Transactional(readOnly = true)
    public PageResult<TaskAttempt> page(Map<String, String> params) {
        String taskId = PageSupport.text(params, "taskId");
        String status = PageSupport.text(params, "status");
        String toolName = PageSupport.text(params, "toolName");
        Integer channelId = PageSupport.integer(params, "channelId");
        Integer nodeId = PageSupport.integer(params, "nodeId");
        Specification<TaskAttempt> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("taskId"), taskId);
            PageSupport.addLike(cb, predicates, root.get("toolName"), toolName);
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (channelId != null) {
                predicates.add(cb.equal(root.get("channelId"), channelId));
            }
            if (nodeId != null) {
                predicates.add(cb.equal(root.get("nodeId"), nodeId));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(attempts.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public TaskAttempt findById(Long id) {
        return attempts.findById(id)
                .orElseThrow(() -> ApiException.notFound("任务执行段不存在：" + id));
    }

    @Transactional(readOnly = true)
    public List<TaskAttempt> findByTaskId(String taskId) {
        return attempts.findByTaskIdOrderByIdAsc(taskId);
    }

    /**
     * 按执行段汇总业务任务状态：还有排队/活动执行段 → RUNNING，
     * 全部成功 → SUCCESS，存在失败或取消 → FAILED。
     *
     * <p>只改 {@code taskStatus}，不覆盖 {@code resultPayload}（结果由业务执行器写入）；
     * 已被人工/风控置为 REJECT 的任务不再回写。</p>
     */
    @Transactional
    public void rollupTaskStatus(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return;
        }
        Task task = tasks.lockByTaskId(taskId);
        // An attempt only produces a collection result; the orchestrator owns the MQ task's
        // progress and all parent transitions (including completion and cancellation).
        if (task == null || "REJECT".equals(task.getTaskStatus()) || TaskCancelService.managed(task)) {
            return;
        }
        List<TaskAttempt> all = attempts.findByTaskIdOrderByIdAsc(taskId);
        if (all.isEmpty()) {
            return;
        }
        boolean pending = false;
        boolean needsReview = false;
        boolean failed = false;
        for (TaskAttempt attempt : all) {
            String status = attempt.getStatus();
            if (TaskAttemptStatus.QUEUED.equals(status) || TaskAttemptStatus.ACTIVE.contains(status)) {
                pending = true;
            } else if (TaskAttemptStatus.NEEDS_REVIEW.equals(status)) {
                needsReview = true;
            } else if (TaskAttemptStatus.FAILED.equals(status) || TaskAttemptStatus.CANCELLED.equals(status)) {
                failed = true;
            }
        }
        String status = needsReview ? TaskAttemptStatus.NEEDS_REVIEW : pending ? "RUNNING" : (failed ? "FAILED" : "SUCCESS");
        if (!status.equals(task.getTaskStatus())) {
            task.setTaskStatus(status);
            tasks.save(task);
        }
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
