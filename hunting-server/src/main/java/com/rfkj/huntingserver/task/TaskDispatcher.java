package com.rfkj.huntingserver.task;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.scheduling.NodeJobBusyException;
import com.rfkj.huntingserver.scheduling.NodeJobRejectedException;
import com.rfkj.huntingserver.scheduling.NodeMcpClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 服务端任务队列调度器。
 *
 * <p>当前部署按单调度器实现：进程内锁保证一轮调度不会重叠。若部署多个服务端实例，
 * 必须使用 leader 或数据库原子抢占；节点侧的单执行槽和 {@code NODE_BUSY} 是最后防线，
 * 不能替代服务端队列的单所有者约束。</p>
 */
@Component
public class TaskDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TaskDispatcher.class);

    private final TaskAttemptRepo attempts;
    private final AccountRepo accounts;
    private final EdgeNodeRepo nodes;
    private final NodeMcpClients nodeClients;
    private final TaskQueueProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ReentrantLock tickLock = new ReentrantLock();

    public TaskDispatcher(TaskAttemptRepo attempts,
                          AccountRepo accounts,
                          EdgeNodeRepo nodes,
                          NodeMcpClients nodeClients,
                          TaskQueueProperties properties) {
        this.attempts = attempts;
        this.accounts = accounts;
        this.nodes = nodes;
        this.nodeClients = nodeClients;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.task-queue.dispatch-interval-ms:5000}",
            initialDelayString = "${app.task-queue.initial-delay-ms:10000}")
    public void tick() {
        if (!tickLock.tryLock()) {
            return;
        }
        try {
            List<TaskAttempt> active = attempts.findByStatusIn(TaskAttemptStatus.ACTIVE);
            if (active.isEmpty() && attempts.countByStatus(TaskAttemptStatus.QUEUED) == 0) {
                return;
            }
            for (TaskAttempt attempt : active) {
                try {
                    pollAttempt(attempt);
                } catch (Exception e) {
                    log.warn("轮询任务执行段失败 id={}, taskId={}", attempt.getId(), attempt.getTaskId(), e);
                }
            }
            List<TaskAttempt> queued = attempts.findByStatusOrderByPriorityDescQueuedAtAscIdAsc(
                    TaskAttemptStatus.QUEUED);
            if (queued.isEmpty()) {
                return;
            }
            Set<Integer> busyNodes = new HashSet<>(attempts.findActiveNodeIds(TaskAttemptStatus.ACTIVE));
            Set<String> busyTasks = new HashSet<>(attempts.findActiveTaskIds(TaskAttemptStatus.ACTIVE));
            int dispatched = 0;
            for (TaskAttempt attempt : queued) {
                if (dispatched >= properties.getMaxDispatchPerTick()) {
                    break;
                }
                try {
                    if (dispatchAttempt(attempt, busyNodes, busyTasks)) {
                        dispatched++;
                    }
                } catch (Exception e) {
                    log.warn("派发任务执行段失败 id={}, taskId={}", attempt.getId(), attempt.getTaskId(), e);
                }
            }
        } catch (Exception e) {
            log.error("任务队列调度轮次失败", e);
        } finally {
            tickLock.unlock();
        }
    }

    private boolean dispatchAttempt(TaskAttempt attempt, Set<Integer> busyNodes, Set<String> busyTasks) {
        if (!TaskAttemptStatus.QUEUED.equals(attempt.getStatus())) {
            return false;
        }
        if (busyTasks.contains(attempt.getTaskId())) {
            return false;
        }
        Account account = selectAccount(attempt.getChannelId(), busyNodes);
        if (account == null) {
            return false;
        }
        attempt.setAccountId(account.getId());
        attempt.setNodeId(account.getRelateEdgeNode());
        attempt.setStatus(TaskAttemptStatus.SUBMITTED);
        attempt.setSubmittedAt(Instant.now());
        attempt.setStartedAt(null);
        attempt.setEndedAt(null);
        attempt.setJobId(null);
        if (attempt.getJobKey() == null || attempt.getJobKey().isBlank()) {
            attempt.setJobKey("job-" + UUID.randomUUID());
        }
        submitAttempt(attempt);
        if (attempt.getNodeId() != null && TaskAttemptStatus.ACTIVE.contains(attempt.getStatus())) {
            busyNodes.add(attempt.getNodeId());
        } else {
            busyNodes.remove(account.getRelateEdgeNode());
        }
        if (TaskAttemptStatus.ACTIVE.contains(attempt.getStatus())) {
            busyTasks.add(attempt.getTaskId());
        }
        return true;
    }

    private Account selectAccount(Integer channelId, Set<Integer> busyNodes) {
        if (channelId == null) {
            return null;
        }
        for (Account account : accounts.findByRelateChannelOrderByIdAsc(channelId)) {
            if (account.getAccountNumber() == null || account.getAccountNumber().isBlank()) {
                continue;
            }
            Integer nodeId = account.getRelateEdgeNode();
            if (nodeId == null || busyNodes.contains(nodeId)) {
                continue;
            }
            EdgeNode node = nodes.findById(nodeId).orElse(null);
            if (node == null || node.getApiKey() == null || node.getApiKey().isBlank()) {
                continue;
            }
            return account;
        }
        return null;
    }

    private void pollAttempt(TaskAttempt attempt) {
        if (attempt.getNodeId() == null) {
            markFailed(attempt, "MISSING_NODE", "执行段没有绑定节点");
            return;
        }
        if (attempt.getJobId() == null || attempt.getJobId().isBlank()) {
            submitAttempt(attempt);
            return;
        }
        Map<String, Object> view;
        try {
            view = nodeClients.jobStatus(attempt.getNodeId(), attempt.getJobId());
        } catch (RuntimeException e) {
            attempt.setLastPollAt(Instant.now());
            if (isTimedOut(attempt)) {
                failAfterCancel(attempt, "JOB_TIMEOUT", "节点作业超时且状态查询失败：" + message(e));
            } else {
                attempt.setErrorCode("POLL_FAILED");
                attempt.setReason(limit("轮询节点作业失败：" + message(e), 16000));
                attempts.saveAndFlush(attempt);
            }
            return;
        }
        String status = upper(view.get("status"));
        if ("UNKNOWN".equals(status)) {
            handleUnknown(attempt);
            return;
        }
        if (TaskAttemptStatus.SUCCEEDED.equals(status)
                || TaskAttemptStatus.FAILED.equals(status)
                || TaskAttemptStatus.CANCELLED.equals(status)) {
            finish(attempt, status, view);
            return;
        }
        attempt.setLastPollAt(Instant.now());
        if (TaskAttemptStatus.RUNNING.equals(status)) {
            attempt.setStatus(TaskAttemptStatus.RUNNING);
            if (attempt.getStartedAt() == null) {
                attempt.setStartedAt(Instant.now());
            }
            attempt.setErrorCode(null);
            attempt.setReason(null);
            if (isTimedOut(attempt)) {
                failAfterCancel(attempt, "JOB_TIMEOUT", "节点作业超过最大执行时间");
                return;
            }
            attempts.saveAndFlush(attempt);
            return;
        }
        attempt.setErrorCode("JOB_STATUS_UNKNOWN");
        attempt.setReason(limit("节点返回未知作业状态：" + status, 16000));
        attempts.saveAndFlush(attempt);
    }

    private void handleUnknown(TaskAttempt attempt) {
        Instant now = Instant.now();
        attempt.setLastPollAt(now);
        int submitted = attempt.getSubmitCount() == null ? 0 : attempt.getSubmitCount();
        if (submitted >= properties.getMaxSubmitAttempts()) {
            attempt.setStatus(TaskAttemptStatus.FAILED);
            attempt.setErrorCode("JOB_UNKNOWN");
            attempt.setReason("节点作业不存在（节点重启或结果过期），已达提交次数上限");
            attempt.setEndedAt(now);
            attempts.saveAndFlush(attempt);
            return;
        }
        attempt.setStatus(TaskAttemptStatus.QUEUED);
        attempt.setJobId(null);
        attempt.setAccountId(null);
        attempt.setNodeId(null);
        attempt.setSubmittedAt(null);
        attempt.setStartedAt(null);
        attempt.setEndedAt(null);
        attempt.setResultPayload(null);
        attempt.setErrorCode("JOB_UNKNOWN");
        attempt.setReason("节点作业不存在（节点重启或结果过期），重新排队");
        attempt.setQueuedAt(now);
        attempts.saveAndFlush(attempt);
    }

    private void submitAttempt(TaskAttempt attempt) {
        if (attempt.getAccountId() == null || attempt.getNodeId() == null) {
            markFailed(attempt, "MISSING_ACCOUNT", "执行段未绑定账号或节点");
            return;
        }
        if (isTimedOut(attempt)) {
            markFailed(attempt, "JOB_TIMEOUT", "节点作业超过最大执行时间");
            return;
        }
        int submitted = attempt.getSubmitCount() == null ? 0 : attempt.getSubmitCount();
        if (submitted >= properties.getMaxSubmitAttempts()) {
            markFailed(attempt, "SUBMIT_EXHAUSTED", "作业提交次数已达上限，最后一次提交结果未知");
            return;
        }
        Map<String, Object> arguments;
        try {
            arguments = parseArguments(attempt.getArgumentsPayload());
        } catch (Exception e) {
            markFailed(attempt, "BAD_ARGUMENTS", "执行段参数不是合法 JSON 对象：" + message(e));
            return;
        }
        if (attempt.getJobKey() == null || attempt.getJobKey().isBlank()) {
            attempt.setJobKey("job-" + UUID.randomUUID());
        }
        attempt.setSubmitCount(submitted + 1);
        attempt.setStatus(TaskAttemptStatus.SUBMITTED);
        if (attempt.getSubmittedAt() == null) {
            attempt.setSubmittedAt(Instant.now());
        }
        attempt.setEndedAt(null);
        attempt.setErrorCode(null);
        attempt.setReason(null);
        attempts.saveAndFlush(attempt);
        try {
            Map<String, Object> view = nodeClients.submitJobForAccount(
                    attempt.getAccountId(), attempt.getToolName(), arguments, attempt.getJobKey());
            applySubmitView(attempt, view);
        } catch (NodeJobBusyException e) {
            attempt.setSubmitCount(Math.max(0, submitted));
            requeue(attempt, "NODE_BUSY", "节点执行槽忙，稍后重试");
        } catch (NodeJobRejectedException e) {
            markFailed(attempt, "JOB_REJECTED", limit(e.getMessage(), 16000));
        } catch (RuntimeException e) {
            // 结果不确定：保留 jobKey 和节点绑定，下一轮用同一 jobKey 重试，避免重复执行。
            attempt.setStatus(TaskAttemptStatus.SUBMITTED);
            attempt.setErrorCode("SUBMIT_UNCERTAIN");
            attempt.setReason(limit("提交节点作业结果未知：" + message(e), 16000));
            attempts.saveAndFlush(attempt);
        }
    }

    private void applySubmitView(TaskAttempt attempt, Map<String, Object> view) {
        Object jobId = view.get("jobId");
        if (jobId != null && !String.valueOf(jobId).isBlank()) {
            attempt.setJobId(String.valueOf(jobId));
        }
        attempt.setLastPollAt(Instant.now());
        String status = upper(view.get("status"));
        if (TaskAttemptStatus.SUCCEEDED.equals(status)
                || TaskAttemptStatus.FAILED.equals(status)
                || TaskAttemptStatus.CANCELLED.equals(status)) {
            finish(attempt, status, view);
            return;
        }
        if (TaskAttemptStatus.RUNNING.equals(status)) {
            attempt.setStatus(TaskAttemptStatus.RUNNING);
            if (attempt.getStartedAt() == null) {
                attempt.setStartedAt(Instant.now());
            }
        } else {
            attempt.setStatus(TaskAttemptStatus.SUBMITTED);
        }
        attempt.setErrorCode(null);
        attempt.setReason(null);
        attempts.saveAndFlush(attempt);
    }

    private void finish(TaskAttempt attempt, String status, Map<String, Object> view) {
        Instant now = Instant.now();
        attempt.setStatus(status);
        attempt.setLastPollAt(now);
        attempt.setEndedAt(now);
        Object result = view.get("result");
        if (result != null) {
            attempt.setResultPayload(toJson(result));
        }
        String error = view.get("error") == null ? null : String.valueOf(view.get("error"));
        if (TaskAttemptStatus.SUCCEEDED.equals(status)) {
            attempt.setErrorCode(null);
            attempt.setReason(null);
        } else if (TaskAttemptStatus.CANCELLED.equals(status)) {
            attempt.setErrorCode("JOB_CANCELLED");
            attempt.setReason(limit(error == null ? "节点作业已取消" : error, 16000));
        } else {
            attempt.setErrorCode("JOB_FAILED");
            attempt.setReason(limit(error == null ? "节点作业失败" : error, 16000));
        }
        attempts.saveAndFlush(attempt);
    }

    private void failAfterCancel(TaskAttempt attempt, String errorCode, String reason) {
        if (attempt.getNodeId() != null && attempt.getJobId() != null
                && !attempt.getJobId().isBlank()) {
            try {
                nodeClients.cancelJob(attempt.getNodeId(), attempt.getJobId());
            } catch (Exception e) {
                log.warn("取消节点作业失败 id={}, nodeId={}, jobId={}: {}",
                        attempt.getId(), attempt.getNodeId(), attempt.getJobId(), message(e));
            }
        }
        markFailed(attempt, errorCode, reason);
    }

    private void requeue(TaskAttempt attempt, String errorCode, String reason) {
        attempt.setStatus(TaskAttemptStatus.QUEUED);
        attempt.setJobId(null);
        attempt.setAccountId(null);
        attempt.setNodeId(null);
        attempt.setSubmittedAt(null);
        attempt.setStartedAt(null);
        attempt.setEndedAt(null);
        attempt.setResultPayload(null);
        attempt.setErrorCode(errorCode);
        attempt.setReason(limit(reason, 16000));
        attempt.setQueuedAt(Instant.now());
        attempts.saveAndFlush(attempt);
    }

    private void markFailed(TaskAttempt attempt, String errorCode, String reason) {
        Instant now = Instant.now();
        attempt.setStatus(TaskAttemptStatus.FAILED);
        attempt.setLastPollAt(now);
        attempt.setEndedAt(now);
        attempt.setErrorCode(errorCode);
        attempt.setReason(limit(reason, 16000));
        attempts.saveAndFlush(attempt);
    }

    private boolean isTimedOut(TaskAttempt attempt) {
        Instant start = attempt.getStartedAt() != null ? attempt.getStartedAt() : attempt.getSubmittedAt();
        if (start == null) {
            return false;
        }
        return Instant.now().isAfter(start.plus(Duration.ofSeconds(properties.getMaxJobSeconds())));
    }

    private Map<String, Object> parseArguments(String payload) throws Exception {
        if (payload == null || payload.isBlank()) {
            return new LinkedHashMap<>();
        }
        return mapper.readValue(payload, new TypeReference<Map<String, Object>>() {
        });
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("序列化节点作业结果失败，降级为字符串: {}", message(e));
            return String.valueOf(value);
        }
    }

    private static String upper(Object value) {
        if (value == null) {
            return "UNKNOWN";
        }
        return String.valueOf(value).trim().toUpperCase(Locale.ROOT);
    }

    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String text = current.getMessage();
        return text == null || text.isBlank() ? current.getClass().getSimpleName() : text;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "\n[已截断]";
    }
}
