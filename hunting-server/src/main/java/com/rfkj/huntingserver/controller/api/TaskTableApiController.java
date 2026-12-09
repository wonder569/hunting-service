package com.rfkj.huntingserver.controller.api;

import com.rfkj.huntingserver.dto.DataTableRequest;
import com.rfkj.huntingserver.dto.DataTableResponse;
import com.rfkj.huntingserver.dto.TaskDto;
import com.rfkj.huntingserver.service.table.TaskTableService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/api/dt/tasks")
@RequiredArgsConstructor
public class TaskTableApiController {

    private final TaskTableService taskTableService;

    @GetMapping
    public DataTableResponse<TaskDto> list(@RequestParam Map<String, String> params) {
        return taskTableService.search(DataTableRequest.of(params));
    }
}
