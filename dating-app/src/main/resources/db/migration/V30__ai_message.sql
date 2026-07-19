CREATE TABLE IF NOT EXISTS ai_message (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id  VARCHAR(128) NOT NULL COMMENT '{userId}:{dhUserId}',
    from_user_id     BIGINT       NOT NULL COMMENT 'AI 发送方(DH)',
    to_user_id       BIGINT       NOT NULL COMMENT '真人接收方',
    content          TEXT         NOT NULL,
    created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_ai_message_conv (conversation_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'AI 回复落库,前端轮询';
