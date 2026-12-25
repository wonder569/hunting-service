package com.rfkj.huntingserver.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "app.security.refresh-token")
public record RefreshTokenProperties(@DefaultValue("2592000") long expirationSeconds,
                                     @DefaultValue("false") boolean secure) {
    public RefreshTokenProperties {
        if (expirationSeconds <= 0) {
            throw new IllegalArgumentException("Refresh token expirationSeconds must be positive");
        }
    }
}
