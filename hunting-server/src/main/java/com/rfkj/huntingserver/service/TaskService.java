package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.dto.PageResult;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.web.ApiException;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 任务的后台查询与基础维护。任务状态流转由后续的任务执行模块负责，
 * 本服务不修改 taskStatus、计数等执行字段。
 */
@Service
public class TaskService {

    private final TaskRepo taskRepo;

    private final ObjectMapper objectMapper = new ObjectMapper();



    public TaskService(TaskRepo taskRepo) {
        this.taskRepo = taskRepo;
    }

    @Transactional(readOnly = true)
    public PageResult<Task> page(Map<String, String> params) {
        String traceId = PageSupport.text(params, "traceId");
        String taskId = PageSupport.text(params, "taskId");
        String taskType = PageSupport.text(params, "taskType");
        String taskStatus = PageSupport.text(params, "taskStatus");
        String callbackBlockedStatus = PageSupport.text(params, "callbackBlockedStatus");
        Specification<Task> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            PageSupport.addLike(cb, predicates, root.get("traceId"), traceId);
            PageSupport.addLike(cb, predicates, root.get("taskId"), taskId);
            if (taskType != null) {
                predicates.add(cb.equal(root.get("taskType"), taskType));
            }
            if (taskStatus != null) {
                predicates.add(cb.equal(root.get("taskStatus"), taskStatus));
            }
            if (callbackBlockedStatus != null) {
                predicates.add(cb.equal(root.get("callbackBlockedStatus"), callbackBlockedStatus));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        };
        return PageSupport.pageResult(taskRepo.findAll(spec, PageSupport.pageRequest(params)));
    }

    @Transactional(readOnly = true)
    public Task findById(Integer id) {
        return taskRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("任务不存在，可能已被删除"));
    }

    @Transactional
    public Task create(Task task) {
        if (task == null) {
            throw ApiException.badRequest("任务信息不能为空");
        }
        if (task.getMqRequestKey() != null || task.getCallbackBlockedStatus() != null
                || task.getCallbackBlockedReason() != null || task.isCallbackRefreshPending()) {
            throw ApiException.badRequest("MQ 寻人任务及其回调状态不可由通用接口创建");
        }
        String taskId = task.getTaskId() == null ? "" : task.getTaskId().trim();
        if (taskId.isEmpty()) {
            throw ApiException.badRequest("任务 ID 不能为空");
        }
        if (taskRepo.existsByTaskId(taskId)) {
            throw ApiException.conflict("任务 ID 已存在：" + taskId);
        }
        return taskRepo.save(task);
    }

    @Transactional
    public Task update(Integer id, Task input) {
        Task existing = lockExisting(id);
        if (input == null) {
            throw ApiException.badRequest("任务信息不能为空");
        }
        if (TaskCancelService.managed(existing) && ((input.getTaskId() != null
                && !existing.getTaskId().equals(input.getTaskId().trim())) || (input.getParamsPayload() != null
                && !Objects.equals(existing.getParamsPayload(), input.getParamsPayload())))) {
            throw ApiException.conflict("不可修改 MQ 寻人任务的业务 ID 或原始条件");
        }
        if (input.getTaskId() != null) {
            String taskId = input.getTaskId().trim();
            if (taskId.isEmpty()) {
                throw ApiException.badRequest("任务 ID 不能为空");
            }
            if (taskRepo.existsByTaskIdAndIdNot(taskId, id)) {
                throw ApiException.conflict("任务 ID 已存在：" + taskId);
            }
            existing.setTaskId(taskId);
        }
        if (input.getTraceId() != null) {
            existing.setTraceId(input.getTraceId());
        }
        if (input.getParamsPayload() != null) {
            existing.setParamsPayload(input.getParamsPayload());
        }
        if (input.getResultPayload() != null) {
            existing.setResultPayload(input.getResultPayload());
        }
        return taskRepo.save(existing);
    }

    @Transactional
    public void delete(Integer id) {
        Task existing = lockExisting(id);
        if (TaskCancelService.managed(existing)) {
            throw ApiException.conflict("不可删除 MQ 寻人任务及其回传对账记录");
        }
        taskRepo.delete(existing);
    }

    private Task lockExisting(Integer id) {
        Task task = taskRepo.lockById(id);
        if (task == null) {
            throw ApiException.notFound("任务不存在，可能已被删除");
        }
        return task;
    }

    /**
     * 按业务任务 ID 读取原始结果文本。
     */
    @Transactional(readOnly = true)
    public String read(String taskId) {
        return requireTask(taskId).getResultPayload();
    }

    /**
     * 按数据库主键读取原始结果文本。
     */
    @Transactional(readOnly = true)
    public String read(Integer id) {
        return requireTask(id).getResultPayload();
    }

    /**
     * 按业务任务 ID 读取结果；如果结果是 JSON 则解析成对象，否则返回原始文本。
     */
    @Transactional(readOnly = true)
    public Object readJson(String taskId) {
        return readJson(requireTask(taskId));
    }

    @Transactional(readOnly = true)
    public List<Task> findOpenHuntingTasks() {
        return taskRepo.findOpenHuntingTasks(java.time.Instant.now());
    }

    @Transactional(readOnly = true)
    public JsonNode readHuntingCondition(String taskId) {
        Task task = requireTask(taskId);
        if (task.getMqRequestKey() == null || !"COLLECT".equals(task.getTaskType()) || task.getParamsPayload() == null) {
            throw ApiException.badRequest("任务不包含 MQ 寻人条件");
        }
        try {
            return objectMapper.readTree(task.getParamsPayload()).path("payload").path("hunting_condition");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("已受理寻人任务的参数无法读取", e);
        }
    }

    /**
     * 按数据库主键读取结果；如果结果是 JSON 则解析成对象，否则返回原始文本。
     */
    @Transactional(readOnly = true)
    public Object readJson(Integer id) {
        return readJson(requireTask(id));
    }

    /**
     * 按业务任务 ID 写入结果。字符串按原样保存，Map/List 等对象序列化为 JSON 后保存。
     *
     * @return 实际保存的结果文本
     */
    @Transactional
    public String write(String taskId, Object result) {
        return saveResult(requireTask(taskId), result);
    }

    /**
     * 按数据库主键写入结果。字符串按原样保存，Map/List 等对象序列化为 JSON 后保存。
     */
    @Transactional
    public String write(Integer id, Object result) {
        return saveResult(requireTask(id), result);
    }

    private Object readJson(Task task) {
        String payload = task.getResultPayload();
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(payload, Object.class);
        } catch (Exception e) {
            return payload;
        }
    }

    private String saveResult(Task task, Object result) {
        String payload;
        if (result == null) {
            payload = null;
        } else if (result instanceof CharSequence text) {
            payload = text.toString();
        } else {
            try {
                payload = objectMapper.writeValueAsString(result);
            } catch (Exception e) {
                throw new IllegalArgumentException("任务结果无法序列化为 JSON", e);
            }
        }
        task.setResultPayload(payload);
        taskRepo.save(task);
        return payload;
    }

    private Task requireTask(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            throw ApiException.badRequest("任务 ID 不能为空");
        }
        String normalized = taskId.trim();
        Task task = taskRepo.findByTaskId(normalized);
        if (task == null) {
            throw ApiException.notFound("任务不存在：" + normalized);
        }
        return task;
    }

    private Task requireTask(Integer id) {
        if (id == null) {
            throw ApiException.badRequest("任务主键不能为空");
        }
        return taskRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("任务不存在：" + id));
    }
}
