-- 2026-10-21：审核退回上一执行节点，保留原分发来源并创建独立返工轮次。
-- 已有 bpm_style_assignment_batch 表的环境，在部署新后端前执行一次。
-- 全新环境只需执行已更新的 bpm-style-assignment.sql，不要再重复执行此升级脚本。
-- 原有记录自动使用空串，不修改原分发授权、素材、成果或现有批次状态。
ALTER TABLE `bpm_style_assignment_batch`
  ADD COLUMN `rework_source_task_id` varchar(64) NOT NULL DEFAULT '' COMMENT '本轮返工来源审核待办，首次分发为空' AFTER `source_task_id`,
  DROP INDEX `uk_source_target`,
  ADD UNIQUE KEY `uk_source_target` (`tenant_id`, `source_task_id`, `target_node_key`, `rework_source_task_id`, `deleted`);
