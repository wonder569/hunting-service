package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.config.AgentPlatformProperties;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.dto.HuntingCondition;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateClaimStatus;
import com.rfkj.huntingserver.entity.HuntingUpload;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway.Progress;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway.ResumeUpload;
import com.rfkj.huntingserver.repo.HuntingUploadRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.web.ApiException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;

import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.STATUS_COMPLETED;
import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.STATUS_FAILED;
import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.STATUS_HUNTING;
import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.STATUS_QUEUED;

@Service
public class HuntingFulfillService {
    private static final List<String> RESERVED_UPLOADS = List.of(HuntingUpload.PENDING, HuntingUpload.SENDING, HuntingUpload.UNKNOWN);

    private final TaskRepo tasks;
    private final TaskAttemptRepo attempts;
    private final HuntingUploadRepo uploads;
    private final CandidateService candidates;
    private final HuntingMatchService match;
    private final ResumeContentService resumes;
    private final AgentPlatformGateway platform;
    private final HuntingProperties props;
    private final AgentPlatformProperties platformProps;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();

    public HuntingFulfillService(TaskRepo tasks, TaskAttemptRepo attempts, HuntingUploadRepo uploads,
                                 CandidateService candidates, HuntingMatchService match, ResumeContentService resumes,
                                 AgentPlatformGateway platform, HuntingProperties props, AgentPlatformProperties platformProps,
                                 PlatformTransactionManager manager) {
        this.tasks = tasks;
        this.attempts = attempts;
        this.uploads = uploads;
        this.candidates = candidates;
        this.match = match;
        this.resumes = resumes;
        this.platform = platform;
        this.props = props;
        this.platformProps = platformProps;
        this.tx = new TransactionTemplate(manager);
    }

    public boolean fulfill(String taskId) {
        var plan = tx.execute(ignored -> prepare(taskId));
        if (plan == null) {
            return false;
        }
        for (var upload : plan.pending()) {
            send(upload);
        }
        return Boolean.TRUE.equals(tx.execute(ignored -> finish(taskId, plan.uploadedBefore())));
    }

    private Plan prepare(String taskId) {
        Task task = tasks.lockByTaskId(taskId);
        if (!fulfillable(task) || task.getCallbackBlockedStatus() != null || !due(task)) {
            return null;
        }
        var records = uploads.findByTaskIdOrderByIdAsc(taskId);
        if (records.stream().anyMatch(r -> HuntingUpload.SENDING.equals(r.getStatus()))) {
            return null;
        }
        if (task.isCallbackRefreshPending() || stopReason(task) != null) {
            return new Plan(task.getUploadedCount(), List.of());
        }
        if (task.getCallbackStatus() == null && !callback(task, STATUS_QUEUED, "已接管寻人任务")) {
            defer(task, false);
            return null;
        }
        if (STATUS_QUEUED.equals(task.getCallbackStatus()) && !callback(task, STATUS_HUNTING, "正在匹配候选人")) {
            defer(task, false);
            return null;
        }
        task.setTaskStatus("RUNNING");
        var pending = new ArrayList<>(records.stream().filter(r -> HuntingUpload.PENDING.equals(r.getStatus())).toList());
        long reserved = records.stream().filter(r -> RESERVED_UPLOADS.contains(r.getStatus())).count();
        int needed = (int) Math.min(20, task.getTargetCount() - task.getUploadedCount() - reserved);
        var excluded = new HashSet<Integer>();
        records.forEach(r -> excluded.add(r.getCandidateId()));
        HuntingCondition condition = condition(task);
        int allowed = allowance();
        for (int round = 0; round < props.getMatch().getMaxClaimRounds() && needed > 0 && pending.size() < allowed; round++) {
            var selection = match.select(condition, Math.min(needed, allowed - pending.size()), excluded);
            if (selection.isEmpty()) {
                break;
            }
            for (Candidate candidate : selection.candidates()) {
                excluded.add(candidate.getId());
                String key = uploadKey(taskId, candidate.getId());
                if (candidates.claim(List.of(candidate.getId()), key, taskId) != 1) {
                    continue;
                }
                var record = new HuntingUpload();
                record.setTaskId(taskId);
                record.setCandidateId(candidate.getId());
                record.setUploadKey(key);
                record.setMatchLevel(selection.level().code());
                record.setExternalId(candidate.getExternalId());
                record.setFileName(candidate.getResumeFileName());
                record.setCreatedAt(Instant.now());
                record.setUpdatedAt(record.getCreatedAt());
                uploads.save(record);
                // The claim query clears the persistence context.
                task = tasks.lockByTaskId(taskId);
                task.setFoundCount(task.getFoundCount() + 1);
                task.setLastMatchLevel(selection.level().code());
                pending.add(record);
                needed--;
            }
        }
        int before = task.getUploadedCount();
        return new Plan(before, pending.stream().limit(allowed).toList());
    }

