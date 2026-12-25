package com.rfkj.huntingserver.security;

import com.rfkj.huntingserver.entity.RefreshToken;
import com.rfkj.huntingserver.repo.RefreshTokenRepo;
import com.rfkj.huntingserver.repo.UserRepo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

@Service
public class RefreshTokenService {
    private final RefreshTokenRepo tokens;
    private final UserRepo users;
    private final RefreshTokenProperties properties;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepo tokens, UserRepo users, RefreshTokenProperties properties) {
        this.tokens = tokens;
        this.users = users;
        this.properties = properties;
    }

    @Transactional
    public IssuedToken issue(String username) {
        return persist(username, Instant.now().plusSeconds(properties.expirationSeconds()));
    }

    @Transactional
    public Optional<IssuedToken> rotate(String rawToken) {
        if (!validFormat(rawToken)) {
            return Optional.empty();
        }
        String hash = digest(rawToken);
        RefreshToken current = tokens.findById(hash).orElse(null);
        if (current == null || tokens.consume(hash) != 1) {
            return Optional.empty();
        }
        // 即使过期或用户被禁用，也提交删除，避免重新启用后旧凭据恢复有效。
        if (!current.getExpiresAt().isAfter(Instant.now())) {
            return Optional.empty();
        }
        var user = users.findByUsername(current.getUsername());
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            return Optional.empty();
        }
        // 不滑动延期；后继令牌继承登录时确定的绝对截止时间。
        return Optional.of(persist(user.getUsername(), current.getExpiresAt()));
    }

    @Transactional
    public void revoke(String rawToken) {
        if (validFormat(rawToken)) {
            tokens.consume(digest(rawToken));
        }
    }

    private IssuedToken persist(String username, Instant expiresAt) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshToken token = new RefreshToken();
        token.setTokenHash(digest(rawToken));
        token.setUsername(username);
        token.setExpiresAt(expiresAt);
        tokens.saveAndFlush(token);
        return new IssuedToken(rawToken, username, expiresAt);
    }

    private static boolean validFormat(String rawToken) {
        return rawToken != null && rawToken.matches("[A-Za-z0-9_-]{43}");
    }

    private static String digest(String rawToken) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record IssuedToken(String value, String username, Instant expiresAt) {
    }
}
