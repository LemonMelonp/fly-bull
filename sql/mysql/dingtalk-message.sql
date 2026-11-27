-- 钉钉单人工作通知增量脚本，可重复执行，不自动向角色授予权限。
-- 进程内异步事件不持久恢复、不自动重试；已受理不等于最终送达。
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `system_dingtalk_message_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `user_id` bigint DEFAULT NULL COMMENT '本地员工编号',
  `client_id` bigint DEFAULT NULL COMMENT '本地社交客户端主键',
  `corp_id` varchar(128) DEFAULT NULL COMMENT '钉钉企业编号',
  `business_key` varchar(256) DEFAULT NULL COMMENT '调用方业务编号',
  `title` varchar(256) DEFAULT NULL COMMENT '标题',
  `content` text COMMENT '正文',
  `url` varchar(2048) DEFAULT NULL COMMENT '消息链接',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0待发 1已受理非送达 2失败',
  `task_id` bigint DEFAULT NULL COMMENT '钉钉受理任务编号',
  `error_message` varchar(256) DEFAULT NULL COMMENT '本地固定安全错误提示',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  `tenant_id` bigint NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_tenant_user` (`tenant_id`, `user_id`, `id`),
  KEY `idx_tenant_status` (`tenant_id`, `status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='钉钉单人工作通知日志';

INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
  `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT '钉钉工作通知与日志', 'system:dingtalk:message', 3, 21, parent.id, '', '#', '', NULL, 0, b'1', b'1', b'1'
FROM (SELECT MIN(id) AS id FROM `system_menu` WHERE `permission` = 'system:user:list' AND `deleted` = b'0') parent
WHERE parent.id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM `system_menu` WHERE `permission` = 'system:dingtalk:message' AND `deleted` = b'0'
);