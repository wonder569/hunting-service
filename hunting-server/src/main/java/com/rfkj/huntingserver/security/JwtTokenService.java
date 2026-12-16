package com.rfkj.huntingserver.security;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 签发与校验 HS256 JWT。
 *
 * 令牌为标准 JWT（base64url(header).base64url(payload).base64url(signature)），
 * payload 中携带 sub（用户名）、iat（签发时间）、exp（过期时间），
 * 前端可以直接解析 payload 判断令牌是否过期。
 */
@Component
public class JwtTokenService {

    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final String JWT_HEADER = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final int MIN_SECRET_BYTES = 32;
    private static final long DEFAULT_EXPIRATION_SECONDS = 3600L;

    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();

    private final JsonMapper jsonMapper;
    private final SecretKeySpec secretKey;
    private final long expirationSeconds;

    public JwtTokenService(JwtProperties properties, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.expirationSeconds = properties.expirationSeconds() > 0
                ? properties.expirationSeconds()
                : DEFAULT_EXPIRATION_SECONDS;

        String secret = properties.secret();
        byte[] secretBytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("app.security.jwt.secret 至少需要 " + MIN_SECRET_BYTES
                    + " 字节，请通过 JWT_SECRET 配置");
        }
        this.secretKey = new SecretKeySpec(secretBytes, MAC_ALGORITHM);
    }

    /** 令牌有效期（秒），用于登录响应中的 expiresIn 字段。 */
    public long expirationSeconds() {
        return expirationSeconds;
    }

    /** 为用户签发访问令牌。 */
    public String issue(String username) {
        long issuedAt = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", username);
        claims.put("iat", issuedAt);
        claims.put("exp", issuedAt + expirationSeconds);

        String header = encode(JWT_HEADER.getBytes(StandardCharsets.UTF_8));
        String payload = encode(jsonMapper.writeValueAsBytes(claims));
        String signingInput = header + "." + payload;
        return signingInput + "." + encode(sign(signingInput));
    }

    /** 校验令牌签名与有效期，成功时返回其中的用户名。 */
    public Optional<String> extractUsername(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }

        byte[] expectedSignature = sign(parts[0] + "." + parts[1]);
        byte[] actualSignature;
        try {
            actualSignature = BASE64_URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(expectedSignature, actualSignature)) {
            return Optional.empty();
        }

        Map<?, ?> claims;
        try {
            claims = jsonMapper.readValue(BASE64_URL_DECODER.decode(parts[1]), Map.class);
        } catch (RuntimeException exception) {
            return Optional.empty();
        }
        if (claims == null
                || !(claims.get("sub") instanceof String username)
                || !(claims.get("exp") instanceof Number expiration)) {
            return Optional.empty();
        }
        if (Instant.now().getEpochSecond() >= expiration.longValue()) {
            return Optional.empty();
        }
        return Optional.of(username);
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(secretKey);
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("JWT 签名失败", exception);
        }
    }

    private static String encode(byte[] value) {
        return BASE64_URL_ENCODER.encodeToString(value);
    }
}
