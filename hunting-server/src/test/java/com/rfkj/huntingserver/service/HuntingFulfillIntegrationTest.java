package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.AgentPlatformProperties;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.CandidateClaimStatus;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.gateway.AgentPlatformGateway;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.HuntingUploadRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;

import static com.rfkj.huntingserver.gateway.AgentPlatformGateway.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = HuntingFulfillIntegrationTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:fulfill;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.quartz.job-store-type=memory"
})
class HuntingFulfillIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = Task.class)
    @EnableJpaRepositories(basePackageClasses = TaskRepo.class)
    @Import({HuntingFulfillService.class, HuntingMatchService.class, CandidateService.class,
            HuntingProperties.class, AgentPlatformProperties.class})
    static class Application {}

    @Autowired HuntingFulfillService service;
    @Autowired TaskRepo tasks;
    @Autowired CandidateRepo candidates;
    @Autowired HuntingUploadRepo uploads;
    @MockitoBean AgentPlatformGateway platform;
    @MockitoBean ResumeContentService resumes;

    @BeforeEach
    void setUp() {
        uploads.deleteAll();
        tasks.deleteAll();
        candidates.deleteAll();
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
        assertTrue(service.fulfill(task.getTaskId()));
        var record = uploads.findByTaskIdOrderByIdAsc(task.getTaskId()).getFirst();
        assertEquals("UNKNOWN", record.getStatus());
        assertEquals(CandidateClaimStatus.CLAIMED, candidates.findById(candidate.getId()).orElseThrow().getClaimStatus());
        Task another = task("hunting-3", 1);
        assertTrue(service.fulfill(another.getTaskId()));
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
