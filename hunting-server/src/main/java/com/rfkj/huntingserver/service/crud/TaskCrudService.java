package com.rfkj.huntingserver.service.crud;

import com.rfkj.huntingserver.dto.TaskForm;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TaskCrudService {

    private final TaskRepo taskRepo;

    @Transactional(readOnly = true)
    public TaskForm detail(Integer id) {
        return TaskForm.of(findById(id));
    }

    public TaskForm create(TaskForm form) {
        String taskId = CrudValidation.requireText(form.taskId(), "任务ID");
        if (taskRepo.existsByTaskId(taskId)) {
            throw ApiException.conflict("任务ID已存在：" + taskId);
        }
        Task task = new Task();
        apply(task, form, taskId);
        return TaskForm.of(taskRepo.save(task));
    }

    public TaskForm update(Integer id, TaskForm form) {
        Task task = findById(id);
        String taskId = CrudValidation.requireText(form.taskId(), "任务ID");
        if (taskRepo.existsByTaskIdAndIdNot(taskId, id)) {
            throw ApiException.conflict("任务ID已存在：" + taskId);
        }
        apply(task, form, taskId);
        return TaskForm.of(taskRepo.save(task));
    }

    public void delete(Integer id) {
        taskRepo.delete(findById(id));
    }

    private Task findById(Integer id) {
        return taskRepo.findById(id)
                .orElseThrow(() -> ApiException.notFound("任务不存在，可能已被删除"));
    }

    private void apply(Task task, TaskForm form, String taskId) {
        task.setTaskId(taskId);
        task.setTraceId(CrudValidation.normalize(form.traceId()));
        task.setIdempotencyKey(CrudValidation.normalize(form.idempotencyKey()));
        task.setTaskType(CrudValidation.normalize(form.taskType()));
        task.setTaskStatus(CrudValidation.normalize(form.taskStatus()));
        task.setTargetCount(CrudValidation.nonNegative(form.targetCount(), 0, "目标数量"));
        task.setFoundCount(CrudValidation.nonNegative(form.foundCount(), 0, "已找到数量"));
        task.setUploadedCount(CrudValidation.nonNegative(form.uploadedCount(), 0, "已上传数量"));
        task.setParamsPayload(CrudValidation.normalize(form.paramsPayload()));
        task.setResultPayload(CrudValidation.normalize(form.resultPayload()));
    }
}
