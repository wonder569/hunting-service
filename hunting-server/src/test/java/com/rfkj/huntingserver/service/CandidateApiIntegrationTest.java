package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.AjaxAuthenticationEntryPoint;
import com.rfkj.huntingserver.config.HuntingProperties;
import com.rfkj.huntingserver.config.SecurityConfig;
import com.rfkj.huntingserver.controller.CandidateController;
import com.rfkj.huntingserver.dto.CandidateUpsert;
import com.rfkj.huntingserver.entity.Candidate;
import com.rfkj.huntingserver.entity.Channel;
import com.rfkj.huntingserver.entity.HuntingUpload;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.CandidateRepo;
import com.rfkj.huntingserver.repo.ChannelRepo;
import com.rfkj.huntingserver.repo.HuntingUploadRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.scheduling.CandidateExpireJob;
import com.rfkj.huntingserver.security.JwtTokenService;
import com.rfkj.huntingserver.security.RefreshTokenCookie;
import com.rfkj.huntingserver.security.RefreshTokenService;
import com.rfkj.huntingserver.web.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = CandidateApiIntegrationTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:candidates;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.ai.mcp.client.enabled=false", "spring.ai.mcp.server.enabled=false",
        "app.security.jwt.secret=candidate-integration-test-secret-at-least-32-bytes"
})
class CandidateApiIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = Candidate.class)
    @EnableJpaRepositories(basePackageClasses = CandidateRepo.class)
    @Import({SecurityConfig.class, AjaxAuthenticationEntryPoint.class, JwtTokenService.class,
            RefreshTokenService.class, RefreshTokenCookie.class, HuntingProperties.class,
            CandidateController.class, CandidateService.class, ApiExceptionHandler.class})
    static class Application {
    }

    @Autowired WebApplicationContext context;
    @Autowired FilterChainProxy security;
    @Autowired UserRepo users;
    @Autowired CandidateRepo rows;
    @Autowired ChannelRepo channels;
    @Autowired HuntingUploadRepo uploads;
    @Autowired CandidateService candidates;
    @Autowired JwtTokenService jwt;
    MockMvc mvc;
    String auth;

    @BeforeEach
    void setUp() {
        uploads.deleteAll();
        rows.deleteAll();
        channels.deleteAll();
        if (users.count() == 0) {
            User user = new User();
            user.setUsername("operator");
            user.setPassword("unused");
            user.setEnabled(true);
            users.save(user);
        }
        auth = "Bearer " + jwt.issue("operator");
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
    }

    @Test
    void authenticatedListFiltersAndDetailDoesNotExposeLegacyResumeOrToken() throws Exception {
        var channel = channels.save(new Channel(null, "51job", "https://ehire.51job.com", null, 5, null));
        var input = input("42", "Alice");
        input.setRelateChannel(channel.getId());
        input.setCandidateDescription("channel description");
        input.setResumeFileUri("https://files.example/a.pdf");
        var candidate = candidates.upsert(input);
        candidate.setCandidateResume("legacy text");
        candidate.setClaimToken("secret-token");
        rows.saveAndFlush(candidate);
        candidates.upsert(input("43", "Other"));

        mvc.perform(get("/api/candidates")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/candidates/{id}", candidate.getId())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/candidates/{id}/release", candidate.getId())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/candidates").header("Authorization", auth)
                        .param("candidateName", "Ali").param("channelCode", channel.getChannelUrl())
                        .param("hasResumeFile", "true").param("pageSize", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].candidateName").value("Alice"))
                .andExpect(jsonPath("$.items[0].candidateDescription").doesNotExist());
        mvc.perform(get("/api/candidates/{id}", candidate.getId()).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.candidateDescription").value("channel description"))
                .andExpect(jsonPath("$.resumeFileUri").value(input.getResumeFileUri()))
                .andExpect(jsonPath("$.candidateResume").doesNotExist()).andExpect(jsonPath("$.claimToken").doesNotExist());
        mvc.perform(get("/api/candidates/{id}", Integer.MAX_VALUE).header("Authorization", auth))
                .andExpect(status().isNotFound());
    }

    @Test
    void releaseOnlyAllowsUnsentClaims() throws Exception {
        var releasable = claimed("safe");
        upload(releasable, "FAILED");
        mvc.perform(post("/api/candidates/{id}/release", releasable.getId()).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.claimStatus").value("AVAILABLE"));
        assertNull(candidates.findById(releasable.getId()).getClaimToken());
        for (String state : List.of("PENDING", "SENDING", "UNKNOWN", "SENT", "legacy-flag", "asset-id", "replied")) {
            var candidate = claimed(state);
            switch (state) {
                case "legacy-flag" -> { candidate.setCandidateIsUploaded(true); rows.saveAndFlush(candidate); }
                case "asset-id" -> { candidate.setPlatformAssetId("platform-id"); rows.saveAndFlush(candidate); }
                case "replied" -> assertTrue(candidates.markReplied(candidate.getId(), state, "asset-id"));
                default -> upload(candidate, state);
            }
            mvc.perform(post("/api/candidates/{id}/release", candidate.getId()).header("Authorization", auth))
                    .andExpect(status().isConflict());
        }
    }

    @Test
    void onlyChatInspectionChangesChatAndCleanupExpiresOnlyAvailableCandidates() {
        var old = input("old", "Name");
        old.setCollectedAt(Instant.now().minusSeconds(120L * 86400).toString());
        old.setCandidateChatStatus("ignored");
        var row = candidates.upsert(old);
        assertNull(row.getCandidateChatStatus());
        old.setCandidateChatStatus("inspected");
        old.setCandidateLastChatTime("2026-01-01T10:00:00Z");
        candidates.upsertFromChatInspection(old);
        old.setCandidateChatStatus("ignored again");
        old.setCandidateLastChatTime("2026-02-01T10:00:00Z");
        assertEquals("inspected", candidates.upsert(old).getCandidateChatStatus());
        assertEquals(Instant.parse("2026-01-01T10:00:00Z"), candidates.findById(row.getId()).getCandidateLastChatTime());
        assertEquals(0, candidates.claim(List.of(row.getId()), "token", "task"));

        var active = claimed("active");
        active.setCollectedAt(Instant.parse(old.getCollectedAt()));
        rows.saveAndFlush(active);
        new CandidateExpireJob(candidates).expire();
        assertEquals("EXPIRED", candidates.findById(row.getId()).getClaimStatus());
        assertEquals("CLAIMED", candidates.findById(active.getId()).getClaimStatus());
        assertEquals("EXPIRED", candidates.release(active.getId()).getClaimStatus());
    }

    private Candidate claimed(String key) {
        var candidate = candidates.upsert(input(key, key));
        assertEquals(1, candidates.claim(List.of(candidate.getId()), key, "task"));
        return candidates.findById(candidate.getId());
    }

    private void upload(Candidate candidate, String status) {
        var record = new HuntingUpload();
        record.setCandidateId(candidate.getId());
        record.setTaskId("task");
        record.setUploadKey(candidate.getClaimToken());
        record.setStatus(status);
        uploads.saveAndFlush(record);
    }

    private static CandidateUpsert input(String externalId, String name) {
        var input = new CandidateUpsert();
        input.setExternalId(externalId);
        input.setCandidateName(name);
        input.setCandidateSource("https://ehire.51job.com");
        return input;
    }
}
