-- my-xterm-server 数据库表结构 (MySQL 5.7)
-- 重要：不要在此写 CREATE DATABASE / USE <库名>！
-- spring.sql.init 与业务共用同一连接池，USE 会把连接切到固定库，导致多环境(dev/prd)串库。
-- 目标库由各环境 spring.datasource.url 决定（dev=my_xterm / yyprd=my_xterm_prov），库需预先建好。

-- 用户表
CREATE TABLE IF NOT EXISTS t_user (
    id            VARCHAR(32)  NOT NULL COMMENT '主键',
    username      VARCHAR(64)  NOT NULL COMMENT '登录账号',
    password      VARCHAR(100) NOT NULL COMMENT 'BCrypt密码',
    nickname      VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
    avatar        VARCHAR(255) DEFAULT NULL COMMENT '头像',
    status        TINYINT      DEFAULT 1 COMMENT '1启用 0禁用',
    role          VARCHAR(20)  DEFAULT 'user' COMMENT 'admin/user',
    last_login_time DATETIME   DEFAULT NULL,
    create_time   DATETIME     DEFAULT NULL,
    update_time   DATETIME     DEFAULT NULL,
    deleted       TINYINT      DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_username (username, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- 会话分组表
CREATE TABLE IF NOT EXISTS t_host_group (
    id          VARCHAR(32)  NOT NULL,
    user_id     VARCHAR(32)  NOT NULL COMMENT '所属用户',
    name        VARCHAR(100) NOT NULL COMMENT '分组名',
    parent_id   VARCHAR(32)  DEFAULT NULL COMMENT '父分组id，为空表示根文件夹',
    sort_order  INT          DEFAULT 0,
    create_time DATETIME     DEFAULT NULL,
    update_time DATETIME     DEFAULT NULL,
    deleted     TINYINT      DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_group_user (user_id),
    KEY idx_group_parent (parent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会话分组表';

-- 兼容旧库：t_host_group 已存在但没有 parent_id 时补列（MySQL 5.7 不支持 ADD COLUMN IF NOT EXISTS）
SET @sql = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE t_host_group ADD COLUMN parent_id VARCHAR(32) DEFAULT NULL COMMENT ''父分组id，为空表示根文件夹'' AFTER name',
    'SELECT 1')
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_host_group' AND COLUMN_NAME = 'parent_id');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- UI 工作状态表（按用户保存 tab/左侧视图/SFTP 路径，支持换浏览器同步）
CREATE TABLE IF NOT EXISTS t_ui_state (
    user_id      VARCHAR(32)  NOT NULL COMMENT '所属用户',
    state_json   MEDIUMTEXT   NOT NULL COMMENT '序列化的 UI 状态 JSON',
    saved_at     BIGINT       DEFAULT 0 COMMENT '前端保存时间戳(ms)，用于多端冲突比较',
    update_time  DATETIME     DEFAULT NULL,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='UI工作状态表';

-- 主机会话表
CREATE TABLE IF NOT EXISTS t_host (
    id              VARCHAR(32)  NOT NULL,
    user_id         VARCHAR(32)  NOT NULL COMMENT '所属用户',
    group_id        VARCHAR(32)  DEFAULT NULL COMMENT '分组',
    name            VARCHAR(100) NOT NULL COMMENT '会话名',
    host            VARCHAR(255) NOT NULL COMMENT '主机地址',
    port            INT          DEFAULT 22,
    username        VARCHAR(100) NOT NULL COMMENT 'SSH用户名',
    auth_type       VARCHAR(20)  DEFAULT 'password' COMMENT 'password/key',
    password_enc    VARCHAR(512) DEFAULT NULL COMMENT 'AES加密密码',
    private_key_enc TEXT         DEFAULT NULL COMMENT 'AES加密私钥',
    passphrase_enc  VARCHAR(512) DEFAULT NULL COMMENT 'AES加密口令',
    encoding        VARCHAR(20)  DEFAULT 'UTF-8',
    color           VARCHAR(20)  DEFAULT NULL,
    remark          VARCHAR(255) DEFAULT NULL,
    sort_order      INT          DEFAULT 0,
    create_time     DATETIME     DEFAULT NULL,
    update_time     DATETIME     DEFAULT NULL,
    deleted         TINYINT      DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_host_user (user_id),
    KEY idx_host_group (group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SSH主机会话表';
