-- 动态流程节点表单版本化（MySQL 8.x）
-- 请在部署新版后端前手工执行。本脚本不会被应用自动执行。
-- 前提：当前 bpm_form 没有需要迁移的旧数据。

ALTER TABLE `bpm_form`
    DROP COLUMN `conf`,
    DROP COLUMN `fields`,
    ADD COLUMN `current_draft_version_id` bigint NULL COMMENT '当前草稿版本编号' AFTER `status`,
    ADD COLUMN `current_published_version_id` bigint NULL COMMENT '当前发布版本编号' AFTER `current_draft_version_id`,
    ADD COLUMN `next_version_no` int NOT NULL DEFAULT 1 COMMENT '下一个版本号' AFTER `current_published_version_id`,
    ADD COLUMN `revision` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号' AFTER `next_version_no`;

CREATE TABLE `bpm_form_version` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '表单版本编号，流程节点 formKey 保存此值',
    `form_id` bigint NOT NULL COMMENT '表单定义编号',
    `version_no` int NOT NULL COMMENT '版本号，从 1 开始',
    `status` tinyint NOT NULL COMMENT '版本状态：0 草稿、1 已发布、2 已停用',
    `conf` longtext NOT NULL COMMENT 'FormCreate 表单配置',
    `fields` longtext NOT NULL COMMENT 'FormCreate 表单项 JSON',
    `actions` longtext NULL COMMENT '需要菜单授权的业务按钮 JSON',
    `schema_hash` char(64) NULL COMMENT '发布时的表单结构 SHA-256',
    `published_by` bigint NULL COMMENT '发布人编号',
    `published_time` datetime NULL COMMENT '发布时间',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bpm_form_version` (`form_id`, `version_no`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='动态表单版本';

-- system_menu 不需要增加字段或新表。
-- 表单发布时，应用按以下固定权限编码写入现有 system_menu：
-- 页面：bpm:form:{formId}:view
-- 按钮：bpm:form:{formId}:action:{actionCode}
-- 流程部署时，每个 UserTask 还会写入一套节点列表页菜单（parent_id = 0）：
-- 页面：bpm:node:{processDefinitionKey}:{taskDefinitionKey}:view
-- 按钮：bpm:node:{processDefinitionKey}:{taskDefinitionKey}:action:{actionCode}
