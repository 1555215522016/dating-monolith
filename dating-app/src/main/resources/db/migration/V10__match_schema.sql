-- match-service 全量 schema(MySQL 8.0)
-- 由原 PG 迁移 V1~V4 合并而来。表名 `match` 是 MySQL 保留字,所有引用都需加反引号。

CREATE TABLE IF NOT EXISTS user_swipe_history (
    id                BIGINT       AUTO_INCREMENT PRIMARY KEY,
    user_id           BIGINT       NOT NULL,
    target_user_id    BIGINT       NOT NULL,
    target_user_type  SMALLINT     NOT NULL COMMENT '1=BH 2=DH',
    direction         SMALLINT     NOT NULL COMMENT '1=LEFT 2=RIGHT 3=SUPER_HI',
    swiped_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted           BOOLEAN      NOT NULL DEFAULT FALSE,
    UNIQUE KEY uk_swipe_user_target (user_id, target_user_id),
    KEY idx_swipe_user_time (user_id, swiped_at),
    KEY idx_swipe_target_dir (target_user_id, direction)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '划卡历史';

CREATE TABLE IF NOT EXISTS `match` (
    id             BIGINT       AUTO_INCREMENT PRIMARY KEY,
    user_id_low    BIGINT       NOT NULL,
    user_id_high   BIGINT       NOT NULL,
    matched_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    source         VARCHAR(30)  NOT NULL,
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted        BOOLEAN      NOT NULL DEFAULT FALSE,
    UNIQUE KEY uk_match_pair (user_id_low, user_id_high),
    CONSTRAINT ck_match_order CHECK (user_id_low < user_id_high),
    KEY idx_match_low_time (user_id_low, matched_at),
    KEY idx_match_high_time (user_id_high, matched_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '匹配关系';

CREATE TABLE IF NOT EXISTS match_outbox (
    id             BIGINT       AUTO_INCREMENT PRIMARY KEY,
    match_id       BIGINT       NOT NULL,
    action         VARCHAR(40)  NOT NULL,
    payload_json   JSON         NOT NULL,
    attempts       INT          NOT NULL DEFAULT 0,
    next_retry_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted        BOOLEAN      NOT NULL DEFAULT FALSE,
    KEY idx_outbox_pending (status, next_retry_at),
    KEY idx_outbox_match (match_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'match 副作用 outbox';

CREATE TABLE IF NOT EXISTS like_record (
    id            BIGINT       AUTO_INCREMENT PRIMARY KEY,
    from_user_id  BIGINT       NOT NULL,
    to_user_id    BIGINT       NOT NULL,
    source        VARCHAR(20)  NOT NULL,
    liked_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted       BOOLEAN      NOT NULL DEFAULT FALSE,
    like_content  VARCHAR(200) NULL,
    UNIQUE KEY uk_like_from_to (from_user_id, to_user_id),
    KEY idx_like_to_time (to_user_id, liked_at),
    KEY idx_like_to_source_time (to_user_id, source, liked_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '真人 like 归档';

CREATE TABLE IF NOT EXISTS visit_record (
    id                BIGINT       AUTO_INCREMENT PRIMARY KEY,
    from_user_id      BIGINT       NOT NULL,
    to_user_id        BIGINT       NOT NULL,
    visit_count       INT          NOT NULL DEFAULT 1,
    first_visited_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_visited_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted           BOOLEAN      NOT NULL DEFAULT FALSE,
    source            VARCHAR(20)  NOT NULL DEFAULT 'PROFILE_VIEW',
    UNIQUE KEY uk_visit_from_to (from_user_id, to_user_id),
    KEY idx_visit_to_time (to_user_id, last_visited_at),
    KEY idx_visit_to_source_time (to_user_id, source, last_visited_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '真人访问归档';

CREATE TABLE IF NOT EXISTS dh_interaction_task (
    id            BIGINT       AUTO_INCREMENT PRIMARY KEY,
    from_user_id  BIGINT       NOT NULL,
    to_user_id    BIGINT       NOT NULL,
    action        SMALLINT     NOT NULL COMMENT '1=LIKE 2=VISIT',
    scene         SMALLINT     NOT NULL COMMENT '1=ONLINE 2=OFFLINE',
    execute_time  DATETIME(6)  NOT NULL,
    like_content  VARCHAR(200) NULL,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_dh_task_execute_time (execute_time),
    KEY idx_dh_task_to_user_scene (to_user_id, scene)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'DH 模拟互动计划任务';
