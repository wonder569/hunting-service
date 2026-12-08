package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.service.TaskService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tasks")
public class TaskController extends AbstractCrudController<Task> {
    public TaskController(TaskService service) {
        super(service);
    }
}
