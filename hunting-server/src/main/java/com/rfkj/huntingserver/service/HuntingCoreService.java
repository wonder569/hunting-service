package com.rfkj.huntingserver.service;


import org.springframework.stereotype.Service;

@Service
public class HuntingCoreService {

    public void runTask(String taskId, String traceId, String payload) {
        // Implement the logic to run the task here
        // For example, you can log the task details or perform any necessary operations
        // 任务分发到 寻人 发布岗位 聊天数据处理
        System.out.println("Running task with ID: " + taskId);
        System.out.println("Trace ID: " + traceId);
        System.out.println("Payload: " + payload);
    }
    
}
