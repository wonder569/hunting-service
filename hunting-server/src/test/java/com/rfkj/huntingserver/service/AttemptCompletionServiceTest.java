package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.Task;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import com.rfkj.huntingserver.repo.TaskRepo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = AttemptCompletionServiceTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:attempt-completion;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.quartz.job-store-type=memory"
})
class AttemptCompletionServiceTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = Task.class)
    @EnableJpaRepositories(basePackageClasses = TaskRepo.class)
    @Import({AttemptCompletionService.class, TaskQueueService.class, CandidateResultIngestor.class,
            CandidateService.class, HuntingProperties.class})
    static class Application {}

    @Autowired AttemptCompletionService completion;
    @Autowired TaskRepo tasks;
    @Autowired TaskAttemptRepo attempts;
    @Autowired CandidateRepo candidates;
    @Autowired ChannelRepo channels;
    @MockitoBean ArtifactService artifacts;
    @MockitoSpyBean TaskQueueService queue;

    @BeforeEach
    void clean() {
        candidates.deleteAll();
        attempts.deleteAll();
        tasks.deleteAll();
        channels.deleteAll();
    }

    @Test
    void successCommitsCandidatesAndParentAndLosingReplayHasNoSideEffects() {
        var attempt = attempt(task("normal", false));
        assertTrue(succeed(attempt, Map.of("candidateName", "candidate", "externalId", "1")));
        assertFalse(succeed(attempt, Map.of("candidateName", "late", "externalId", "2")));

        var finished = attempts.findById(attempt.getId()).orElseThrow();
        assertEquals(TaskAttemptStatus.SUCCEEDED, finished.getStatus());
        assertNotNull(finished.getEndedAt());
        assertEquals("display", finished.getResultPayload());
        var candidate = candidates.findAll().getFirst();
        assertEquals(1, candidates.count());
        assertEquals(attempt.getId(), candidate.getSourceAttemptId());
        assertEquals("normal", candidate.getSourceTaskId());
        assertEquals("SUCCESS", tasks.findByTaskId("normal").getTaskStatus());
    }

    @Test
    void candidateWriteFailureRollsBackPriorRowsAndAllowsFreshRetry() {
        var attempt = attempt(task("write-failure", false));
        assertThrows(DataIntegrityViolationException.class, () -> completion.finish(attempt.getId(),
                TaskAttemptStatus.SUCCEEDED, "display", null, null, Map.of("candidates", List.of(
                        Map.of("candidateName", "first"), Map.of("candidateName", "x".repeat(256))))));

        assertStillActive(attempt);
        assertTrue(succeed(attempt, Map.of("candidateName", "retry")));
        assertEquals(1, candidates.count());
        assertEquals("SUCCESS", tasks.findByTaskId(attempt.getTaskId()).getTaskStatus());
    }

    @Test
    void rollupFailureRollsBackCandidateAndAttempt() {
        var attempt = attempt(task("rollup-failure", false));
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("rollup failed");
        }).when(queue).rollupTaskStatus(attempt.getTaskId());

        assertThrows(IllegalStateException.class, () -> succeed(attempt, Map.of("candidateName", "candidate")));
        assertStillActive(attempt);
    }

    @Test
    void serializesSiblingCompletionsAndRollsUpFailure() throws Exception {
        Task task = task("siblings", false);
        var first = attempt(task);
        var second = attempt(task);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var success = workers.submit(() -> {
                start.await();
                return succeed(first, Map.of("candidateName", "candidate"));
            });
            var failed = workers.submit(() -> {
                start.await();
                return completion.finish(second.getId(), TaskAttemptStatus.FAILED, null, "FAILED", "node failed",
                        Map.of("candidates", List.of(Map.of("candidateName", "not ingested"))));
            });
            start.countDown();
            assertTrue(success.get(10, TimeUnit.SECONDS));
            assertTrue(failed.get(10, TimeUnit.SECONDS));
        }
        assertEquals("FAILED", tasks.findByTaskId(task.getTaskId()).getTaskStatus());
        assertEquals(1, candidates.count());
    }

    @Test
    void managedTaskRollupRemainsOwnedByMqAndCancellationPreventsSuccessfulIngest() {
        var task = task("managed", true);
        var completed = attempt(task);
        assertTrue(succeed(completed, Map.of("candidateName", "collected")));
        assertEquals("RUNNING", tasks.findByTaskId(task.getTaskId()).getTaskStatus());
        assertEquals(1, candidates.count());

        var cancelled = attempt(task);
        task.setCancelRequested(true);
        tasks.saveAndFlush(task);
        assertTrue(succeed(cancelled, Map.of("candidateName", "late")));
        var finished = attempts.findById(cancelled.getId()).orElseThrow();
        assertEquals(TaskAttemptStatus.CANCELLED, finished.getStatus());
        assertEquals("TASK_CANCELLED", finished.getErrorCode());
        assertNull(finished.getResultPayload());
        assertEquals("RUNNING", tasks.findByTaskId(task.getTaskId()).getTaskStatus());
        assertEquals(1, candidates.count());
    }

    private boolean succeed(TaskAttempt attempt, Map<String, String> row) {
        return completion.finish(attempt.getId(), TaskAttemptStatus.SUCCEEDED, "display", null, null,
                Map.of("candidates", List.of(row)));
    }

    private void assertStillActive(TaskAttempt attempt) {
        var active = attempts.findById(attempt.getId()).orElseThrow();
        assertEquals(TaskAttemptStatus.RUNNING, active.getStatus());
        assertNull(active.getResultPayload());
        assertNull(active.getEndedAt());
        assertEquals(0, candidates.count());
        assertEquals("RUNNING", tasks.findByTaskId(attempt.getTaskId()).getTaskStatus());
    }

    private Task task(String taskId, boolean managed) {
        var task = new Task();
        task.setTaskId(taskId);
        task.setTaskType("COLLECT");
        task.setTaskStatus("RUNNING");
        if (managed) {
            task.setMqRequestKey(taskId);
        }
        return tasks.saveAndFlush(task);
    }

    private TaskAttempt attempt(Task task) {
        var channel = channels.save(new Channel(null, "channel", "https://channel.example", null, null, null));
        var attempt = new TaskAttempt();
        attempt.setTaskId(task.getTaskId());
        attempt.setToolName("collect");
        attempt.setChannelId(channel.getId());
        attempt.setStatus(TaskAttemptStatus.RUNNING);
        return attempts.saveAndFlush(attempt);
    }
}
