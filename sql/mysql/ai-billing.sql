-- ========================================================================
-- AI 生图首期点数计费表（官方 Gemini/香蕉 2.1）
--
-- 执行前请确认 fly-bull 使用的 MySQL 数据库中尚未存在同名表。
-- 点数账户按租户隔离；AI 点数不复用 pay_wallet 的人民币余额。
-- ========================================================================

CREATE TABLE `ai_billing_account` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '账户编号',
    `tenant_id` bigint NOT NULL COMMENT '租户编号',
    `available_points` int NOT NULL DEFAULT 0 COMMENT '可用点数',
    `frozen_points` int NOT NULL DEFAULT 0 COMMENT '预占点数',
    `creator` varchar(64) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater` varchar(64) DEFAULT NULL,
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted` bit NOT NULL DEFAULT b'0',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_id` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 点数账户';

ALTER TABLE `ai_image` ADD COLUMN `billing_order_id` bigint DEFAULT NULL COMMENT 'AI 点数计费订单编号' AFTER `model_id`;

CREATE TABLE `ai_billing_order` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '计费订单编号',
    `tenant_id` bigint NOT NULL,
    `user_id` bigint NOT NULL,
    `image_id` bigint NOT NULL,
    `model_id` bigint NOT NULL,
    `aspect_ratio` varchar(16) NOT NULL,
    `image_size` varchar(8) NOT NULL,
    `planned_count` int NOT NULL,
    `reserved_points` int NOT NULL,
    `settled_points` int NOT NULL DEFAULT 0,
    `status` tinyint NOT NULL COMMENT '10预占中 20部分成功 30已完成 40已释放',
    `creator` varchar(64) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater` varchar(64) DEFAULT NULL,
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted` bit NOT NULL DEFAULT b'0',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_image` (`tenant_id`, `image_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 点数计费订单';

CREATE TABLE `ai_billing_item` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `tenant_id` bigint NOT NULL,
    `order_id` bigint NOT NULL,
    `item_no` int NOT NULL,
    `points` int NOT NULL,
    `status` tinyint NOT NULL COMMENT '10已预占 20已结算 30已释放',
    `creator` varchar(64) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater` varchar(64) DEFAULT NULL,
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted` bit NOT NULL DEFAULT b'0',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_item` (`order_id`, `item_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 点数计费子项';

CREATE TABLE `ai_billing_ledger` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `tenant_id` bigint NOT NULL,
    `account_id` bigint NOT NULL,
    `order_id` bigint DEFAULT NULL,
    `item_id` bigint DEFAULT NULL,
    `type` tinyint NOT NULL COMMENT '10赠送 20预占 30结算 40释放',
    `points` int NOT NULL,
    `available_before` int NOT NULL,
    `available_after` int NOT NULL,
    `frozen_before` int NOT NULL,
    `frozen_after` int NOT NULL,
    `remark` varchar(255) DEFAULT NULL,
    `creator` varchar(64) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater` varchar(64) DEFAULT NULL,
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted` bit NOT NULL DEFAULT b'0',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 点数流水';

CREATE TABLE `ai_billing_price` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '价格编号',
    `image_size` varchar(8) NOT NULL COMMENT '图片尺寸：1K、2K、4K',
    `points` int NOT NULL COMMENT '每张图片消耗点数',
    `creator` varchar(64) DEFAULT NULL,
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater` varchar(64) DEFAULT NULL,
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted` bit NOT NULL DEFAULT b'0',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_image_size` (`image_size`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 生图价格配置';

-- 仅补充缺失价格，不覆盖管理员已经配置的单价。
INSERT INTO `ai_billing_price` (`image_size`, `points`)
SELECT defaults.image_size, defaults.points
FROM (
    SELECT '1K' AS image_size, 3 AS points
    UNION ALL SELECT '2K', 6
    UNION ALL SELECT '4K', 12
) defaults
WHERE NOT EXISTS (
    SELECT 1 FROM `ai_billing_price` existing
    WHERE existing.image_size = defaults.image_size
);

-- 创建独立管理入口；权限不自动授予普通角色。
INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
    `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT 'AI 点数管理', 'ai:billing:query', 2, 30, parent.id, 'billing', 'ep:coin', 'ai/billing/index', 'AiBilling', 0, b'1', b'1', b'1'
FROM (
    SELECT MIN(id) AS id
    FROM `system_menu`
    WHERE `path` = '/ai' AND `type` = 1 AND `deleted` = b'0'
) parent
WHERE parent.id IS NOT NULL
    AND NOT EXISTS (
        SELECT 1 FROM `system_menu`
        WHERE `component` = 'ai/billing/index' AND `deleted` = b'0'
    );

INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
    `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT perms.name, perms.permission, 3, perms.sort, parent.id, '', '#', '', NULL, 0, b'1', b'1', b'1'
FROM (
    SELECT MIN(id) AS id FROM `system_menu`
    WHERE `component` = 'ai/billing/index' AND `deleted` = b'0'
) parent
CROSS JOIN (
    SELECT '发放 AI 点数' AS name, 'ai:billing:grant' AS permission, 1 AS sort
    UNION ALL SELECT '生图价格查询', 'ai:billing:price-query', 2
    UNION ALL SELECT '生图价格修改', 'ai:billing:price-update', 3
    UNION ALL SELECT '消耗明细查询', 'ai:billing:order-query', 4
    UNION ALL SELECT '点数流水查询', 'ai:billing:ledger-query', 5
    UNION ALL SELECT '点数对账查询', 'ai:billing:reconcile', 6
) perms
WHERE parent.id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` existing
    WHERE existing.permission = perms.permission AND existing.deleted = b'0'
);