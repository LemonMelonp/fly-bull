-- 第一阶段增量结构：仅 LEGACY 提交计划，不提供 Worker 领取或自动恢复能力。
-- 发布前由 DBA 确认 MySQL 版本、InnoDB、utf8mb4、备份与现有计费升级已完成。
-- 不自动执行本脚本；不修改历史余额或历史生图记录。禁止在生产盲目重复执行。
SELECT VERSION();
SHOW TABLE STATUS WHERE Name IN ('ai_image', 'ai_billing_order', 'ai_billing_item', 'ai_billing_account');
SHOW COLUMNS FROM ai_image LIKE 'billing_order_id';

CREATE TABLE ai_image_generation_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    image_id BIGINT NOT NULL,
    billing_order_id BIGINT DEFAULT NULL,
    -- 二进制排序保证标识区分大小写。VARBINARY 避免尾空格比较被忽略；128 字符最多 512 字节。
    request_key VARBINARY(512) DEFAULT NULL,
    request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    executor_type VARCHAR(16) NOT NULL COMMENT '本批次只写 LEGACY，不可配置为 Worker',
    model_id BIGINT NOT NULL,
    request_snapshot LONGTEXT NOT NULL COMMENT '归一化业务参数，无供应商密钥',
    status VARCHAR(32) NOT NULL COMMENT 'LEGACY_SUBMITTED 仅提交标记，不代表实际执行进度',
    planned_count INT NOT NULL,
    version INT NOT NULL DEFAULT 0,
    finish_time DATETIME DEFAULT NULL,
    creator VARCHAR(64) DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updater VARCHAR(64) DEFAULT '',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (id),
    -- NULL 允许多次无键提交；逻辑删除不释放提交身份。总长度低于旧版 InnoDB 767 字节限制。
    UNIQUE KEY uk_identity (tenant_id, user_id, request_key),
    UNIQUE KEY uk_image (image_id),
    KEY idx_tenant_status (tenant_id, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='生图持久化提交身份';

CREATE TABLE ai_image_generation_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    group_no INT NOT NULL,
    generation_no INT NOT NULL,
    item_no INT NOT NULL COMMENT '从零开始，与计费订单子项一一对应',
    input_images LONGTEXT NOT NULL,
    execution_status VARCHAR(32) NOT NULL COMMENT 'LEGACY_PLANNED 不是可安全重试的 WAITING',
    billing_status VARCHAR(32) NOT NULL COMMENT '创建时预占快照，实时账务以原计费表为准',
    attempt_no INT NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 0,
    creator VARCHAR(64) DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updater VARCHAR(64) DEFAULT '',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_item (task_id, item_no),
    KEY idx_tenant_task (tenant_id, task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='旧通道执行计划，非自动恢复队列';

CREATE TABLE ai_image_generation_asset (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    image_no INT NOT NULL,
    file_id BIGINT DEFAULT NULL,
    url TEXT NOT NULL,
    mime_type VARCHAR(128) DEFAULT NULL,
    size_bytes BIGINT DEFAULT NULL,
    content_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
    creator VARCHAR(64) DEFAULT '',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updater VARCHAR(64) DEFAULT '',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted BIT(1) NOT NULL DEFAULT b'0',
    PRIMARY KEY (id),
    UNIQUE KEY uk_item_image (item_id, image_no),
    KEY idx_tenant_task (tenant_id, task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='生图多结果资产结构，旧执行器尚不写入';

-- 执行后人工核对列、索引和引擎。应用部署必须晚于建表完成。
SHOW CREATE TABLE ai_image_generation_task;
SHOW CREATE TABLE ai_image_generation_item;
SHOW CREATE TABLE ai_image_generation_asset;