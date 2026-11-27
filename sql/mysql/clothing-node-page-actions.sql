-- 2026-10-08：先执行本迁移，再重启后端；DDL只执行一次。
ALTER TABLE clothing_task ADD COLUMN freeze_periods JSON NULL COMMENT '冻结区间：开始/结束毫秒、操作人、原因';
-- 已冻结的旧记录从本次迁移开始计时；旧系统没有历史区间，无法追溯之前的冻结耗时。
UPDATE clothing_task SET freeze_periods = JSON_ARRAY(JSON_OBJECT(
    'startTime', CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS UNSIGNED),
    'endTime', NULL, 'reason', freeze_reason)) WHERE frozen = 1 AND freeze_periods IS NULL;