    private void send(HuntingUpload record) {
        var start = tx.execute(ignored -> {
            Task task = tasks.lockByTaskId(record.getTaskId());
            if (!fulfillable(task) || task.getCallbackBlockedStatus() != null || stopReason(task) != null
                    || uploads.countByTaskIdAndStatus(record.getTaskId(), HuntingUpload.SENDING) > 0 || allowance() <= 0
                    || uploads.countByTaskIdAndStatus(record.getTaskId(), HuntingUpload.UNKNOWN)
                        >= task.getTargetCount() - task.getUploadedCount()) {
                return false;
            }
            return transition(record, HuntingUpload.PENDING, HuntingUpload.SENDING, 1, null, null);
        });
        if (!Boolean.TRUE.equals(start)) {
            return;
        }
        ResumeUpload request;
        try {
            Candidate candidate = candidates.findById(record.getCandidateId());
            var resume = resumes.fetch(candidate);
            var mime = resume.mimeType().split(";", 2)[0].trim();
            if (!mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")
                    || (!props.getAllowedMimeTypes().isEmpty() && props.getAllowedMimeTypes().stream().noneMatch(mime::equalsIgnoreCase))) {
                complete(record, HuntingUpload.FAILED, null, "简历 MIME 不在回传白名单内或格式无效");
                return;
            }
            String source = candidates.resolveSourceCode(candidate.getRelateChannel(), candidate.getCandidateSource());
            if (source == null || source.isBlank()) {
                complete(record, HuntingUpload.FAILED, null, "缺少渠道标识");
                return;
            }
            request = new ResumeUpload(source, record.getExternalId(), candidate.getCandidateName(),
                    candidate.getCandidateOnlineLink(), resume.fileName(), mime, resume.content());
        } catch (ApiException e) {
            complete(record, e.getStatus() >= 500 ? retryStatus(record) : HuntingUpload.FAILED, null, "无法读取简历产物");
            return;
        }
        // Claim recovery may already have changed SENDING while the resume was being fetched.
        // Refresh the timestamp under the task lock before entering the bounded upstream call.
        if (!Boolean.TRUE.equals(tx.execute(ignored -> {
            Task task = tasks.lockByTaskId(record.getTaskId());
            if (!fulfillable(task) || stopReason(task) != null) {
                return false;
            }
            return transition(record, HuntingUpload.SENDING, HuntingUpload.SENDING, 0, null, null,
                    record.getAttempts() + 1);
        }))) {
            complete(record, HuntingUpload.FAILED, null, "任务已停止，未发起上传");
            return;
        }
        AgentPlatformGateway.UploadResult result;
        try {
            result = platform.uploadCandidate(record.getTaskId(), request);
        } catch (RuntimeException e) {
            complete(record, HuntingUpload.UNKNOWN, null, "上传请求异常，结果无法确认");
            return;
        }
        boolean rejectedForRateLimit = "HTTP 429".equals(result.error());
        String status = result.success() ? HuntingUpload.SENT : result.retryable()
                ? (rejectedForRateLimit ? retryStatus(record) : HuntingUpload.UNKNOWN) : HuntingUpload.FAILED;
        complete(record, status, result.assetId(), result.error());
    }

