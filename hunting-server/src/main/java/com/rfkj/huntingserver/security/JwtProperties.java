package com.rfkj.huntingserver.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT 配置，对应 application.yml 中的 app.security.jwt。
 *
 * @param secret            HS256 签名密钥，至少 32 字节
 * @param expirationSeconds 访问令牌有效期（秒），默认 3600
 */
@ConfigurationProperties(prefix = "app.security.jwt")
public record JwtProperties(String secret, long expirationSeconds) {
}
