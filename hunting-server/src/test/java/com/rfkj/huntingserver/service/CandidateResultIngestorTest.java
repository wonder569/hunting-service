package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.CandidateUpsert;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.TaskAttempt;
import com.rfkj.huntingserver.entity.TaskAttemptStatus;
import com.rfkj.huntingserver.repo.AccountRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.TaskAttemptRepo;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CandidateResultIngestorTest {
    private static final String FILE = "a".repeat(64) + ".png";
    private static final String NODE_URI = "hunting-artifact:///" + FILE;
    private static final String SERVER_URI = "https://files.example/files/artifacts/" + FILE;
    private static final String QCWY = "https://ehire.51job.com";

    private final CandidateService candidates = mock(CandidateService.class);
    private final ChannelRepo channels = mock(ChannelRepo.class);
    private final TaskAttemptRepo attempts = mock(TaskAttemptRepo.class);
    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final CandidateResultIngestor ingestor = new CandidateResultIngestor(candidates, channels,
            mock(AccountRepo.class), attempts, artifacts);

    @Test
    void legacySearchUsesBoundContextAndCorrelatesArtifactByReference() {
        TaskAttempt attempt = attempt("qcwy_talent_search");
        when(channels.findById(4)).thenReturn(Optional.of(new Channel(4, "前程无忧", QCWY, null, null, null)));
        var result = Map.of("code", 200, "ok", true,
                "results", List.of(Map.of("resumeId", "42", "resumeFile", NODE_URI,
                        "relateChannel", 999, "candidateChatStatus", "已沟通")),
                "artifacts", List.of(Map.of("uri", "https://other.example/no-match.png"),
                        Map.of("uri", SERVER_URI, "node_uri", NODE_URI, "size", 123, "mime_type", "image/png")));
        assertEquals(1, ingestor.ingestAttempt(attempt, result));
        CandidateUpsert row = captured();
        assertEquals("42", row.getExternalId());
        assertEquals("42", row.getCandidateName());
        assertEquals(QCWY, row.getCandidateSource());
        assertEquals(4, row.getRelateChannel());
        assertEquals(5, row.getRelateAccount());
        assertEquals(6L, row.getSourceAttemptId());
        assertEquals("queued-task", row.getSourceTaskId());
        assertNull(row.getCandidateChatStatus());
        assertEquals(SERVER_URI, row.getResumeFileUri());
        assertEquals(FILE, row.getResumeFileName());
        assertEquals("image/png", row.getResumeMimeType());
        assertEquals(123L, row.getResumeSize());
        verifyNoInteractions(artifacts);
    }

    @Test
    void scheduledExplicitRowsAreIsolatedAndCanReferenceSuccessfulNodeAttempt() {
        TaskAttempt attempt = attempt("collect");
        when(attempts.findById(6L)).thenReturn(Optional.of(attempt));
        when(channels.findById(4)).thenReturn(Optional.of(new Channel(4, "前程无忧", QCWY, null, null, null)));
        var result = Map.of("sourceAttemptId", 6L, "candidates", List.of(
                Map.of("candidateName", "invalid", "resumeFileUri", "file:///bad"),
                Map.of("candidateName", "valid", "resumeFileUri", NODE_URI,
                        "profile_raw_json", Map.of("age", 30))));
        assertEquals(1, ingestor.ingestScheduled("run-id", result));
        CandidateUpsert row = captured();
        assertEquals("valid", row.getCandidateName());
        assertEquals("run-id", row.getSourceTaskId());
        assertEquals(6L, row.getSourceAttemptId());
        assertEquals(NODE_URI, row.getResumeFileUri());
        assertEquals(Map.of("age", 30), row.getProfileRaw());
    }

    @Test
    void onlyDeclaredCandidatesOrKnownLegacyResultsAreConsumed() {
        var legacy = List.of(Map.of("resumeId", "42", "resumeFile", SERVER_URI));
        assertEquals(0, ingestor.ingestAttempt(attempt("qcwy_chat_read"), Map.of("results", legacy)));
        assertEquals(0, ingestor.ingestScheduled("run", Map.of("results", legacy)));
        assertEquals(0, ingestor.ingestScheduled("run", Map.of("ok", false, "candidates", legacy)));
        assertEquals(0, ingestor.ingestScheduled("run", Map.of("code", 500, "candidates", legacy)));
        assertEquals(0, ingestor.ingestScheduled("run", Map.of("conversations", legacy)));
        verifyNoInteractions(candidates);
        assertEquals(1, ingestor.ingestScheduled("run", Map.of("ok", true, "code", 200,
                "keyword", "keyword", "collected", 1, "results", legacy)));
        assertEquals(QCWY, captured().getCandidateSource());
    }

    @Test
    void scheduledNodeOnlyReferenceWithoutOriginIsNotPersisted() {
        var absent = java.nio.file.Path.of("missing-candidate-artifact", FILE);
        when(artifacts.resolve(FILE)).thenReturn(absent);
        var result = Map.of("candidateSource", QCWY, "candidates", List.of(
                Map.of("resumeId", "42", "resumeFile", NODE_URI)));
        assertEquals(0, ingestor.ingestScheduled("run", result));
        verify(artifacts).resolve(FILE);
        verifyNoInteractions(candidates);
    }

    @Test
    void malformedRowsDoNotPreventMappingValidRows() {
        when(channels.findById(4)).thenReturn(Optional.of(new Channel(4, "前程无忧", QCWY, null, null, null)));
        var result = Map.of("candidates", List.of(
                Map.of("candidateName", "bad-type", "resumeSize", Map.of("invalid", 1)),
                Map.of("candidateName", "bad-uri", "resumeFileUri", "https:// bad"),
                Map.of("candidateName", "valid")));

        assertEquals(1, ingestor.ingestAttempt(attempt("collect"), result));
        assertEquals("valid", captured().getCandidateName());
    }

    @Test
    void writeFailureIsNotSwallowedOrRetriedInTheSameTransaction() {
        when(channels.findById(4)).thenReturn(Optional.of(new Channel(4, "前程无忧", QCWY, null, null, null)));
        var result = Map.of("candidates", List.of(Map.of("candidateName", "candidate", "externalId", "42")));
        var failure = new DataIntegrityViolationException("database write failure");
        when(candidates.upsert(any())).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> ingestor.ingestAttempt(attempt("collect"), result)));
        verify(candidates).upsert(any());
    }

    @Test
    void repositoryLookupFailureIsNotTreatedAsMalformedInput() {
        var failure = new DataAccessResourceFailureException("database unavailable");
        when(channels.findById(4)).thenThrow(failure);
        var result = Map.of("candidates", List.of(Map.of("candidateName", "candidate")));

        assertSame(failure, assertThrows(DataAccessResourceFailureException.class,
                () -> ingestor.ingestAttempt(attempt("collect"), result)));
        verifyNoInteractions(candidates);
    }

    private CandidateUpsert captured() {
        var captor = ArgumentCaptor.forClass(CandidateUpsert.class);
        verify(candidates).upsert(captor.capture());
        return captor.getValue();
    }

    private static TaskAttempt attempt(String tool) {
        TaskAttempt attempt = new TaskAttempt();
        attempt.setToolName(tool);
        attempt.setChannelId(4);
        attempt.setAccountId(5);
        attempt.setId(6L);
        attempt.setNodeId(7);
        attempt.setTaskId("queued-task");
        attempt.setStatus(TaskAttemptStatus.SUCCEEDED);
        return attempt;
    }
}