    private String retryStatus(HuntingUpload record) {
        return record.getAttempts() + 1 < platformProps.getMaxUploadAttempts() ? HuntingUpload.PENDING : HuntingUpload.FAILED;
    }

    private void complete(HuntingUpload record, String status, String assetId, String error) {
        tx.executeWithoutResult(ignored -> {
            Task task = tasks.lockByTaskId(record.getTaskId());
            if (task == null || !transition(record, HuntingUpload.SENDING, status, 0, assetId, error,
                    record.getAttempts() + 1)) {
                return;
            }
            if (HuntingUpload.SENT.equals(status)) {
                task = recordSent(record, assetId);
                String reason = stopReason(task);
                if (reason != null) {
                    discardNotStarted(task, reason);
                }
            } else if (HuntingUpload.FAILED.equals(status)) {
                candidates.releaseClaimed(record.getCandidateId(), record.getUploadKey());
            }
        });
    }

    private Task recordSent(HuntingUpload record, String assetId) {
        if (!candidates.markReplied(record.getCandidateId(), record.getUploadKey(), assetId)) {
            throw new IllegalStateException("已上传的候选人失去抢占记录");
        }
        Task task = tasks.lockByTaskId(record.getTaskId());
        task.setUploadedCount(task.getUploadedCount() + 1);
        return task;
    }

    private boolean finish(String taskId, int uploadedBefore) {
        Task task = tasks.lockByTaskId(taskId);
        if (!fulfillable(task) || task.getCallbackBlockedStatus() != null
                || uploads.countByTaskIdAndStatus(taskId, HuntingUpload.SENDING) > 0) {
            return false;
        }
        if (task.isCallbackRefreshPending() || stopReason(task) != null) {
            sendFinalCallback(task);
            return false;
        }
        boolean progressed = task.getUploadedCount() > uploadedBefore;
        boolean callbackOk = callback(task, STATUS_HUNTING, progressed ? "已回传新简历，继续寻人" : "等待结果集补齐");
        defer(task, progressed);
        return callbackOk && allowance() > 0 && uploads.countByTaskIdAndStatusIn(taskId, RESERVED_UPLOADS)
                < task.getTargetCount() - task.getUploadedCount();
    }

    private Task sendFinalCallback(Task task) {
        String reason = stopReason(task);
        String status;
        if (task.isCallbackRefreshPending()) {
            status = task.getCallbackStatus(); // Refresh counts without reopening or reversing an acknowledged terminal status.
            reason = STATUS_COMPLETED.equals(status) ? TaskCancelService.TARGET_REACHED_REASON
                    : cancelled(task) ? TaskCancelService.CANCEL_REASON : "人工对账：更新已回传数量";
        } else {
            status = !cancelled(task) && !"FAILED".equals(task.getTaskStatus()) && reachedTarget(task)
                    ? STATUS_COMPLETED : STATUS_FAILED;
            task = discardNotStarted(task, reason);
            if (cancelled(task) && attempts.findByTaskIdOrderByIdAsc(task.getTaskId()).stream().anyMatch(a ->
                    TaskAttemptStatus.QUEUED.equals(a.getStatus()) || TaskAttemptStatus.ACTIVE.contains(a.getStatus())
                            || (TaskAttemptStatus.NEEDS_REVIEW.equals(a.getStatus())
                                && "OUTCOME_UNKNOWN".equals(a.getErrorCode())))) {
                if (task.getCallbackBlockedStatus() != null) {
                    throw ApiException.conflict("正在等待节点结束，暂不能回调终态");
                }
                defer(task, false);
                return task;
            }
        }
        if (callback(task, status, reason)) {
            task.setTaskStatus(STATUS_COMPLETED.equals(status) ? "SUCCESS" : "FAILED");
            task.setCallbackRefreshPending(false);
        }
        defer(task, false);
        return task;
    }

