-- 已终止任务重新发起增量脚本（MySQL 5.7+），先选择目标数据库并备份。
-- 在同一连接整体执行；可重复执行。不修改原任务、流程或历史数据。
-- 已有环境执行本增量脚本，无需重跑 clothing-demo.sql / clothing-launch-node.sql。
-- 前置条件：若尚未放开同款号唯一约束，请先执行 clothing-task-allow-duplicate-style-no.sql，
-- 否则沿用原款号保存为新任务时仍会被旧数据库唯一索引拦截。
SET NAMES utf8mb4;
SET @restart_column_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clothing_task' AND COLUMN_NAME = 'source_task_id');
SET @restart_ddl = IF(@restart_column_exists = 0,
    'ALTER TABLE `clothing_task` ADD COLUMN `source_task_id` bigint DEFAULT NULL COMMENT ''重新发起的来源任务编号'' AFTER `process_instance_id`',
    'SELECT ''source_task_id already exists'' AS result');
PREPARE restart_stmt FROM @restart_ddl;
EXECUTE restart_stmt;
DEALLOCATE PREPARE restart_stmt;
