-- post-service 全量 schema(MySQL 8.0)
-- 由原 PG 迁移 V20260615_01 转换而来。

CREATE TABLE IF NOT EXISTS posts (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    post_id     BIGINT        NOT NULL,
    user_id     BIGINT        NOT NULL,
    content     VARCHAR(1024) NOT NULL,
    status      SMALLINT      NOT NULL DEFAULT 1 COMMENT '0=已删 1=正常 2=审核中',
    deleted     SMALLINT      NOT NULL DEFAULT 0,
    created_at  DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at  DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_posts_post_id (post_id),
    KEY idx_posts_user_created (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子主表';

CREATE TABLE IF NOT EXISTS post_images (
    post_id     BIGINT       NOT NULL,
    sort_order  SMALLINT     NOT NULL,
    image_key   VARCHAR(128) NOT NULL,
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (post_id, sort_order)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子图片';

CREATE TABLE IF NOT EXISTS post_stats (
    post_id        BIGINT      NOT NULL PRIMARY KEY,
    like_count     INT         NOT NULL DEFAULT 0,
    comment_count  INT         NOT NULL DEFAULT 0,
    updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_post_stats_like_desc (like_count),
    KEY idx_post_stats_comment_desc (comment_count)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子计数底座';

CREATE TABLE IF NOT EXISTS post_likes (
    user_id     BIGINT      NOT NULL,
    post_id     BIGINT      NOT NULL,
    status      SMALLINT    NOT NULL DEFAULT 1 COMMENT '1=已赞 0=已取消',
    created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id, post_id),
    KEY idx_post_likes_post_status (post_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '点赞幂等记录';

CREATE TABLE IF NOT EXISTS post_comments (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    comment_id        BIGINT       NOT NULL,
    post_id           BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,
    root_id           BIGINT       NOT NULL DEFAULT 0,
    parent_id         BIGINT       NOT NULL DEFAULT 0,
    reply_to_user_id  BIGINT       NOT NULL DEFAULT 0,
    content           VARCHAR(512) NOT NULL,
    status            SMALLINT     NOT NULL DEFAULT 1,
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_post_comments_comment_id (comment_id),
    KEY idx_post_comments_post_root_created (post_id, root_id, created_at),
    KEY idx_post_comments_root_created (root_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '评论';

CREATE TABLE IF NOT EXISTS shedlock (
    name        VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until  DATETIME(6)  NOT NULL,
    locked_at   DATETIME(6)  NOT NULL,
    locked_by   VARCHAR(255) NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'ShedLock 互斥表';
