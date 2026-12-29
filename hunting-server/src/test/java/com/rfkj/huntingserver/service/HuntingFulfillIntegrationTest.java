package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.AgentPlatformProperties;
import com.rfkj.huntingserver.config.AjaxAuthenticationEntryPoint;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.config.SecurityConfig;
import com.rfkj.huntingserver.controller.TaskController;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateClaimStatus;
import com.rfkj.huntingserver.entity.HuntingUpload;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.HuntingUploadRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.scheduling.HuntingFulfillJob;
import com.rfkj.huntingserver.security.JwtTokenService;
import com.rfkj.huntingserver.security.RefreshTokenCookie;
import com.rfkj.huntingserver.security.RefreshTokenService;
import com.rfkj.huntingserver.web.ApiException;
import com.rfkj.huntingserver.web.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;

import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.rfkj.huntingserver.service.HuntingFulfillService.UploadReconciliation.*;

@SpringBootTest(classes = HuntingFulfillIntegrationTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:fulfill;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.quartz.job-store-type=memory",
        "spring.ai.mcp.client.enabled=false", "spring.ai.mcp.server.enabled=false",
        "app.security.jwt.secret=hunting-integration-test-secret-at-least-32-bytes"
})
class HuntingFulfillIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = Task.class)
    @EnableJpaRepositories(basePackageClasses = TaskRepo.class)
    @Import({HuntingFulfillService.class, HuntingMatchService.class, CandidateService.class,
            HuntingProperties.class, AgentPlatformProperties.class, HuntingFulfillJob.class,
            TaskController.class, TaskService.class, SecurityConfig.class, AjaxAuthenticationEntryPoint.class,
            JwtTokenService.class, RefreshTokenService.class, RefreshTokenCookie.class, ApiExceptionHandler.class})
    static class Application {}

    @Autowired HuntingFulfillService service;
    @Autowired TaskRepo tasks;
    @Autowired CandidateRepo candidates;
    @Autowired HuntingUploadRepo uploads;
    @Autowired TaskAttemptRepo attempts;
    @Autowired HuntingFulfillJob job;
    @Autowired UserRepo users;
    @Autowired JwtTokenService jwt;
    @Autowired WebApplicationContext context;
    @Autowired FilterChainProxy security;
    @MockitoBean AgentPlatformGateway platform;
    @MockitoBean ResumeContentService resumes;
    @MockitoBean ScheduledTaskService scheduledTasks;
    MockMvc mvc;
    String auth;

    @BeforeEach
    void setUp() {
        uploads.deleteAll();
        attempts.deleteAll();
        tasks.deleteAll();
        candidates.deleteAll();
        if (users.count() == 0) {
            User user = new User();
            user.setUsername("operator");
            user.setPassword("unused");
            user.setEnabled(true);
            users.save(user);
        }
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        auth = "Bearer " + jwt.issue("operator");
        when(platform.isEnabled()).thenReturn(true);
        when(platform.callback(anyString(), anyString(), any(), anyString())).thenReturn(CallbackResult.ok());
        when(platform.uploadCandidate(anyString(), any())).thenReturn(UploadResult.ok("asset-1", "remote-1"));
        when(resumes.fetch(any())).thenReturn(new ResumeContentService.ResumeContent(new byte[]{1}, "resume.pdf", "application/pdf"));
    }

    @Test
    void uploadsPartialThenCompletesOnlyAfterReachingTarget() {
        Task task = task("hunting-1", 2);
        Candidate first = candidate("first");
        assertEquals(java.util.List.of(task.getTaskId()), tasks.findDueHuntingTasks(Instant.now(), PageRequest.of(0, 10)));
        assertTrue(service.fulfill(task.getTaskId()));
        Task partial = tasks.findByTaskId(task.getTaskId());
        assertEquals("RUNNING", partial.getTaskStatus());
        assertEquals(1, partial.getFoundCount());
        assertEquals(1, partial.getUploadedCount());
        assertEquals(CandidateClaimStatus.REPLIED, candidates.findById(first.getId()).orElseThrow().getClaimStatus());
        verify(platform, never()).callback(anyString(), eq(STATUS_COMPLETED), any(), anyString());
        assertTrue(tasks.findDueHuntingTasks(Instant.now(), PageRequest.of(0, 10)).isEmpty());

        candidate("second");
        partial.setLastFulfillAt(Instant.EPOCH);
        tasks.saveAndFlush(partial);
        assertFalse(service.fulfill(task.getTaskId()));
        assertEquals("SUCCESS", tasks.findByTaskId(task.getTaskId()).getTaskStatus());
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_COMPLETED), eq(new Progress(2, 2, 2)), anyString());
        service.fulfill(task.getTaskId());
        verify(platform, times(2)).uploadCandidate(eq(task.getTaskId()), any());
    }

    @Test
    void ambiguousUploadIsNotRetriedOrReleasedToAnotherTask() {
        Task task = task("hunting-2", 1);
        Candidate candidate = candidate("unknown");
        when(platform.uploadCandidate(anyString(), any())).thenReturn(UploadResult.fail(true, "网络异常"));
        assertFalse(service.fulfill(task.getTaskId()));
        var record = uploads.findByTaskIdOrderByIdAsc(task.getTaskId()).getFirst();
        assertEquals(HuntingUpload.UNKNOWN, record.getStatus());
        assertEquals(CandidateClaimStatus.CLAIMED, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        Task another = task("hunting-3", 1);
        assertTrue(service.fulfill(another.getTaskId()));
        candidate("replacement");
        makeDue(task);
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform, times(1)).uploadCandidate(anyString(), any());
    }

    @Test
    void cancellationDoesNotUploadOrSendCompleted() {
        Task task = task("hunting-4", 1);
        task.setCancelRequested(true);
        tasks.saveAndFlush(task);
        candidate("unused");
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_FAILED), eq(new Progress(1, 0, 0)), anyString());
        verify(platform, never()).uploadCandidate(anyString(), any());
        assertEquals("FAILED", tasks.findByTaskId(task.getTaskId()).getTaskStatus());
    }

    @Test
    void expiredShortageIsReportedAsFailedRatherThanCompleted() {
        Task task = task("hunting-5", 2);
        task.setTaskEndTime(Instant.EPOCH);
        tasks.saveAndFlush(task);
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_FAILED), eq(new Progress(2, 0, 0)), anyString());
        verify(platform, never()).callback(anyString(), eq(STATUS_COMPLETED), any(), anyString());
    }

    @Test
    void permanentCallbackStopsAutomaticRetryAndCanBeRetriedOnlyByAuthenticatedOperator() throws Exception {
        Task task = task("blocked-initial", 1);
        when(platform.callback(eq(task.getTaskId()), eq(STATUS_QUEUED), any(), anyString()))
                .thenReturn(CallbackResult.fail(false, "HTTP 403"), CallbackResult.ok());
        assertFalse(service.fulfill(task.getTaskId()));
        Task blocked = makeDue(task);
        assertEquals(STATUS_QUEUED, blocked.getCallbackBlockedStatus());
        assertEquals("HTTP 403", blocked.getCallbackError());
        assertNull(blocked.getCallbackStatus());
        assertTrue(tasks.findDueHuntingTasks(Instant.now(), PageRequest.of(0, 10)).isEmpty());
        assertFalse(service.fulfill(task.getTaskId()));

        String retry = "/api/tasks/{id}/hunting-callback/retry";
        mvc.perform(get("/api/tasks/{id}", task.getId()).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.callbackBlockedStatus").value(STATUS_QUEUED));
        mvc.perform(get("/api/tasks").param("callbackBlockedStatus", STATUS_QUEUED).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(delete("/api/tasks/{id}", task.getId()).header("Authorization", auth)).andExpect(status().isConflict());
        mvc.perform(post(retry, task.getId())).andExpect(status().isUnauthorized());
        verify(platform, times(1)).callback(anyString(), anyString(), any(), anyString());
        mvc.perform(post(retry, task.getId()).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.callbackStatus").value(STATUS_QUEUED));
        assertNull(tasks.findByTaskId(task.getTaskId()).getCallbackBlockedStatus());
        mvc.perform(post(retry, task.getId()).header("Authorization", auth)).andExpect(status().isConflict());
    }

    @Test
    void temporaryCallbackContinuesAfterBackoffAndPermanentFinalFailureIsNotAutomaticallyRepeated() {
        Task task = task("blocked-final", 1);
        candidate("for-final");
        when(platform.callback(eq(task.getTaskId()), eq(STATUS_COMPLETED), any(), anyString()))
                .thenReturn(CallbackResult.fail(true, "HTTP 503"), CallbackResult.fail(false, "HTTP 400"), CallbackResult.ok());
        assertFalse(service.fulfill(task.getTaskId()));
        Task temporary = tasks.findByTaskId(task.getTaskId());
        assertNull(temporary.getCallbackBlockedStatus());
        assertEquals("HTTP 503", temporary.getCallbackError());
        assertTrue(tasks.findDueHuntingTasks(Instant.now(), PageRequest.of(0, 10)).isEmpty());
        makeDue(task);
        assertFalse(service.fulfill(task.getTaskId()));
        assertEquals(STATUS_COMPLETED, makeDue(task).getCallbackBlockedStatus());
        assertFalse(service.fulfill(task.getTaskId()));
        assertEquals("SUCCESS", service.retryBlockedCallback(task.getId()).getTaskStatus());
        verify(platform, times(3)).callback(eq(task.getTaskId()), eq(STATUS_COMPLETED), eq(new Progress(1, 1, 1)), anyString());
        verify(platform, times(1)).uploadCandidate(anyString(), any());
    }

    @Test
    void confirmingUnknownViaAuthenticatedApiCountsExactlyOnceAndFinishesWithoutReupload() throws Exception {
        Task task = task("confirm-sent", 1);
        Candidate candidate = candidate("actual-upload");
        var record = ambiguous(task);
        String list = "/api/tasks/{id}/hunting-uploads/unknown";
        String reconcile = "/api/tasks/{id}/hunting-uploads/{uploadId}/reconcile";
        String body = "{\"action\":\"CONFIRM_SENT\",\"expectedAttempts\":1,\"assetId\":\"verified-asset\"}";
        mvc.perform(get(list, task.getId())).andExpect(status().isUnauthorized());
        mvc.perform(post(reconcile, task.getId(), record.getId()).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(list, task.getId()).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value(HuntingUpload.UNKNOWN));
        mvc.perform(post(reconcile, task.getId(), record.getId()).contentType("application/json").content(body)
                .header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(HuntingUpload.SENT))
                .andExpect(jsonPath("$.reconciledBy").value("operator"));
        mvc.perform(post(reconcile, task.getId(), record.getId()).contentType("application/json").content(body)
                .header("Authorization", auth)).andExpect(status().isConflict());
        assertEquals(CandidateClaimStatus.REPLIED, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        assertEquals("verified-asset", candidates.findById(candidate.getId()).orElseThrow().getPlatformAssetId());
        assertEquals(List.of(task.getTaskId()), tasks.findDueHuntingTasks(Instant.now(), PageRequest.of(0, 10)));
        service.fulfill(task.getTaskId());
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_COMPLETED), eq(new Progress(1, 1, 1)), anyString());
        verify(platform, times(1)).uploadCandidate(anyString(), any());
    }

    @Test
    void confirmingNotUploadedReusesExistingClaimOrSafelyReleasesIt() {
        Task task = task("retry-or-release", 1);
        Candidate candidate = candidate("unconfirmed-twice");
        var record = ambiguous(task);
        assertEquals(HuntingUpload.PENDING, service.reconcileUpload(task.getId(), record.getId(),
                CONFIRM_NOT_SENT_RETRY, 1, null, "operator").getStatus());
        assertEquals(CandidateClaimStatus.CLAIMED, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        service.fulfill(task.getTaskId());
        assertEquals(2, uploads.findById(record.getId()).orElseThrow().getAttempts());
        assertEquals(409, assertThrows(ApiException.class, () -> service.reconcileUpload(task.getId(), record.getId(),
                CONFIRM_NOT_SENT_RELEASE, 1, null, "operator")).getStatus());
        assertEquals(HuntingUpload.FAILED, service.reconcileUpload(task.getId(), record.getId(),
                CONFIRM_NOT_SENT_RELEASE, 2, null, "operator").getStatus());
        assertEquals(CandidateClaimStatus.AVAILABLE, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        assertEquals(1, tasks.findByTaskId(task.getTaskId()).getFoundCount());
        assertEquals(0, tasks.findByTaskId(task.getTaskId()).getUploadedCount());
        service.fulfill(task.getTaskId());
        verify(platform, times(2)).uploadCandidate(eq(task.getTaskId()), any());
        assertEquals(1, uploads.findByTaskIdOrderByIdAsc(task.getTaskId()).size());
    }

    @Test
    void confirmingUnknownAfterExpiryRefreshesAcknowledgedTerminalCountsWithoutReopening() {
        Task task = task("confirm-expired", 1);
        candidate("expired-unknown");
        var record = ambiguous(task);
        Task expired = tasks.findByTaskId(task.getTaskId());
        expired.setTaskEndTime(Instant.EPOCH);
        tasks.saveAndFlush(expired);
        service.fulfill(task.getTaskId());
        assertEquals(409, assertThrows(ApiException.class, () -> service.reconcileUpload(task.getId(), record.getId(),
                CONFIRM_NOT_SENT_RETRY, 1, null, "operator")).getStatus());
        service.reconcileUpload(task.getId(), record.getId(), CONFIRM_SENT, 1, "asset", "operator");
        assertTrue(tasks.findByTaskId(task.getTaskId()).isCallbackRefreshPending());
        service.fulfill(task.getTaskId());
        assertFalse(tasks.findByTaskId(task.getTaskId()).isCallbackRefreshPending());
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_FAILED), eq(new Progress(1, 1, 1)), anyString());
        verify(platform, never()).callback(anyString(), eq(STATUS_COMPLETED), any(), anyString());
    }

    @Test
    void staleSendingBecomesUnknownAndNeverAutomaticallyResends() {
        Task task = task("recover-sending", 1);
        Candidate candidate = candidate("stale-in-flight");
        var record = ambiguous(task);
        record.setStatus(HuntingUpload.SENDING);
        record.setUpdatedAt(Instant.EPOCH);
        uploads.saveAndFlush(record);
        service.recoverUnconfirmedUploads();
        assertEquals(HuntingUpload.UNKNOWN, uploads.findById(record.getId()).orElseThrow().getStatus());
        assertEquals(CandidateClaimStatus.CLAIMED, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        makeDue(task);
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform, times(1)).uploadCandidate(anyString(), any());
    }

    @Test
    void retryingBlockedProgressAfterDeadlineSendsFailedRatherThanStaleProgress() {
        Task task = task("expired-while-blocked", 1);
        when(platform.callback(eq(task.getTaskId()), eq(STATUS_QUEUED), any(), anyString()))
                .thenReturn(CallbackResult.fail(false, "HTTP 403"));
        assertFalse(service.fulfill(task.getTaskId()));
        Task expired = tasks.findByTaskId(task.getTaskId());
        expired.setTaskEndTime(Instant.EPOCH);
        tasks.saveAndFlush(expired);
        assertEquals(STATUS_FAILED, service.retryBlockedCallback(task.getId()).getCallbackStatus());
        verify(platform, times(1)).callback(eq(task.getTaskId()), eq(STATUS_QUEUED), any(), anyString());
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_FAILED), eq(new Progress(1, 0, 0)),
                eq(TaskCancelService.EXPIRED_REASON));
    }

    @Test
    void scheduledCleanupCancelsOnlyUnstartedAttemptsForFullAndExpiredTasksEvenIfPlatformUnavailable() {
        Task full = task("full-cleanup", 1);
        full.setUploadedCount(1);
        full.setCallbackBlockedStatus(STATUS_COMPLETED);
        tasks.saveAndFlush(full);
        Task expired = task("expired-cleanup", 2);
        expired.setTaskEndTime(Instant.EPOCH);
        tasks.saveAndFlush(expired);
        var queued = attempt(full, TaskAttemptStatus.QUEUED);
        var running = attempt(full, TaskAttemptStatus.RUNNING);
        var submitted = attempt(expired, TaskAttemptStatus.SUBMITTED);
        when(platform.isEnabled()).thenReturn(false);
        job.run();
        assertEquals(TaskAttemptStatus.CANCELLED, attempts.findById(queued.getId()).orElseThrow().getStatus());
        assertEquals("COLLECTION_STOPPED", attempts.findById(queued.getId()).orElseThrow().getErrorCode());
        assertEquals(TaskAttemptStatus.RUNNING, attempts.findById(running.getId()).orElseThrow().getStatus());
        assertEquals(TaskAttemptStatus.CANCELLED, attempts.findById(submitted.getId()).orElseThrow().getStatus());
        assertEquals("COLLECTION_STOPPED", attempts.findById(submitted.getId()).orElseThrow().getErrorCode());
        assertFalse(tasks.findByTaskId(full.getTaskId()).getCancelRequested());
        assertFalse(tasks.findByTaskId(expired.getTaskId()).getCancelRequested());
        verify(platform, never()).callback(anyString(), anyString(), any(), anyString());
    }

    @Test
    void cancellationWaitsForManualConfirmationWhenNodeStopWasUnknown() {
        Task task = task("cancel-await-review", 1);
        task.setCancelRequested(true);
        tasks.saveAndFlush(task);
        TaskAttempt review = attempt(task, TaskAttemptStatus.NEEDS_REVIEW);
        review.setErrorCode("OUTCOME_UNKNOWN");
        attempts.saveAndFlush(review);
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform, never()).callback(eq(task.getTaskId()), eq(STATUS_FAILED), any(), anyString());
        review.setStatus(TaskAttemptStatus.CANCELLED);
        attempts.saveAndFlush(review);
        makeDue(task);
        assertFalse(service.fulfill(task.getTaskId()));
        verify(platform).callback(eq(task.getTaskId()), eq(STATUS_FAILED), any(), anyString());
    }

    private HuntingUpload ambiguous(Task task) {
        when(platform.uploadCandidate(anyString(), any())).thenReturn(UploadResult.fail(true, "网络异常"));
        assertFalse(service.fulfill(task.getTaskId()));
        return uploads.findByTaskIdOrderByIdAsc(task.getTaskId()).getFirst();
    }

    private Task makeDue(Task task) {
        Task current = tasks.findByTaskId(task.getTaskId());
        current.setLastFulfillAt(Instant.EPOCH);
        return tasks.saveAndFlush(current);
    }

    private TaskAttempt attempt(Task task, String status) {
        TaskAttempt attempt = new TaskAttempt();
        attempt.setTaskId(task.getTaskId());
        attempt.setStatus(status);
        attempt.setToolName("test-tool");
        return attempts.saveAndFlush(attempt);
    }

    private Task task(String id, int count) {
        Task task = new Task();
        task.setTaskId(id);
        task.setTaskType("COLLECT");
        task.setTaskStatus("PENDING");
        task.setMqRequestKey(id);
        task.setTargetCount(count);
        task.setFoundCount(0);
        task.setUploadedCount(0);
        task.setParamsPayload("{\"payload\":{\"hunting_condition\":{}}}");
        return tasks.saveAndFlush(task);
    }

    private Candidate candidate(String id) {
        Candidate candidate = new Candidate();
        candidate.setCandidateSource("51job");
        candidate.setExternalId(id);
        candidate.setCandidateName("测试候选人");
        candidate.setResumeFileUri("https://example.test/resume.pdf");
        candidate.setCollectedAt(Instant.now());
        return candidates.saveAndFlush(candidate);
    }
}
