package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.config.AjaxAuthenticationEntryPoint;
import com.rfkj.huntingserver.config.SecurityConfig;
import com.rfkj.huntingserver.controller.AuthController;
import com.rfkj.huntingserver.entity.RefreshToken;
import com.rfkj.huntingserver.entity.User;
import com.rfkj.huntingserver.repo.RefreshTokenRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import com.rfkj.huntingserver.security.JwtTokenService;
import com.rfkj.huntingserver.security.RefreshTokenCookie;
import com.rfkj.huntingserver.security.RefreshTokenService;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(classes = RefreshTokenIntegrationTest.Application.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:refresh;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "spring.quartz.job-store-type=memory", "spring.ai.mcp.client.enabled=false",
        "app.security.jwt.secret=refresh-integration-test-secret-at-least-32-bytes",
        "app.security.jwt.expiration-seconds=3600",
        "app.security.refresh-token.expiration-seconds=2592000",
        "app.security.refresh-token.secure=true"
})
class RefreshTokenIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
    @EntityScan(basePackageClasses = {RefreshToken.class, User.class})
    @EnableJpaRepositories(basePackageClasses = {RefreshTokenRepo.class, UserRepo.class})
    @Import({SecurityConfig.class, AjaxAuthenticationEntryPoint.class, JwtTokenService.class,
            RefreshTokenService.class, RefreshTokenCookie.class, AuthController.class})
    static class Application {
    }

    @Autowired WebApplicationContext context;
    @Autowired FilterChainProxy security;
    @Autowired RefreshTokenRepo tokens;
    @Autowired UserRepo users;
    @Autowired RefreshTokenService service;
    @Autowired JwtTokenService jwt;
    @Autowired JsonMapper json;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        tokens.deleteAll();
        users.deleteAll();
        User user = new User();
        user.setUsername("alice");
        user.setPassword("password");
        user.setEnabled(true);
        users.saveAndFlush(user);
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
    }

    @Test
    void loginAndRotationKeepJwtContractAndAbsoluteExpiry() throws Exception {
        Instant before = Instant.now();
        MvcResult login = mvc.perform(post("/api/login").servletPath("/api/login")
                .contentType("application/json").content("{\"username\":\"alice\",\"password\":\"password\"}"))
                .andReturn();
        assertEquals(200, login.getResponse().getStatus());
        assertEquals("no-store", login.getResponse().getHeader("Cache-Control"));
        var body = json.readTree(login.getResponse().getContentAsString());
        assertEquals("alice", jwt.extractUsername(body.get("accessToken").asText()).orElseThrow());
        assertEquals("Bearer", body.get("tokenType").asText());
        assertEquals(3600, body.get("expiresIn").asLong());
        String raw = cookieValue(login);
        assertEquals(43, raw.length());
        String header = login.getResponse().getHeader("Set-Cookie");
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(header.contains("Path=/api/auth"));
        RefreshToken stored = tokens.findAll().getFirst();
        assertNotEquals(raw, stored.getTokenHash());
        assertEquals(64, stored.getTokenHash().length());
        assertTrue(stored.getExpiresAt().isAfter(before.plusSeconds(2591999)));
        Instant expiry = stored.getExpiresAt();

        MvcResult refreshed = refresh(raw);
        assertEquals(200, refreshed.getResponse().getStatus());
        assertEquals("no-store", refreshed.getResponse().getHeader("Cache-Control"));
        var result = json.readTree(refreshed.getResponse().getContentAsString());
        assertEquals("alice", result.get("username").asText());
        assertEquals("alice", jwt.extractUsername(result.get("accessToken").asText()).orElseThrow());
        assertEquals("Bearer", result.get("tokenType").asText());
        assertEquals(3600, result.get("expiresIn").asLong());
        String next = cookieValue(refreshed);
        assertNotEquals(raw, next);
        assertEquals(expiry, tokens.findAll().getFirst().getExpiresAt());
        assertEquals(1, tokens.count());
        assertInvalidAndCleared(refresh(raw));
        assertEquals(200, refresh(next).getResponse().getStatus());
    }

    @Test
    void expiredUnknownMissingAndMalformedTokensAreRejected() throws Exception {
        var issued = service.issue("alice");
        var stored = tokens.findAll().getFirst();
        stored.setExpiresAt(Instant.now().minusSeconds(1));
        tokens.saveAndFlush(stored);
        assertInvalidAndCleared(refresh(issued.value()));
        assertEquals(0, tokens.count());
        assertInvalidAndCleared(refresh("x".repeat(43)));
        assertInvalidAndCleared(refresh("malformed"));
        assertInvalidAndCleared(refresh(null));
    }

    @Test
    void disabledAndDeletedUsersCannotRefreshAndOldSessionDoesNotRevive() throws Exception {
        var issued = service.issue("alice");
        User user = users.findByUsername("alice");
        user.setEnabled(false);
        users.saveAndFlush(user);
        assertInvalidAndCleared(refresh(issued.value()));
        assertEquals(0, tokens.count());
        user.setEnabled(true);
        users.saveAndFlush(user);
        assertInvalidAndCleared(refresh(issued.value()));
        var another = service.issue("alice");
        users.deleteAll();
        assertInvalidAndCleared(refresh(another.value()));
        assertEquals(0, tokens.count());
    }

    @Test
    void logoutRevokesOnlyTheCorrespondingSessionAndIsIdempotent() throws Exception {
        var first = service.issue("alice");
        var second = service.issue("alice");
        for (int i = 0; i < 2; i++) {
            var result = mvc.perform(post("/api/auth/logout").servletPath("/api/auth/logout")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .cookie(new Cookie(RefreshTokenCookie.NAME, first.value()))).andReturn();
            assertEquals(204, result.getResponse().getStatus());
            assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
            assertTrue(result.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"));
        }
        assertInvalidAndCleared(refresh(first.value()));
        assertEquals(1, tokens.count());
        assertEquals(200, refresh(second.value()).getResponse().getStatus());
    }

    @Test
    void csrfGuardRejectsMissingAjaxAndCrossSiteWithoutConsumingToken() throws Exception {
        var issued = service.issue("alice");
        for (String path : new String[]{"/api/auth/refresh", "/api/auth/logout"}) {
            var missing = mvc.perform(post(path).servletPath(path)
                    .cookie(new Cookie(RefreshTokenCookie.NAME, issued.value()))).andReturn();
            assertEquals(403, missing.getResponse().getStatus());
            assertEquals("no-store", missing.getResponse().getHeader("Cache-Control"));
            var crossSite = mvc.perform(post(path).servletPath(path)
                    .header("X-Requested-With", "XMLHttpRequest").header("Sec-Fetch-Site", "cross-site")
                    .header("Origin", "https://evil.example")
                    .cookie(new Cookie(RefreshTokenCookie.NAME, issued.value()))).andReturn();
            assertEquals(403, crossSite.getResponse().getStatus());
            assertNull(crossSite.getResponse().getHeader("Access-Control-Allow-Credentials"));
        }
        assertEquals(1, tokens.count());
        assertEquals(200, refresh(issued.value()).getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/auth/me").servletPath("/api/auth/me")).andReturn()
                .getResponse().getStatus());
    }

    @Test
    void concurrentRotationHasExactlyOneWinner() throws Exception {
        var issued = service.issue("alice");
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> { barrier.await(); return service.rotate(issued.value()); });
            var second = executor.submit(() -> { barrier.await(); return service.rotate(issued.value()); });
            assertEquals(1, (first.get().isPresent() ? 1 : 0) + (second.get().isPresent() ? 1 : 0));
        }
        assertEquals(1, tokens.count());
        assertTrue(service.rotate(issued.value()).isEmpty());
    }

    @Test
    void databaseFailuresPropagateInsteadOfBecomingInvalidCredentials() {
        var repository = org.mockito.Mockito.mock(RefreshTokenRepo.class);
        var failure = new org.springframework.dao.DataAccessResourceFailureException("database unavailable");
        org.mockito.Mockito.when(repository.findById(org.mockito.ArgumentMatchers.anyString())).thenThrow(failure);
        org.mockito.Mockito.when(repository.consume(org.mockito.ArgumentMatchers.anyString())).thenThrow(failure);
        var subject = new RefreshTokenService(repository, users,
                new com.rfkj.huntingserver.security.RefreshTokenProperties(2592000, false));
        assertSame(failure, assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,
                () -> subject.rotate("a".repeat(43))));
        assertSame(failure, assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,
                () -> subject.revoke("a".repeat(43))));
    }

    @Test
    void localHttpCookieCanDisableSecureWithoutLosingOtherProtections() {
        var cookies = new RefreshTokenCookie(
                new com.rfkj.huntingserver.security.RefreshTokenProperties(2592000, false));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        cookies.write(response, service.issue("alice"));
        String header = response.getHeader("Set-Cookie");
        assertFalse(header.contains("Secure"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(header.contains("Path=/api/auth"));
    }

    private MvcResult refresh(String raw) throws Exception {
        var request = post("/api/auth/refresh").servletPath("/api/auth/refresh")
                .header("X-Requested-With", "XMLHttpRequest");
        if (raw != null) {
            request.cookie(new Cookie(RefreshTokenCookie.NAME, raw));
        }
        return mvc.perform(request).andReturn();
    }

    private static String cookieValue(MvcResult result) {
        String header = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(header);
        return header.substring(header.indexOf('=') + 1, header.indexOf(';'));
    }

    private static void assertInvalidAndCleared(MvcResult result) {
        assertEquals(401, result.getResponse().getStatus());
        assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
        assertTrue(result.getResponse().getHeader("Set-Cookie").contains("Max-Age=0"));
    }
}