    /** Stop only work that has not invoked a node or sent a resume. Independent of platform availability/backoff. */
    public void discardStoppedWork(String taskId) {
        tx.executeWithoutResult(ignored -> {
            Task task = tasks.lockByTaskId(taskId);
            String reason = stopReason(task);
            if (reason != null) {
                discardNotStarted(task, reason);
            }
        });
    }

    private Task discardNotStarted(Task task, String reason) {
        String taskId = task.getTaskId();
        Instant now = Instant.now();
        if (cancelled(task)) {
            attempts.cancelNotStarted(taskId, reason, now);
        } else {
            attempts.stopNotStartedCollection(taskId, now);
        }
        for (var record : uploads.findByTaskIdOrderByIdAsc(taskId)) {
            if (HuntingUpload.PENDING.equals(record.getStatus())
                    && transition(record, HuntingUpload.PENDING, HuntingUpload.FAILED, 0, null, reason)) {
                candidates.releaseClaimed(record.getCandidateId(), record.getUploadKey());
            }
        }
        return tasks.lockByTaskId(taskId);
    }

    public void recoverUnconfirmedUploads() {
        long upstreamTimeoutSeconds = (platformProps.getReadTimeoutMs() + 999L) / 1000;
        Instant cutoff = Instant.now().minusSeconds(Math.max(props.getClaimTimeoutSeconds(), upstreamTimeoutSeconds + 60));
        for (var record : uploads.findByStatusAndUpdatedAtBeforeOrderByIdAsc(HuntingUpload.SENDING, cutoff, PageRequest.of(0, 50))) {
            tx.executeWithoutResult(ignored -> {
                if (tasks.lockByTaskId(record.getTaskId()) == null) {
                    return;
                }
                // Recheck after locking: the active sender may have just renewed the timestamp before its HTTP call.
                uploads.findById(record.getId()).filter(current -> current.getUpdatedAt().isBefore(cutoff))
                        .ifPresent(current -> transition(current, HuntingUpload.SENDING, HuntingUpload.UNKNOWN, 0,
                                null, "上传结果未确认，禁止自动重发"));
            });
        }
    }

    public Task retryBlockedCallback(Integer id) {
        return tx.execute(ignored -> {
            Task task = requireManaged(tasks.lockById(id));
            String blocked = task.getCallbackBlockedStatus();
            if (blocked == null) {
                throw ApiException.conflict("没有等待人工重试的永久回调失败");
            }
            if (!props.isEnabled() || !platform.isEnabled()) {
                throw ApiException.conflict("回传通道未启用");
            }
            if (!fulfillable(task) || uploads.countByTaskIdAndStatus(task.getTaskId(), HuntingUpload.SENDING) > 0) {
                throw ApiException.conflict("当前任务状态不允许重试回调");
            }
            if (stopReason(task) != null || task.isCallbackRefreshPending()) {
                // An earlier queued/hunting failure must not be replayed after a stop or a full task.
                return sendFinalCallback(task);
            }
            if (callback(task, blocked, task.getCallbackBlockedReason())) {
                task.setLastFulfillAt(null);
            } else {
                defer(task, false);
            }
            return task;
        });
    }

    public List<HuntingUpload> unknownUploads(Integer id, int page) {
        Task task = requireManaged(tasks.findById(id).orElse(null));
        return uploads.findByTaskIdAndStatusOrderByIdAsc(task.getTaskId(), HuntingUpload.UNKNOWN, PageRequest.of(page, 50));
    }

