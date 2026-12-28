package com.rfkj.huntingserver.scheduling;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.config.TaskQueueProperties;
import com.rfkj.huntingserver.entity.Account;
import com.rfkj.huntingserver.entity.EdgeNode;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.mcpclient.NodeMcpClients;
import com.rfkj.huntingserver.mcpclient.NodeTransportException;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.EdgeNodeRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.service.CandidateResultIngestor;
import com.rfkj.huntingserver.service.TaskQueueService;
import com.rfkj.huntingserver.service.TaskCancelService;
import io.modelcontextprotocol.modern.McpException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 任务队列调度器：把 {@link TaskQueueService} 入队的执行段派发到边缘节点执行。
 *
 * <p>普通执行段沿用同步 tools/call；归属 MQ 寻人任务的执行段声明 Tasks 扩展，
 * 持久化节点 taskId，轮询结果与协作取消。SUBMITTED 表示已绑定账号与节点，
 * RUNNING 表示已进入发送或轮询阶段。</p>
 *
 * <p>一轮 {@link #tick()} 只做数据库操作，顺序固定：</p>
 * <ol>
 *   <li>清理已结束的执行线程；</li>
 *   <li>回收孤儿执行段（进程重启后仍是活动状态但没有执行线程，节点是否已执行未知）；</li>
 *   <li>清扫超时执行段（中断线程并判 FAILED）；</li>
 *   <li>派发排队执行段：同一任务串行、同一节点/账号独占，受线程数与单轮上限双重背压。</li>
 * </ol>
 *
 * <p>所有状态流转都用带条件的 UPDATE 完成，超时清扫与执行线程即使同时得出结果，
 * 也只有先写入的一方生效，后到者被丢弃。失败按可重试性分类：传输失败（结果未知）重新排队，
 * 参数非法与工具明确报错直接判失败。</p>
 *
 * <p>本类假设服务端单实例部署：执行线程只存在于本进程内存，多实例同时调度会重复派发。
 * 道具（chatProps）扣减不在这里做，由脚本通过 {@code ctxService} 显式消费与回补。</p>
 */
@Component
public class TaskDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TaskDispatcher.class);

    /** 结果/原因落库长度上限，避免超长文本撑爆 Lob 字段与日志。 */
    private static final int MAX_PAYLOAD_CHARS = 16000;

    private final TaskAttemptRepo attempts;
    private final AccountRepo accounts;
    private final EdgeNodeRepo nodes;
    private final NodeMcpClients nodeClients;
    private final TaskQueueService taskQueue;
    private final TaskQueueProperties properties;
    private final TaskCancelService cancellations;
    private final CandidateResultIngestor candidateResults;
    private static final String NODE_SUBMITTING = "<submitting>";
    // 与 TaskQueueService/GroovyEngine 一致：执行段参数与结果都是纯 JSON，用独立 mapper 即可
    private final ObjectMapper json = new ObjectMapper();

    /** 保证同一时刻只有一轮调度在跑（@Scheduled 之外也允许手工触发）。 */
    private final ReentrantLock tickLock = new ReentrantLock();
    /** 正在执行的执行段 → 线程句柄，用于超时中断与孤儿判定。 */
    private final Map<Long, Future<?>> inFlight = new ConcurrentHashMap<>();

    private ExecutorService workers;

    public TaskDispatcher(TaskAttemptRepo attempts,
                          AccountRepo accounts,
                          EdgeNodeRepo nodes,
                          NodeMcpClients nodeClients,
                          TaskQueueService taskQueue,
                          TaskQueueProperties properties,
                          TaskCancelService cancellations,
                          CandidateResultIngestor candidateResults) {
        this.attempts = attempts;
        this.accounts = accounts;
        this.nodes = nodes;
        this.nodeClients = nodeClients;
        this.taskQueue = taskQueue;
        this.properties = properties;
        this.cancellations = cancellations;
        this.candidateResults = candidateResults;
    }

    @PostConstruct
    void start() {
        this.workers = newWorkerPool();
    }

    /** 执行线程池；测试可覆盖为同步执行器，让 tools/call 在调度线程内完成。 */
    protected ExecutorService newWorkerPool() {
        int threads = Math.max(1, properties.getWorkerThreads());
        AtomicInteger sequence = new AtomicInteger();
        return Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "task-dispatch-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @Scheduled(fixedDelayString = "${app.task-queue.dispatch-interval-ms:5000}",
            initialDelayString = "${app.task-queue.initial-delay-ms:10000}")
    public void tick() {
        if (workers == null || !tickLock.tryLock()) {
            return;
        }
        try {
            purgeFinished();
            recoverOrphans();
            sweepTimeouts();
            dispatch();
        } catch (RuntimeException e) {
            log.error("任务队列调度轮次失败", e);
        } finally {
            tickLock.unlock();
        }
    }

    @PreDestroy
    void stop() {
        if (workers != null) {
            // 未完成的活动执行段留在库里，下次启动由 recoverOrphans 回收
            workers.shutdownNow();
        }
        inFlight.clear();
    }

    private void purgeFinished() {
        inFlight.entrySet().removeIf(entry -> entry.getValue().isDone());
    }

    /** 活动状态但本进程没有对应执行线程：重启/线程池关闭遗留，结果未知。 */
    private void recoverOrphans() {
        for (TaskAttempt attempt : attempts.findByStatusIn(TaskAttemptStatus.ACTIVE)) {
            if (inFlight.containsKey(attempt.getId())) {
                continue;
            }
            if (TaskCancelService.managed(cancellations.findTask(attempt.getTaskId()))
                    && TaskAttemptStatus.RUNNING.equals(attempt.getStatus())) {
                if (attempt.getJobId() == null || NODE_SUBMITTING.equals(attempt.getJobId())) {
                    unconfirmed(attempt, "执行结果未确认，缺少节点 MCP taskId；不能重派或确认停止");
                } else if (inFlight.size() < Math.max(1, properties.getWorkerThreads())) {
                    // Resume polling the recorded node ID, never submit a second call on restart.
                    inFlight.put(attempt.getId(), workers.submit(() -> runAttempt(attempt.getId())));
                }
                continue;
            }
            log.warn("回收孤儿执行段 attempt={}, task={}, status={}",
                    attempt.getId(), attempt.getTaskId(), attempt.getStatus());
            requeueOrExhaust(attempt.getId(), "OUTCOME_UNKNOWN", "调度器未发现执行线程，节点是否已执行未知");
        }
    }

    private void sweepTimeouts() {
        long maxSeconds = Math.max(1, properties.getMaxJobSeconds());
        Instant now = Instant.now();
        for (TaskAttempt attempt : attempts.findByStatusIn(TaskAttemptStatus.ACTIVE)) {
            if (TaskCancelService.managed(cancellations.findTask(attempt.getTaskId()))) {
                // MCP attempts signal a timeout to the node and retain exclusivity until node terminal status.
                continue;
            }
            Instant since = attempt.getStartedAt() != null ? attempt.getStartedAt() : attempt.getSubmittedAt();
            if (since == null || since.plusSeconds(maxSeconds).isAfter(now)) {
                continue;
            }
            Future<?> future = inFlight.remove(attempt.getId());
            if (future != null) {
                future.cancel(true);
            }
            log.warn("执行段超时 attempt={}, task={}, node={}, 上限={}s",
                    attempt.getId(), attempt.getTaskId(), attempt.getNodeId(), maxSeconds);
            finish(attempt.getId(), TaskAttemptStatus.FAILED, null, "JOB_TIMEOUT",
                    "执行超过 " + maxSeconds + " 秒上限，已中断执行线程");
        }
    }

    private void dispatch() {
        int budget = Math.min(properties.getMaxDispatchPerTick(),
                Math.max(1, properties.getWorkerThreads()) - inFlight.size());
        if (budget <= 0) {
            return;
        }
        List<TaskAttempt> queued = attempts.findByStatusOrderByPriorityDescQueuedAtAscIdAsc(TaskAttemptStatus.QUEUED);
        if (queued.isEmpty()) {
            return;
        }
        Set<Integer> busyNodes = new HashSet<>(attempts.findActiveNodeIds(TaskAttemptStatus.ACTIVE));
        Set<Integer> busyAccounts = new HashSet<>(attempts.findActiveAccountIds(TaskAttemptStatus.ACTIVE));
        Set<String> busyTasks = new HashSet<>(attempts.findActiveTaskIds(TaskAttemptStatus.ACTIVE));
        int dispatched = 0;
        for (TaskAttempt attempt : queued) {
            if (dispatched >= budget) {
                break;
            }
            // 同一业务任务的执行段串行，避免一个任务同时占用多个账号
            if (busyTasks.contains(attempt.getTaskId())) {
                continue;
            }
            Account account = selectAccount(attempt.getChannelId(), busyNodes, busyAccounts);
            if (account == null) {
                continue;
            }
            Integer nodeId = account.getRelateEdgeNode();
            if (attempts.claimIfQueued(attempt.getId(), account.getId(), nodeId, Instant.now()) == 0) {
                continue;
            }
            busyNodes.add(nodeId);
            busyAccounts.add(account.getId());
            busyTasks.add(attempt.getTaskId());
            Long attemptId = attempt.getId();
            Future<?> future = workers.submit(() -> runAttempt(attemptId));
            inFlight.put(attemptId, future);
            dispatched++;
            log.info("派发执行段 attempt={}, task={}, tool={}, account={}, node={}",
                    attemptId, attempt.getTaskId(), attempt.getToolName(), account.getId(), nodeId);
        }
    }

    /**
     * 选择渠道下一个可用账号：账号标识非空、绑定了配置完整的节点，且节点/账号当前都空闲。
     * 节点独占是硬约束——同一节点的浏览器会话不能并发跑两个执行段。
     */
    private Account selectAccount(Integer channelId, Set<Integer> busyNodes, Set<Integer> busyAccounts) {
        if (channelId == null) {
            return null;
        }
        for (Account account : accounts.findByRelateChannelOrderByIdAsc(channelId)) {
            Integer accountId = account.getId();
            if (accountId == null || busyAccounts.contains(accountId)) {
                continue;
            }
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

    /** 执行线程主体：同步调用节点工具并写入终态。 */
    private void runAttempt(Long attemptId) {
        TaskAttempt attempt = attempts.findById(attemptId).orElse(null);
        if (attempt == null || !TaskAttemptStatus.ACTIVE.contains(attempt.getStatus())) {
            return;
        }
        var task = cancellations.findTask(attempt.getTaskId());
        if (TaskCancelService.managed(task) && TaskAttemptStatus.RUNNING.equals(attempt.getStatus())) {
            runManagedAttempt(attempt, Map.of());
            return;
        }
        Map<String, Object> arguments;
        try {
            arguments = parseArguments(attempt.getArgumentsPayload());
        } catch (IOException | RuntimeException e) {
            finish(attemptId, TaskAttemptStatus.FAILED, null, "BAD_ARGUMENTS", message(e));
            return;
        }
        if (TaskCancelService.managed(task)) {
            runManagedAttempt(attempt, arguments);
            return;
        }
        if (attempts.markRunning(attemptId, Instant.now()) == 0) {
            // 已被超时清扫判失败，不再发起调用
            return;
        }
        try {
            Object result = nodeClients.callToolForAccount(attempt.getAccountId(), attempt.getToolName(), arguments);
            finish(attemptId, TaskAttemptStatus.SUCCEEDED, limit(serialize(result)), null, null, result);
        } catch (NodeTransportException e) {
            // 传输失败：节点是否已执行未知，可重试
            requeueOrExhaust(attemptId, "NODE_TRANSPORT", message(e));
        } catch (IllegalArgumentException e) {
            // 账号/工具名/参数非法，重试无意义
            finish(attemptId, TaskAttemptStatus.FAILED, null, "BAD_ARGUMENTS", message(e));
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                log.warn("执行段被中断，丢弃本次结果 attempt={}", attemptId);
                return;
            }
            // 工具明确返回错误（isError）或账号配置缺失，结果已知
            finish(attemptId, TaskAttemptStatus.FAILED, null, "TOOL_FAILED", message(e));
        }
    }

    private void runManagedAttempt(TaskAttempt attempt, Map<String, Object> arguments) {
        Long id = attempt.getId();
        String nodeTaskId = attempt.getJobId();
        if (TaskAttemptStatus.SUBMITTED.equals(attempt.getStatus())) {
            if (attempts.markNodeSubmitting(id, NODE_SUBMITTING, Instant.now()) == 0) {
                return;
            }
            if (cancelRequested(attempt)) {
                finish(id, TaskAttemptStatus.CANCELLED, null, "TASK_CANCELLED", TaskCancelService.CANCEL_REASON);
                return;
            }
            NodeMcpClients.NodeTask submitted;
            try {
                submitted = nodeClients.submitTask(attempt.getNodeId(), attempt.getAccountId(),
                        attempt.getToolName(), arguments);
            } catch (NodeTransportException e) {
                // No task ID: the remote call might have executed. Keep the attempt active and visible.
                unconfirmed(attempt, "提交结果未确认，缺少节点 MCP taskId；不能重派或确认停止");
                return;
            } catch (RuntimeException e) {
                finish(id, TaskAttemptStatus.FAILED, null, "TOOL_FAILED", message(e));
                return;
            }
            nodeTaskId = submitted.id();
            if (nodeTaskId == null) {
                finishManagedResult(attempt, submitted.immediateResult());
                return;
            }
            if (attempts.bindNodeTask(id, NODE_SUBMITTING, nodeTaskId) == 0) {
                log.error("无法绑定活动执行段的 MCP taskId: attempt={}, nodeTask={}", id, nodeTaskId);
                return;
            }
        }
        if (nodeTaskId == null || NODE_SUBMITTING.equals(nodeTaskId)) {
            return;
        }
        pollManagedAttempt(attempt, nodeTaskId);
    }

    private void pollManagedAttempt(TaskAttempt attempt, String nodeTaskId) {
        Long id = attempt.getId();
        Instant started = attempt.getStartedAt() != null ? attempt.getStartedAt() : attempt.getSubmittedAt();
        if (started == null) started = Instant.now();
        Instant deadline = started.plusSeconds(Math.max(1, properties.getMaxJobSeconds()));
        boolean cancelSent = false;
        while (!Thread.currentThread().isInterrupted()) {
            boolean cancelled = cancelRequested(attempt);
            boolean timeout = !deadline.isAfter(Instant.now());
            NodeMcpClients.NodeTaskStatus state;
            try {
                state = nodeClients.getTask(attempt.getNodeId(), nodeTaskId);
                if (("working".equals(state.status()) || "input_required".equals(state.status()))
                        && !cancelSent && (cancelled || timeout || "input_required".equals(state.status()))) {
                    nodeClients.cancelTask(attempt.getNodeId(), nodeTaskId);
                    cancelSent = true; // ACK only requests cancellation; poll until terminal.
                }
            } catch (NodeTransportException | McpException e) {
                if (Thread.currentThread().isInterrupted()) return;
                unconfirmed(attempt, "无法确认节点任务状态，继续轮询；不会重派或假定取消完成");
                if (!pauseNodePoll()) return;
                continue;
            }
            if (state.terminal()) {
                if (cancelled || cancelRequested(attempt)) {
                    String reason = "cancelled".equals(state.status()) ? TaskCancelService.CANCEL_REASON
                            : TaskCancelService.CANCEL_REASON + "（节点已结束，状态：" + state.status() + "）";
                    finish(id, TaskAttemptStatus.CANCELLED, null, "TASK_CANCELLED", reason);
                } else if ("completed".equals(state.status()) && !cancelSent) {
                    try {
                        finishManagedResult(attempt, nodeClients.toolResult(attempt.getNodeId(), attempt.getToolName(), state.result()));
                    } catch (RuntimeException e) {
                        finish(id, TaskAttemptStatus.FAILED, null, "TOOL_FAILED", message(e));
                    }
                } else {
                    finish(id, TaskAttemptStatus.FAILED, null, timeout ? "JOB_TIMEOUT" : "TOOL_FAILED",
                            state.message() == null ? "节点任务结束：" + state.status() : state.message());
                }
                return;
            }
            if (!pauseNodePoll()) return;
        }
    }

    private void finishManagedResult(TaskAttempt attempt, Object result) {
        if (cancelRequested(attempt)) {
            finish(attempt.getId(), TaskAttemptStatus.CANCELLED, null, "TASK_CANCELLED",
                    TaskCancelService.CANCEL_REASON + "（节点工具已返回）");
        } else {
            finish(attempt.getId(), TaskAttemptStatus.SUCCEEDED, limit(serialize(result)), null, null, result);
        }
    }

    private boolean cancelRequested(TaskAttempt attempt) {
        return TaskCancelService.requested(cancellations.findTask(attempt.getTaskId()));
    }

    private void unconfirmed(TaskAttempt attempt, String reason) {
        if (!"OUTCOME_UNKNOWN".equals(attempt.getErrorCode())) {
            if (attempts.recordUnconfirmed(attempt.getId(), "OUTCOME_UNKNOWN", reason) > 0) {
                attempt.setErrorCode("OUTCOME_UNKNOWN");
                log.warn("{}: attempt={}, node={}", reason, attempt.getId(), attempt.getNodeId());
            }
        }
    }

    private static boolean pauseNodePoll() {
        try {
            Thread.sleep(1000);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 传输失败/孤儿回收：未超重试上限则重新排队，否则判失败。 */
    private void requeueOrExhaust(Long attemptId, String errorCode, String reason) {
        TaskAttempt attempt = attempts.findById(attemptId).orElse(null);
        if (attempt == null || !TaskAttemptStatus.ACTIVE.contains(attempt.getStatus())) {
            return;
        }
        int submitted = attempt.getSubmitCount() == null ? 0 : attempt.getSubmitCount();
        if (submitted < Math.max(1, properties.getMaxSubmitAttempts())) {
            if (attempts.requeueIfActive(attemptId, limit(reason), Instant.now()) > 0) {
                log.warn("执行段重新排队 attempt={}, task={}, 已提交={}/{}, 原因={}",
                        attemptId, attempt.getTaskId(), submitted, properties.getMaxSubmitAttempts(), reason);
                taskQueue.rollupTaskStatus(attempt.getTaskId());
            }
            return;
        }
        finish(attemptId, TaskAttemptStatus.FAILED, null, errorCode,
                limit(reason + "（已提交 " + submitted + " 次，达到重试上限）"));
    }

    /** 写入终态并汇总业务任务状态；返回 0 说明已被超时/取消处理，本次结果丢弃。 */
    private void finish(Long attemptId, String status, String resultPayload, String errorCode, String reason) {
        finish(attemptId, status, resultPayload, errorCode, reason, null);
    }

    private void finish(Long attemptId, String status, String resultPayload, String errorCode, String reason,
                        Object rawResult) {
        int updated = attempts.finishIfActive(attemptId, status, resultPayload, errorCode, limit(reason), Instant.now());
        if (updated == 0) {
            log.info("执行段已不在活动状态，忽略结果 attempt={}, status={}", attemptId, status);
            return;
        }
        TaskAttempt attempt = attempts.findById(attemptId).orElse(null);
        if (attempt == null) {
            return;
        }
        if (TaskAttemptStatus.SUCCEEDED.equals(status)) {
            candidateResults.ingestAttempt(attempt, rawResult);
            log.info("执行段成功 attempt={}, task={}, tool={}", attemptId, attempt.getTaskId(), attempt.getToolName());
        } else {
            log.warn("执行段失败 attempt={}, task={}, tool={}, errorCode={}, reason={}",
                    attemptId, attempt.getTaskId(), attempt.getToolName(), errorCode, reason);
        }
        taskQueue.rollupTaskStatus(attempt.getTaskId());
    }

    private Map<String, Object> parseArguments(String payload) throws IOException {
        if (payload == null || payload.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = json.readValue(payload, new TypeReference<Map<String, Object>>() {
        });
        return parsed == null ? Map.of() : parsed;
    }

    private String serialize(Object result) {
        if (result == null) {
            return null;
        }
        if (result instanceof String text) {
            return text;
        }
        try {
            return json.writeValueAsString(result);
        } catch (IOException e) {
            return String.valueOf(result);
        }
    }

    private static String limit(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= MAX_PAYLOAD_CHARS ? value : value.substring(0, MAX_PAYLOAD_CHARS) + "...(truncated)";
    }

    /** 取根因消息，节点异常常被多层包装。 */
    private static String message(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null || message.isBlank() ? root.getClass().getSimpleName() : message;
    }
}