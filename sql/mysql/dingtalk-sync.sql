-- 钉钉通讯录单向同步增量脚本：先备份，在已有 fly-bull 数据库中执行。
-- 不包含应用密钥，不删除现有数据，不自动向角色授予权限。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `system_dingtalk_user_bind` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `corp_id` varchar(128) COLLATE utf8mb4_bin NOT NULL COMMENT '钉钉企业编号',
  `user_id` bigint NOT NULL COMMENT '本地员工编号，关联 system_users.id',
  `dingtalk_userid` varchar(128) COLLATE utf8mb4_bin NOT NULL COMMENT '钉钉企业成员编号',
  `union_id` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '钉钉联合身份编号，不直接等同登录 openid',
  `dept_ids` text COLLATE utf8mb4_unicode_ci COMMENT '钉钉部门编号数组，JSON 字符串',
  `last_sync_time` datetime DEFAULT NULL COMMENT '最后成功同步时间，手工绑定时为空',
  `creator` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dingtalk_user_remote` (`tenant_id`, `corp_id`, `dingtalk_userid`),
  UNIQUE KEY `uk_dingtalk_user_local` (`tenant_id`, `corp_id`, `user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='钉钉通讯录员工映射';

CREATE TABLE IF NOT EXISTS `system_dingtalk_dept_bind` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `corp_id` varchar(128) COLLATE utf8mb4_bin NOT NULL COMMENT '钉钉企业编号',
  `dept_id` bigint NOT NULL COMMENT '本地部门编号，关联 system_dept.id',
  `dingtalk_dept_id` bigint NOT NULL COMMENT '钉钉部门编号',
  `last_sync_time` datetime DEFAULT NULL COMMENT '最后成功同步时间，手工绑定时为空',
  `creator` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dingtalk_dept_remote` (`tenant_id`, `corp_id`, `dingtalk_dept_id`),
  UNIQUE KEY `uk_dingtalk_dept_local` (`tenant_id`, `corp_id`, `dept_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='钉钉通讯录部门映射';

-- 添加到用户管理下的操作权限；由管理员通过角色管理明确授权。
INSERT INTO `system_menu` (`name`, `permission`, `type`, `sort`, `parent_id`, `path`,
  `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`)
SELECT '钉钉通讯录同步与映射', 'system:dingtalk:sync', 3, 20, parent.id, '', '#', '', NULL, 0, b'1', b'1', b'1'
FROM (SELECT MIN(id) AS id FROM `system_menu` WHERE `permission` = 'system:user:list' AND `deleted` = b'0') parent
WHERE parent.id IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM `system_menu` WHERE `permission` = 'system:dingtalk:sync' AND `deleted` = b'0'
);

-- 唯一键故意覆盖逻辑删除记录，禁止删除映射后悄悄新建员工。
-- 如需解除或更换映射，应备份并人工核对对应本地账号及全部外部编号，不能只改 deleted。