package com.rfkj.huntingserver.thirdplatfom;

public class McpCallException extends RuntimeException {

    private final String taskId;
    private final String toolName;

    public McpCallException(String taskId, String toolName, String message) {
        super(message + context(taskId, toolName));
        this.taskId = taskId;
        this.toolName = toolName;
    }

    public McpCallException(String taskId, String toolName, String message, Throwable cause) {
        super(message + context(taskId, toolName), cause);
        this.taskId = taskId;
        this.toolName = toolName;
    }

    public String getTaskId() {
        return taskId;
    }

    public String getToolName() {
        return toolName;
    }

    private static String context(String taskId, String toolName) {
        return " [taskId=" + taskId + ", tool=" + toolName + "]";
    }
}
