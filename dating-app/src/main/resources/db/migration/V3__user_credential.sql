CREATE TABLE IF NOT EXISTS user_credential (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id        BIGINT       NOT NULL,
    phone_e164     VARCHAR(32)  NOT NULL,
    password_hash  VARCHAR(100) NOT NULL,
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_user_credential_user (user_id),
    UNIQUE KEY uk_user_credential_phone (phone_e164)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '登录凭据(手机号 + 密码哈希)';
