package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskService extends AbstractCrudService<Task> {
    private final TaskRepo repository;

    public TaskService(TaskRepo repository) {
        super(repository, repository, Task.class, Task::setId,
                "id", "traceId", "taskId", "paramsPayload", "resultPayload");
        this.repository = repository;
    }

    @Transactional
    public void saveReceivedTask(String taskId, String traceId, String payload) {
        if (taskId == null || taskId.isBlank()) {
            throw new IllegalArgumentException("taskId must not be blank");
        }
        if (repository.existsByTaskId(taskId)) {
            return;
        }
        Task task = new Task();
        task.setTaskId(taskId);
        task.setTraceId(traceId);
        task.setParamsPayload(payload);
        repository.save(task);
    }

    @Transactional(readOnly = true)
    public boolean existsByTaskId(String taskId) {
        return repository.existsByTaskId(taskId);
    }
}
