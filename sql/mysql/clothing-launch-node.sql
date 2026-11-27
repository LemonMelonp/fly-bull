CREATE TABLE IF NOT EXISTS `clothing_launch_node` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '上新节点编号',
  `batch_no` varchar(64) NOT NULL COMMENT '导入批次号',
  `style_no` varchar(64) NOT NULL COMMENT '款号',
  `development_season` varchar(64) DEFAULT NULL COMMENT '开发年份季节',
  `category_name` varchar(128) DEFAULT NULL COMMENT '品类',
  `visual_level` varchar(32) DEFAULT NULL COMMENT '视觉重要层级',
  `main_platform` varchar(64) DEFAULT NULL COMMENT '主推平台',
  `listing_time` datetime DEFAULT NULL COMMENT '上新时间',
  `product_deadline` datetime DEFAULT NULL COMMENT '商品要求货期',
  `source_row_no` int DEFAULT NULL COMMENT 'Excel 原始行号',
  `source_status` varchar(32) NOT NULL DEFAULT 'IMPORTED' COMMENT '来源状态：IMPORTED/UPDATED/FAILED',
  `import_message` varchar(512) DEFAULT NULL COMMENT '导入结果说明',
  `extension` json DEFAULT NULL COMMENT 'Excel 原始扩展字段',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_batch_style_tenant` (`batch_no`, `style_no`, `tenant_id`, `deleted`),
  KEY `idx_style_no` (`style_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品上新节点 Excel 导入记录';

SET @clothing_menu = (SELECT id FROM system_menu WHERE parent_id = 0 AND path = '/clothing' AND deleted = b'0' ORDER BY id LIMIT 1);
SET @task_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'task' AND deleted = b'0' ORDER BY id LIMIT 1);
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '导入模板', 'clothing:launch-node:import-template', 3, 10, @task_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:launch-node:import-template' AND deleted = b'0');
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '导入', 'clothing:launch-node:import', 3, 11, @task_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:launch-node:import' AND deleted = b'0');
