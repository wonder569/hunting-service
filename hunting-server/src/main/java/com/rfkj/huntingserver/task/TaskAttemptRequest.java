package com.rfkj.huntingserver.task;

import java.util.Map;

/**
 * 入队请求：业务任务执行器决定“在哪个渠道、调用哪个节点工具、带什么参数”，
 * 队列负责选择该渠道下当前空闲的账号/节点并执行。
 */
public record TaskAttemptRequest(String taskId,
                                 Integer channelId,
                                 String toolName,
                                 Map<String, Object> arguments,
                                 String jobKey,
                                 Integer priority) {
}
