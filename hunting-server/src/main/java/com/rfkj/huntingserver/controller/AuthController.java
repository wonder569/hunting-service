package com.rfkj.huntingserver.controller;

import com.rfkj.huntingserver.security.JwtTokenService;
import com.rfkj.huntingserver.security.RefreshTokenCookie;
import com.rfkj.huntingserver.security.RefreshTokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final RefreshTokenService refreshTokens;
    private final RefreshTokenCookie cookie;
    private final JwtTokenService accessTokens;

    public AuthController(RefreshTokenService refreshTokens, RefreshTokenCookie cookie,
                          JwtTokenService accessTokens) {
        this.refreshTokens = refreshTokens;
        this.cookie = cookie;
        this.accessTokens = accessTokens;
    }

    @GetMapping("/me")
    public CurrentUserResponse me(Authentication authentication) {
        return new CurrentUserResponse(authentication.getName());
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest request, HttpServletResponse response) {
        var token = refreshTokens.rotate(cookie.read(request));
        if (token.isEmpty()) {
            cookie.clear(response);
            return ResponseEntity.status(401).body(Map.of("code", 401, "message", "Refresh token is invalid"));
        }
        var issued = token.get();
        String accessToken = accessTokens.issue(issued.username());
        cookie.write(response, issued);
        return ResponseEntity.ok(new TokenResponse(issued.username(), accessToken, "Bearer",
                accessTokens.expirationSeconds()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        refreshTokens.revoke(cookie.read(request));
        cookie.clear(response);
        return ResponseEntity.noContent().build();
    }

    public record TokenResponse(String username, String accessToken, String tokenType, long expiresIn) {
    }

    public record CurrentUserResponse(String username) {
    }
}
