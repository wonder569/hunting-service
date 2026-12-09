package com.rfkj.huntingserver.service.table;

import com.rfkj.huntingserver.dto.TaskDto;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.repo.TaskRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 任务列表数据源。
 */
@Service
@RequiredArgsConstructor
public class TaskTableService extends AbstractTableService<Task, Integer, TaskRepo, TaskDto> {

    private final TaskRepo taskRepo;

    @Override
    protected TaskRepo repository() {
        return taskRepo;
    }

    @Override
    protected List<String> searchFields() {
        return List.of("traceId", "taskId", "taskType", "taskStatus");
    }

    @Override
    protected Map<String, String> sortableFields() {
        return Map.of(
                "id", "id",
                "traceId", "traceId",
                "taskId", "taskId",
                "taskType", "taskType",
                "taskStatus", "taskStatus",
                "targetCount", "targetCount",
                "foundCount", "foundCount",
                "uploadedCount", "uploadedCount"
        );
    }

    @Override
    protected Map<String, String> filterFields() {
        return Map.of(
                "taskId", "taskId",
                "traceId", "traceId",
                "taskType", "taskType",
                "taskStatus", "taskStatus"
        );
    }

    @Override
    protected Function<Task, TaskDto> mapper() {
        return TaskDto::of;
    }
}
