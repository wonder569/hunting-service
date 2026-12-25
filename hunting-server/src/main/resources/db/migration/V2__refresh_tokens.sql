-- Refresh 凭据只保存 SHA-256 摘要；expires_at 是会话不可延长的绝对截止时间。
CREATE TABLE t_refresh_token (
    token_hash VARCHAR(64)  NOT NULL,
    username   VARCHAR(255) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (token_hash),
    INDEX idx_refresh_token_expiry (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'Refresh 令牌会话';
