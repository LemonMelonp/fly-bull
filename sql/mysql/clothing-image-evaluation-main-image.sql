-- AI 生图审核主图序号；已有环境在部署新版后端前执行，选择目标数据库后在同一连接整体运行。
-- 可重复执行；历史评价保持 NULL（未指定），不修改评分、评论或流程数据。
SET NAMES utf8mb4;
SET @evaluation_main_image_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clothing_image_evaluation' AND COLUMN_NAME = 'main_image_no');
SET @evaluation_main_image_ddl = IF(@evaluation_main_image_exists = 0,
    'ALTER TABLE `clothing_image_evaluation` ADD COLUMN `main_image_no` tinyint DEFAULT NULL COMMENT ''NULL=未指定，主图1至5'' AFTER `rating`',
    'SELECT ''main_image_no already exists'' AS result');
PREPARE evaluation_main_image_stmt FROM @evaluation_main_image_ddl;
EXECUTE evaluation_main_image_stmt;
DEALLOCATE PREPARE evaluation_main_image_stmt;
