package com.rfkj.huntingserver.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;


@Data
@NoArgsConstructor
@AllArgsConstructor
public class QueueDTO {
    // STOP_TASK, UPDATE_TASK_PROGRESS, UPLOAD_DATA
    private String eventType;
    private String taskId;
    private JobStatus jobStatus;
    private JobResFile jobResFile;
}
