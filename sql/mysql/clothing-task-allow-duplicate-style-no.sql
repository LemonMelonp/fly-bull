-- 允许同款号创建多条独立任务；MySQL 5.7+，请先选择目标数据库，并在同一连接整体执行。
-- 先备份数据库，在维护窗口暂停新建/导入，执行后部署配套后端和前端。
-- 只将旧版两个唯一索引替换为普通索引，不删除任何任务/导入数据，不迁移运行中的流程。
-- 可重复执行；表或旧索引不存在时跳过，适用于已安装环境及新版初始化环境。
SET NAMES utf8mb4;

-- clothing_task：仅在旧款号唯一索引存在时修改，已有普通索引则仅删除旧唯一索引。
SET @has_old_unique = (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'clothing_task'
      AND index_name = 'uk_style_no_tenant' AND non_unique = 0);
SET @has_normal_index = (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'clothing_task'
      AND index_name = 'idx_style_no_tenant');
SET @ddl = IF(@has_old_unique > 0,
    IF(@has_normal_index > 0,
        'ALTER TABLE `clothing_task` DROP INDEX `uk_style_no_tenant`',
        'ALTER TABLE `clothing_task` DROP INDEX `uk_style_no_tenant`, ADD INDEX `idx_style_no_tenant` (`style_no`, `tenant_id`, `deleted`)'),
    'SELECT ''clothing_task: no legacy unique index, skipped'' AS migration_result');
PREPARE clothing_duplicate_style_stmt FROM @ddl;
EXECUTE clothing_duplicate_style_stmt;
DEALLOCATE PREPARE clothing_duplicate_style_stmt;

-- clothing_launch_node：仅在旧款号唯一索引存在时修改，已有普通索引则仅删除旧唯一索引。
SET @has_old_unique = (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'clothing_launch_node'
      AND index_name = 'uk_batch_style_tenant' AND non_unique = 0);
SET @has_normal_index = (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'clothing_launch_node'
      AND index_name = 'idx_batch_style_tenant');
SET @ddl = IF(@has_old_unique > 0,
    IF(@has_normal_index > 0,
        'ALTER TABLE `clothing_launch_node` DROP INDEX `uk_batch_style_tenant`',
        'ALTER TABLE `clothing_launch_node` DROP INDEX `uk_batch_style_tenant`, ADD INDEX `idx_batch_style_tenant` (`batch_no`, `style_no`, `tenant_id`, `deleted`)'),
    'SELECT ''clothing_launch_node: no legacy unique index, skipped'' AS migration_result');
PREPARE clothing_duplicate_style_stmt FROM @ddl;
EXECUTE clothing_duplicate_style_stmt;
DEALLOCATE PREPARE clothing_duplicate_style_stmt;

-- 验收：这两个索引的 NON_UNIQUE 应为 1；不应再出现两个旧款号唯一索引。
SELECT table_name, index_name, non_unique, seq_in_index, column_name
FROM information_schema.statistics
WHERE table_schema = DATABASE()
  AND table_name IN ('clothing_task', 'clothing_launch_node')
  AND index_name IN ('uk_style_no_tenant', 'idx_style_no_tenant',
                     'uk_batch_style_tenant', 'idx_batch_style_tenant')
ORDER BY table_name, index_name, seq_in_index;
-- 注意：启用后可能已产生同款多条记录，不能直接恢复旧唯一索引；回滚应用前需评估重复数据。
