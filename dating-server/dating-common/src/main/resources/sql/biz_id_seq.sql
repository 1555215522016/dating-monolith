-- biz_id_seq: 业务主键序号表(MySQL)
-- 每张业务表每天一行,seq 自增,配合应用层 BizIdGenerator 拼装最终业务 ID

CREATE TABLE IF NOT EXISTS biz_id_seq (
    table_name VARCHAR(64) NOT NULL COMMENT '业务表名,如 user_info',
    date_part  INT         NOT NULL COMMENT 'YYMMDD 整数,如 260527',
    seq        BIGINT      NOT NULL COMMENT '当天已分配序号(从 1 开始)',
    PRIMARY KEY (table_name, date_part)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '业务主键序号表';
