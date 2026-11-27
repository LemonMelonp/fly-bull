-- 必须先执行计费升级、ai-image-generation-phase1.sql，再审核执行本脚本一次。
-- 不修改 LEGACY 记录，不自动执行，不适用于无备份重复运行。
ALTER TABLE ai_image_generation_task
 ADD COLUMN route_snapshot TEXT DEFAULT NULL COMMENT '模型名和凭据引用，不含供应商密钥';
ALTER TABLE ai_image_generation_item
 ADD COLUMN worker_id VARCHAR(128) DEFAULT NULL,
 ADD COLUMN token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
 ADD COLUMN lease_until DATETIME DEFAULT NULL,
 ADD COLUMN heartbeat_time DATETIME DEFAULT NULL,
 ADD COLUMN calling_time DATETIME DEFAULT NULL,
 ADD COLUMN error_code VARCHAR(64) DEFAULT NULL,
 ADD COLUMN review_note VARCHAR(1000) DEFAULT NULL,
 ADD COLUMN completion_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
 ADD KEY idx_worker_expiry (execution_status, lease_until, id);
SHOW CREATE TABLE ai_image_generation_item;
SHOW CREATE TABLE ai_image_generation_task;
-- 核查权限 ai:image-worker:review 须在现有菜单/角色管理中单独建立并授权。