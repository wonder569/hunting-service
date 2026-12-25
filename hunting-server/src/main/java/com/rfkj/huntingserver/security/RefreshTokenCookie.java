package com.rfkj.huntingserver.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class RefreshTokenCookie {
    public static final String NAME = "refresh_token";
    private final RefreshTokenProperties properties;

    public RefreshTokenCookie(RefreshTokenProperties properties) {
        this.properties = properties;
    }

    public String read(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (NAME.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    public void write(HttpServletResponse response, RefreshTokenService.IssuedToken token) {
        long remaining = Math.max(0, token.expiresAt().getEpochSecond() - Instant.now().getEpochSecond());
        response.addHeader(HttpHeaders.SET_COOKIE, builder(token.value()).maxAge(remaining).build().toString());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, builder("").maxAge(0).build().toString());
    }

    private ResponseCookie.ResponseCookieBuilder builder(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(properties.secure())
                .sameSite("Strict").path("/api/auth");
    }
}