    public HuntingUpload reconcileUpload(Integer id, Long uploadId, UploadReconciliation action,
                                         Integer expectedAttempts, String assetId, String operator) {
        if (action == null || expectedAttempts == null || expectedAttempts < 1) {
            throw ApiException.badRequest("必须提供对账决定及当前上传尝试次数");
        }
        String asset = assetId == null ? null : assetId.trim();
        if (action == UploadReconciliation.CONFIRM_SENT ? asset == null || asset.isBlank() || asset.length() > 128
                : asset != null && !asset.isEmpty()) {
            throw ApiException.badRequest("确认已上传须提供平台资产 ID，其他操作不得提供资产 ID");
        }
        return tx.execute(ignored -> {
            Task task = requireManaged(tasks.lockById(id));
            HuntingUpload record = uploads.findByIdAndTaskId(uploadId, task.getTaskId())
                    .orElseThrow(() -> ApiException.notFound("该任务下不存在此上传记录"));
            if (!HuntingUpload.UNKNOWN.equals(record.getStatus()) || !expectedAttempts.equals(record.getAttempts())) {
                throw ApiException.conflict("上传记录已变化，请刷新后重新核实");
            }
            Candidate candidate = candidates.findById(record.getCandidateId());
            if (!CandidateClaimStatus.CLAIMED.equals(candidate.getClaimStatus())
                    || !record.getUploadKey().equals(candidate.getClaimToken())
                    || !task.getTaskId().equals(candidate.getReplyTaskId())
                    || Boolean.TRUE.equals(candidate.getCandidateIsUploaded()) || candidate.getPlatformAssetId() != null) {
                throw ApiException.conflict("候选人的抢占记录已变化，请核实后再处理");
            }
            Instant now = Instant.now();
            switch (action) {
                case CONFIRM_SENT -> {
                    record.setStatus(HuntingUpload.SENT);
                    record.setPlatformAssetId(asset);
                    record.setSentAt(now);
                    record.setLastError(null);
                }
                case CONFIRM_NOT_SENT_RELEASE -> {
                    record.setStatus(HuntingUpload.FAILED);
                    record.setLastError("人工确认未上传，释放候选人");
                }
                case CONFIRM_NOT_SENT_RETRY -> {
                    if (!fulfillable(task) || task.isCallbackRefreshPending() || stopReason(task) != null
                            || task.getCallbackBlockedStatus() != null || record.getAttempts() >= platformProps.getMaxUploadAttempts()) {
                        throw ApiException.conflict("任务不再接受上传重试或已超过重试上限，可确认未上传并释放");
                    }
                    record.setStatus(HuntingUpload.PENDING);
                    record.setLastError(null);
                }
            }
            // All upload state changes take the parent task lock. Flush before candidate CAS clears the context.
            record.setUpdatedAt(now);
            record.setReconciliationAction(action.name());
            record.setReconciledAt(now);
            record.setReconciledBy(operator);
            uploads.saveAndFlush(record);
            if (action == UploadReconciliation.CONFIRM_SENT) {
                task = recordSent(record, asset);
                if (STATUS_COMPLETED.equals(task.getCallbackStatus()) || STATUS_FAILED.equals(task.getCallbackStatus())) {
                    task.setCallbackRefreshPending(true);
                }
                if (stopReason(task) != null) {
                    task = discardNotStarted(task, stopReason(task));
                }
            } else if (action == UploadReconciliation.CONFIRM_NOT_SENT_RELEASE) {
                if (!candidates.releaseClaimed(record.getCandidateId(), record.getUploadKey())) {
                    throw ApiException.conflict("候选人的抢占记录已变化，未释放");
                }
                task = tasks.lockById(id);
            }
            task.setLastFulfillAt(null);
            return record;
        });
    }

    public enum UploadReconciliation { CONFIRM_SENT, CONFIRM_NOT_SENT_RELEASE, CONFIRM_NOT_SENT_RETRY }

    private Task requireManaged(Task task) {
        if (!TaskCancelService.managed(task) || task.getTargetCount() == null || task.getTargetCount() <= 0) {
            throw ApiException.notFound("寻人任务不存在");
        }
        return task;
    }

