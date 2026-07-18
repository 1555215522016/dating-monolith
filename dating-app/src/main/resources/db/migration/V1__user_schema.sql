-- user-service 全量 schema(MySQL 8.0)
-- 由原 PG 迁移 V1~V3、V5 合并而来;所有时间列 DATETIME(6) 按 UTC 存取(连接 session time_zone='+00:00')。
-- PG 的 partial unique index 用生成列 active_flag 表达:软删行 active_flag 为 NULL,不参与唯一约束。

CREATE TABLE IF NOT EXISTS user_info (
    id                       BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '物理主键',
    user_id                  BIGINT        NULL COMMENT '业务主键:env+YYMMDD(UTC)+序号',
    username                 VARCHAR(64)   NULL,
    nickname                 VARCHAR(64)   NULL,
    age                      SMALLINT      NULL,
    birthday                 VARCHAR(16)   NULL,
    gender                   SMALLINT      NOT NULL DEFAULT 0 COMMENT '0=unknown 1=male 2=female',
    height                   SMALLINT      NULL,
    bio                      TEXT          NULL,
    profession               VARCHAR(128)  NULL,
    education                VARCHAR(128)  NULL,
    app_name                 SMALLINT      NOT NULL DEFAULT 0,
    user_type                SMALLINT      NOT NULL DEFAULT 2 COMMENT '1=DH 2=BH',
    phone_number             VARCHAR(32)   NULL,
    email                    VARCHAR(255)  NULL,
    preferred_location       VARCHAR(128)  NULL,
    zip_code                 VARCHAR(16)   NULL,
    state_code               CHAR(2)       NULL,
    city                     VARCHAR(80)   NULL,
    city_id                  BIGINT        NULL,
    lat                      DECIMAL(9,6)  NULL,
    lng                      DECIMAL(9,6)  NULL,
    beauty_score             SMALLINT      NOT NULL DEFAULT 50,
    race                     VARCHAR(20)   NULL,
    locale                   BIGINT        NULL,
    platform                 SMALLINT      NULL,
    `condition`              SMALLINT      NULL,
    custom_avatar            JSON          NULL,
    ins_id                   VARCHAR(64)   NULL,
    ins_avatar_url           TEXT          NULL,
    regulation_status        SMALLINT      NOT NULL DEFAULT 0,
    pending                  BOOLEAN       NOT NULL DEFAULT TRUE,
    last_open_at             DATETIME(6)   NULL,
    created_at               DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at               DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted                  BOOLEAN       NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_user_info_user_type CHECK (user_type IN (1, 2)),
    CONSTRAINT chk_user_info_beauty CHECK (beauty_score BETWEEN 0 AND 100),
    UNIQUE KEY uk_user_info_user_id (user_id),
    KEY idx_user_info_app_name (app_name),
    KEY idx_user_info_phone_number (phone_number),
    KEY idx_user_info_email (email),
    KEY idx_user_info_last_open_at (last_open_at),
    KEY idx_user_info_regulation (regulation_status),
    KEY idx_user_info_city_id (city_id),
    KEY idx_user_info_recall (user_type, gender, city_id, age, beauty_score)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户主表';

CREATE TABLE IF NOT EXISTS user_login_phone (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id      BIGINT       NOT NULL,
    phone_e164   VARCHAR(32)  NOT NULL,
    app_name     SMALLINT     NOT NULL,
    verified_at  DATETIME(6)  NULL,
    created_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_user_login_phone (phone_e164, app_name),
    KEY idx_user_login_phone_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '手机号与用户绑定';

CREATE TABLE IF NOT EXISTS user_third_party_registration (
    id                        BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id                   BIGINT       NOT NULL,
    third_party_login_user_id VARCHAR(128) NOT NULL,
    platform                  SMALLINT     NOT NULL,
    google_email              VARCHAR(255) NULL,
    registered_at             DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at                DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted                   BOOLEAN      NOT NULL DEFAULT FALSE,
    active_flag               TINYINT      AS (IF(deleted = 0, 1, NULL)) STORED,
    UNIQUE KEY uq_third_party_active (third_party_login_user_id, platform, active_flag),
    KEY idx_third_party_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '第三方账号与用户绑定';

CREATE TABLE IF NOT EXISTS user_device_registration (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id       BIGINT       NOT NULL,
    device_id     VARCHAR(128) NOT NULL,
    platform      SMALLINT     NOT NULL,
    app_name      SMALLINT     NOT NULL DEFAULT 0,
    registered_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    deleted       BOOLEAN      NOT NULL DEFAULT FALSE,
    active_flag   TINYINT      AS (IF(deleted = 0, 1, NULL)) STORED,
    UNIQUE KEY uq_user_device_active (device_id, platform, app_name, active_flag),
    KEY idx_user_device_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备与用户绑定';

CREATE TABLE IF NOT EXISTS user_interest (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    tab_key     VARCHAR(64)  NOT NULL,
    tag_key     VARCHAR(128) NOT NULL,
    pic_key     VARCHAR(256) NULL,
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_user_interest_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户兴趣标签';

CREATE TABLE IF NOT EXISTS geo_city (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    city         VARCHAR(80)  NOT NULL,
    state_code   CHAR(2)      NOT NULL,
    state_name   VARCHAR(40)  NOT NULL,
    country_code CHAR(2)      NOT NULL DEFAULT 'US',
    lat          DECIMAL(9,6) NOT NULL,
    lng          DECIMAL(9,6) NOT NULL,
    population   BIGINT       NULL,
    source_id    VARCHAR(32)  NULL,
    created_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_geo_city_city_state_country (city, state_code, country_code),
    KEY idx_geo_city_state_code (state_code),
    KEY idx_geo_city_population (population)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '美国城市字典';

CREATE TABLE IF NOT EXISTS biz_id_seq (
    table_name VARCHAR(64) NOT NULL,
    date_part  INT         NOT NULL,
    seq        BIGINT      NOT NULL,
    PRIMARY KEY (table_name, date_part)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '业务主键序号表';
