package com.rfkj.huntingserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfkj.huntingserver.config.AgentPlatformProperties;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.dto.HuntingCondition;
import com.rfkj.huntingserver.entity.Candidate;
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
            if (send(upload)) {
                tx.executeWithoutResult(ignored -> {
                    Task task = tasks.lockByTaskId(taskId);
                    if (task != null && !terminal(task) && !cancelled(task) && !reachedTarget(task)) {
                        callback(task, STATUS_HUNTING, "已回传新简历，继续寻人");
                    }
                });
            }
        }
        return Boolean.TRUE.equals(tx.execute(ignored -> finish(taskId, plan.uploadedBefore())));
    }

    private Plan prepare(String taskId) {
        Task task = tasks.lockByTaskId(taskId);
        if (task == null || task.getTargetCount() == null || task.getTargetCount() <= 0 || terminal(task) || !due(task)) {
            return null;
        }
        var records = uploads.findByTaskIdOrderByIdAsc(taskId);
        if (records.stream().anyMatch(r -> HuntingUpload.SENDING.equals(r.getStatus()))) {
            return null;
        }
        if (cancelled(task) || "FAILED".equals(task.getTaskStatus()) || reachedTarget(task) || expired(task)) {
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
        int needed = Math.min(20, task.getTargetCount() - task.getUploadedCount() - pending.size());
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

    private boolean send(HuntingUpload record) {
        var start = tx.execute(ignored -> {
            Task task = tasks.lockByTaskId(record.getTaskId());
            if (task == null || terminal(task) || cancelled(task) || expired(task) || reachedTarget(task)
                    || uploads.countByTaskIdAndStatus(record.getTaskId(), HuntingUpload.SENDING) > 0 || allowance() <= 0) {
                return false;
            }
            return transition(record, HuntingUpload.PENDING, HuntingUpload.SENDING, 1, null, null);
        });
        if (!Boolean.TRUE.equals(start)) {
            return false;
        }
        ResumeUpload request;
        try {
            Candidate candidate = candidates.findById(record.getCandidateId());
            var resume = resumes.fetch(candidate);
            var mime = resume.mimeType().split(";", 2)[0].trim();
            if (!mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")
                    || (!props.getAllowedMimeTypes().isEmpty() && props.getAllowedMimeTypes().stream().noneMatch(mime::equalsIgnoreCase))) {
                complete(record, HuntingUpload.FAILED, null, "简历 MIME 不在回传白名单内或格式无效");
                return false;
            }
            String source = candidates.resolveSourceCode(candidate.getRelateChannel(), candidate.getCandidateSource());
            if (source == null || source.isBlank()) {
                complete(record, HuntingUpload.FAILED, null, "缺少渠道标识");
                return false;
            }
            request = new ResumeUpload(source, record.getExternalId(), candidate.getCandidateName(),
                    candidate.getCandidateOnlineLink(), resume.fileName(), mime, resume.content());
        } catch (ApiException e) {
            complete(record, e.getStatus() >= 500 ? retryStatus(record) : HuntingUpload.FAILED, null, "无法读取简历产物");
            return false;
        }
        Task current = tasks.findByTaskId(record.getTaskId());
        if (current == null || cancelled(current) || terminal(current) || expired(current)) {
            complete(record, HuntingUpload.FAILED, null, "任务已停止，未发起上传");
            return false;
        }
        var result = platform.uploadCandidate(record.getTaskId(), request);
        boolean rejectedForRateLimit = result.error() != null && result.error().equals("HTTP 429");
        String status = result.success() ? HuntingUpload.SENT : result.retryable()
                ? (rejectedForRateLimit ? retryStatus(record) : HuntingUpload.UNKNOWN) : HuntingUpload.FAILED;
        complete(record, status, result.assetId(), result.error());
        return result.success();
    }

    private String retryStatus(HuntingUpload record) {
        return record.getAttempts() + 1 < platformProps.getMaxUploadAttempts() ? HuntingUpload.PENDING : HuntingUpload.FAILED;
    }

    private void complete(HuntingUpload record, String status, String assetId, String error) {
        tx.executeWithoutResult(ignored -> {
            Task task = tasks.lockByTaskId(record.getTaskId());
            if (task == null || !transition(record, HuntingUpload.SENDING, status, 0, assetId, error)) {
                return;
            }
            if (HuntingUpload.SENT.equals(status)) {
                if (!candidates.markReplied(record.getCandidateId(), record.getUploadKey(), assetId)) {
                    throw new IllegalStateException("已上传的候选人失去抢占记录");
                }
                task = tasks.lockByTaskId(record.getTaskId());
                task.setUploadedCount(task.getUploadedCount() + 1);
            } else if (HuntingUpload.FAILED.equals(status)) {
                candidates.releaseClaimed(record.getCandidateId(), record.getUploadKey());
            }
        });
    }

    private boolean finish(String taskId, int uploadedBefore) {
        Task task = tasks.lockByTaskId(taskId);
        if (task == null || terminal(task) || uploads.countByTaskIdAndStatus(taskId, HuntingUpload.SENDING) > 0) {
            return false;
        }
        boolean stopped = cancelled(task) || "FAILED".equals(task.getTaskStatus());
        if (stopped || reachedTarget(task) || expired(task)) {
            if (cancelled(task) && attempts.findByTaskIdOrderByIdAsc(taskId).stream().anyMatch(a ->
                    TaskAttemptStatus.QUEUED.equals(a.getStatus()) || TaskAttemptStatus.ACTIVE.contains(a.getStatus()))) {
                defer(task, false);
                return false;
            }
            for (var record : uploads.findByTaskIdOrderByIdAsc(taskId)) {
                if (transition(record, HuntingUpload.PENDING, HuntingUpload.FAILED, 0, null, "任务已结束")) {
                    candidates.releaseClaimed(record.getCandidateId(), record.getUploadKey());
                }
            }
            task = tasks.lockByTaskId(taskId);
            boolean success = !stopped && reachedTarget(task);
            if (callback(task, success ? STATUS_COMPLETED : STATUS_FAILED,
                    success ? "已达到目标数量" : cancelled(task) ? TaskCancelService.CANCEL_REASON
                            : stopped ? "寻人任务失败" : "任务到期，未达到目标数量")) {
                task.setTaskStatus(success ? "SUCCESS" : "FAILED");
            }
            defer(task, false);
            return false;
        }
        boolean progressed = task.getUploadedCount() > uploadedBefore;
        if (!progressed || task.getCallbackError() != null) {
            callback(task, STATUS_HUNTING, "等待结果集补齐");
        }
        defer(task, progressed);
        return allowance() > 0 && uploads.countByTaskIdAndStatus(taskId, HuntingUpload.PENDING)
                < task.getTargetCount() - task.getUploadedCount();
    }

    public void recoverUnconfirmedUploads() {
        Instant cutoff = Instant.now().minusSeconds(props.getClaimTimeoutSeconds());
        for (var record : uploads.findByStatusAndUpdatedAtBeforeOrderByIdAsc(HuntingUpload.SENDING, cutoff, PageRequest.of(0, 50))) {
            // The upstream create request may already have succeeded and has no idempotency key.
            complete(record, HuntingUpload.UNKNOWN, null, "上传结果未确认，禁止自动重发");
        }
    }

    private boolean callback(Task task, String status, String reason) {
        var result = platform.callback(task.getTaskId(), status,
                new Progress(task.getTargetCount(), task.getFoundCount(), task.getUploadedCount()), reason);
        task.setCallbackAt(Instant.now());
        task.setCallbackError(result.error());
        if (result.success()) {
            task.setCallbackStatus(status);
        }
        return result.success();
    }

    private boolean transition(HuntingUpload record, String expected, String status, int increment, String assetId, String error) {
        Instant now = Instant.now();
        return uploads.transition(record.getId(), expected, status, increment, now,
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
        return task.getLastFulfillAt() == null || ((cancelled(task) || expired(task)) && task.getCallbackError() == null)
                || !task.getLastFulfillAt().plusSeconds(task.getFulfillBackoffSeconds()).isAfter(Instant.now());
    }

    private boolean terminal(Task task) {
        return "REJECT".equals(task.getTaskStatus()) || "SUCCESS".equals(task.getTaskStatus())
                || STATUS_FAILED.equals(task.getCallbackStatus()) || STATUS_COMPLETED.equals(task.getCallbackStatus());
    }

    private boolean cancelled(Task task) {
        return Boolean.TRUE.equals(task.getCancelRequested());
    }

    private boolean reachedTarget(Task task) {
        return task.getUploadedCount() >= task.getTargetCount();
    }

    private boolean expired(Task task) {
        return task.getTaskEndTime() != null && !task.getTaskEndTime().isAfter(Instant.now());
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