    private boolean callback(Task task, String status, String reason) {
        var result = platform.callback(task.getTaskId(), status,
                new Progress(task.getTargetCount(), task.getFoundCount(), task.getUploadedCount()), reason);
        boolean blocked = !result.success() && !result.retryable();
        task.setCallbackAt(Instant.now());
        task.setCallbackError(result.success() ? null : result.error() == null || result.error().isBlank()
                ? "平台回调失败" : result.error());
        task.setCallbackBlockedStatus(blocked ? status : null);
        task.setCallbackBlockedReason(blocked ? reason : null);
        if (result.success()) {
            task.setCallbackStatus(status);
        }
        return result.success();
    }

    private boolean transition(HuntingUpload record, String expected, String status, int increment, String assetId, String error) {
        return transition(record, expected, status, increment, assetId, error, record.getAttempts());
    }

    private boolean transition(HuntingUpload record, String expected, String status, int increment, String assetId,
                               String error, int expectedAttempts) {
        Instant now = Instant.now();
        return uploads.transition(record.getId(), expected, expectedAttempts, status, increment, now,
                HuntingUpload.SENT.equals(status) ? now : null, assetId, error) == 1;
    }

    private void defer(Task task, boolean progressed) {
        int rounds = task.getFulfillRounds();
        int initial = props.getFulfillInitialBackoffSeconds();
        int backoff = progressed || rounds == 0 ? initial : (int) Math.min(props.getFulfillMaxBackoffSeconds(),
                2L * task.getFulfillBackoffSeconds());
        task.setFulfillBackoffSeconds(backoff);
        task.setLastFulfillAt(Instant.now());
        task.setFulfillRounds(rounds + 1);
    }

    private int allowance() {
        int limit = props.getDailyUploadLimit();
        if (limit == 0) {
            return Integer.MAX_VALUE;
        }
        long sent = uploads.countByStatusAndSentAtGreaterThanEqual(HuntingUpload.SENT, Instant.now().truncatedTo(ChronoUnit.DAYS));
        return (int) Math.max(0, limit - sent);
    }

    private HuntingCondition condition(Task task) {
        try {
            return HuntingCondition.from(json.readTree(task.getParamsPayload()).path("payload"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("已受理寻人任务的参数无法读取", e);
        }
    }

    private boolean due(Task task) {
        return task.getLastFulfillAt() == null || (stopReason(task) != null && task.getCallbackError() == null)
                || !task.getLastFulfillAt().plusSeconds(task.getFulfillBackoffSeconds()).isAfter(Instant.now());
    }

    private boolean fulfillable(Task task) {
        return TaskCancelService.managed(task) && task.getTargetCount() != null && task.getTargetCount() > 0
                && !"REJECT".equals(task.getTaskStatus()) && (task.isCallbackRefreshPending()
                || (!"SUCCESS".equals(task.getTaskStatus()) && !STATUS_FAILED.equals(task.getCallbackStatus())
                && !STATUS_COMPLETED.equals(task.getCallbackStatus())));
    }

    private String stopReason(Task task) {
        if (!TaskCancelService.managed(task)) {
            return null;
        }
        if (!cancelled(task) && "FAILED".equals(task.getTaskStatus()) && !STATUS_FAILED.equals(task.getCallbackStatus())) {
            return "寻人任务失败";
        }
        return TaskCancelService.notStartedStopReason(task, Instant.now());
    }

    private boolean cancelled(Task task) {
        return TaskCancelService.requested(task);
    }

    private boolean reachedTarget(Task task) {
        return task.getUploadedCount() >= task.getTargetCount();
    }

    private static String uploadKey(String taskId, Integer candidateId) {
        try {
            byte[] key = (taskId + '\0' + candidateId).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Plan(int uploadedBefore, List<HuntingUpload> pending) {}
}
