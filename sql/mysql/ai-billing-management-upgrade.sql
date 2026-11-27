-- 已安装 AI 点数计费的数据库使用本增量脚本，不要重跑 ai-billing.sql。
-- 可重复执行；不覆盖已配置的价格，不修改账户余额、订单和历史流水。
CREATE TABLE IF NOT EXISTS `ai_billing_price` (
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

INSERT INTO `ai_billing_price` (`image_size`, `points`)
SELECT defaults.image_size, defaults.points
FROM (
    SELECT '1K' AS image_size, 3 AS points
    UNION ALL SELECT '2K', 6
    UNION ALL SELECT '4K', 12
) defaults
WHERE NOT EXISTS (
    SELECT 1 FROM `ai_billing_price` existing WHERE existing.image_size = defaults.image_size
);

START TRANSACTION;

INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
    `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT 'AI 点数管理', 'ai:billing:query', 2, 30, parent.id, 'billing', 'ep:coin', 'ai/billing/index', 'AiBilling', 0, b'1', b'1', b'1'
FROM (
    SELECT MIN(id) AS id FROM `system_menu`
    WHERE `path` = '/ai' AND `type` = 1 AND `deleted` = b'0'
) parent
WHERE parent.id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` WHERE `component` = 'ai/billing/index' AND `deleted` = b'0'
);

SET @ai_billing_menu_id = (
    SELECT MIN(id) FROM `system_menu` WHERE `component` = 'ai/billing/index' AND `deleted` = b'0'
);

UPDATE `system_menu` SET `permission` = 'ai:billing:query', `component_name` = 'AiBilling'
WHERE `id` = @ai_billing_menu_id;

-- 移动已有按钮而非删除，保留原有角色关联；后续仍需为角色授权独立页面。
UPDATE `system_menu` SET `parent_id` = @ai_billing_menu_id
WHERE `permission` IN ('ai:billing:grant', 'ai:billing:price-query', 'ai:billing:price-update')
    AND `deleted` = b'0' AND @ai_billing_menu_id IS NOT NULL;

INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
    `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT perms.name, perms.permission, 3, perms.sort, @ai_billing_menu_id, '', '#', '', NULL, 0, b'1', b'1', b'1'
FROM (
    SELECT '发放 AI 点数' AS name, 'ai:billing:grant' AS permission, 1 AS sort
    UNION ALL SELECT '生图价格查询', 'ai:billing:price-query', 2
    UNION ALL SELECT '生图价格修改', 'ai:billing:price-update', 3
    UNION ALL SELECT '消耗明细查询', 'ai:billing:order-query', 4
    UNION ALL SELECT '点数流水查询', 'ai:billing:ledger-query', 5
    UNION ALL SELECT '点数对账查询', 'ai:billing:reconcile', 6
) perms
WHERE @ai_billing_menu_id IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` existing
    WHERE existing.permission = perms.permission AND existing.deleted = b'0'
);

COMMIT;

-- 执行后检查：应返回独立页面编号，以及六个归属于该页面的按钮。
SELECT `id`, `name`, `parent_id`, `permission`, `component`
FROM `system_menu`
WHERE `id` = @ai_billing_menu_id OR `parent_id` = @ai_billing_menu_id;