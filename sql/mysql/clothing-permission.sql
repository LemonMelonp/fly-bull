-- Run after clothing-demo.sql for existing databases. Safe to re-run.
SET @column_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'clothing_task' AND COLUMN_NAME = 'dept_id');
SET @ddl = IF(@column_exists = 0, 'ALTER TABLE clothing_task ADD COLUMN dept_id BIGINT NULL COMMENT ''发起时所属部门''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @index_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'clothing_task' AND INDEX_NAME = 'idx_dept_id');
SET @ddl = IF(@index_exists = 0, 'ALTER TABLE clothing_task ADD INDEX idx_dept_id (dept_id)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- For old rows, creator's current department is a best-effort approximation.
UPDATE clothing_task t JOIN system_users u ON u.id = CAST(t.creator AS UNSIGNED) AND u.tenant_id = t.tenant_id
  SET t.dept_id = u.dept_id WHERE t.dept_id IS NULL AND t.creator REGEXP '^[0-9]+$';

-- Assign directory, page and button permissions to roles in Menu Management.
-- BPM node assignees must additionally receive that node's page/query and approve/return permissions.
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, status, visible, keep_alive, always_show)
SELECT '上新管理', '', 1, 30, 0, '/clothing', 'ep:goods', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = 0 AND path = '/clothing' AND deleted = b'0');
SET @clothing_menu = (SELECT id FROM system_menu WHERE parent_id = 0 AND path = '/clothing' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '任务管理', 'clothing:task:query', 2, 1, @clothing_menu, 'task', 'ep:list', 'clothing/task/index', 'ClothingTask', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'task' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '样衣交付', 'clothing:sample-delivery:query', 2, 2, @clothing_menu, 'sample-delivery', 'ep:box', 'clothing/sampleDelivery/index', 'ClothingSampleDelivery', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'sample-delivery' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '确认样衣', 'clothing:sample-confirm:query', 2, 3, @clothing_menu, 'sample-confirm', 'ep:circle-check-filled', 'clothing/sampleConfirm/index', 'ClothingSampleConfirm', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'sample-confirm' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI搭配方案输出', 'clothing:ai-matching-output:query', 2, 4, @clothing_menu, 'ai-matching-output', 'ep:picture-filled', 'clothing/aiMatchingOutput/index', 'ClothingAiMatchingOutput', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-matching-output' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI搭配方案审核', 'clothing:ai-matching-review:query', 2, 5, @clothing_menu, 'ai-matching-review', 'ep:document-checked', 'clothing/aiMatchingReview/index', 'ClothingAiMatchingReview', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-matching-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI图片生成任务分发', 'clothing:ai-image-task-dispatch:query', 2, 6, @clothing_menu, 'ai-image-task-dispatch', 'ep:promotion', 'clothing/aiImageTaskDispatch/index', 'ClothingAiImageTaskDispatch', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-image-task-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI图片生成任务(模特图)', 'clothing:ai-model-image-task:query', 2, 7, @clothing_menu, 'ai-model-image-task', 'ep:picture', 'clothing/aiModelImageTask/index', 'ClothingAiModelImageTask', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-model-image-task' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI图片审核任务(模特图)', 'clothing:ai-model-image-review-task:query', 2, 8, @clothing_menu, 'ai-model-image-review-task', 'ep:stamp', 'clothing/aiModelImageReviewTask/index', 'ClothingAiModelImageReviewTask', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-model-image-review-task' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI图片生成任务(动作图)', 'clothing:ai-action-image-task:query', 2, 9, @clothing_menu, 'ai-action-image-task', 'ep:picture-filled', 'clothing/aiActionImageTask/index', 'ClothingAiActionImageTask', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-action-image-task' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT 'AI图片审核任务(动作图)', 'clothing:ai-action-image-review-task:query', 2, 10, @clothing_menu, 'ai-action-image-review-task', 'ep:stamp', 'clothing/aiActionImageReviewTask/index', 'ClothingAiActionImageReviewTask', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-action-image-review-task' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '修图任务分发', 'clothing:retouch-task-dispatch:query', 2, 11, @clothing_menu, 'retouch-task-dispatch', 'ep:brush', 'clothing/retouchTaskDispatch/index', 'ClothingRetouchTaskDispatch', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch-task-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '修图', 'clothing:retouch:query', 2, 12, @clothing_menu, 'retouch', 'ep:magic-stick', 'clothing/retouch/index', 'ClothingRetouch', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch' AND deleted = b'0');
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '修图审核', 'clothing:retouch-review:query', 2, 13, @clothing_menu, 'retouch-review', 'ep:document-checked', 'clothing/retouchReview/index', 'ClothingRetouchReview', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '页面制作任务分发', 'clothing:page-production-task-dispatch:query', 2, 14, @clothing_menu, 'page-production-task-dispatch', 'ep:promotion', 'clothing/pageProductionTaskDispatch/index', 'ClothingPageProductionTaskDispatch', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-production-task-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '页面制作', 'clothing:page-production:query', 2, 15, @clothing_menu, 'page-production', 'ep:document', 'clothing/pageProduction/index', 'ClothingPageProduction', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-production' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '页面审核', 'clothing:page-review:query', 2, 16, @clothing_menu, 'page-review', 'ep:stamp', 'clothing/pageReview/index', 'ClothingPageReview', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '页面上新任务分发', 'clothing:page-listing-task-dispatch:query', 2, 17, @clothing_menu, 'page-listing-task-dispatch', 'ep:promotion', 'clothing/pageListingTaskDispatch/index', 'ClothingPageListingTaskDispatch', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-listing-task-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show)
SELECT '上新', 'clothing:page-listing:query', 2, 18, @clothing_menu, 'page-listing', 'ep:upload-filled', 'clothing/pageListing/index', 'ClothingPageListing', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-listing' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'task' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '创建任务', 'clothing:task:create', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:create' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '导入任务', 'clothing:task:import', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:import' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '编辑草稿', 'clothing:task:update', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:update' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '终止流程', 'clothing:task:terminate', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:terminate' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '删除草稿', 'clothing:task:delete', 3, 4, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:delete' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '任务管理（按角色数据范围）', 'clothing:task:manage', 3, 5, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:task:manage' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'sample-delivery' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '审批通过', 'clothing:sample-delivery:approve', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-delivery:approve' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '退回', 'clothing:sample-delivery:return', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-delivery:return' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结及解冻', 'clothing:sample-delivery:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-delivery:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'sample-confirm' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '审批通过', 'clothing:sample-confirm:approve', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-confirm:approve' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '退回', 'clothing:sample-confirm:return', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-confirm:return' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结及解冻', 'clothing:sample-confirm:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:sample-confirm:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-matching-output' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '下载静物图', 'clothing:ai-matching-output:download-still', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-matching-output:download-still' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI搭配方案输出', 'clothing:ai-matching-output:generate', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-matching-output:generate' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-matching-output:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-matching-output:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-matching-review' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI搭配方案审核', 'clothing:ai-matching-review:review', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-matching-review:review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-matching-review:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-matching-review:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-image-task-dispatch' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '批量任务分发', 'clothing:ai-image-task-dispatch:batch-dispatch', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-image-task-dispatch:batch-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI图片任务分发', 'clothing:ai-image-task-dispatch:dispatch', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-image-task-dispatch:dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-image-task-dispatch:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-image-task-dispatch:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-model-image-task' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI图片生成', 'clothing:ai-model-image-task:generate', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-model-image-task:generate' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-model-image-task:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-model-image-task:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-model-image-review-task' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI图片审核', 'clothing:ai-model-image-review-task:review', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-model-image-review-task:review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-model-image-review-task:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-model-image-review-task:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-action-image-task' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI图片生成', 'clothing:ai-action-image-task:generate', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-action-image-task:generate' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-action-image-task:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-action-image-task:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'ai-action-image-review-task' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT 'AI图片审核', 'clothing:ai-action-image-review-task:review', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-action-image-review-task:review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:ai-action-image-review-task:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:ai-action-image-review-task:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch-task-dispatch' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '批量任务分发', 'clothing:retouch-task-dispatch:batch-dispatch', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch-task-dispatch:batch-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '修图任务分发', 'clothing:retouch-task-dispatch:dispatch', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch-task-dispatch:dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:retouch-task-dispatch:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch-task-dispatch:freeze' AND deleted = b'0');


SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '下载图片', 'clothing:retouch:download', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch:download' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '提交审核', 'clothing:retouch:submit-review', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch:submit-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:retouch:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch:freeze' AND deleted = b'0');
SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'retouch-review' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '修图审核', 'clothing:retouch-review:review', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch-review:review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:retouch-review:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:retouch-review:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-production-task-dispatch' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '批量任务分发', 'clothing:page-production-task-dispatch:batch-dispatch', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production-task-dispatch:batch-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '页面制作任务分发', 'clothing:page-production-task-dispatch:dispatch', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production-task-dispatch:dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:page-production-task-dispatch:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production-task-dispatch:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-production' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '下载素材', 'clothing:page-production:download-material', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production:download-material' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '提交审核', 'clothing:page-production:submit-review', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production:submit-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:page-production:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-production:freeze' AND deleted = b'0');


SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-review' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '页面审核', 'clothing:page-review:review', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-review:review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:page-review:freeze', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-review:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-listing-task-dispatch' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '批量任务分发', 'clothing:page-listing-task-dispatch:batch-dispatch', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing-task-dispatch:batch-dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '页面上新任务分发', 'clothing:page-listing-task-dispatch:dispatch', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing-task-dispatch:dispatch' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:page-listing-task-dispatch:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing-task-dispatch:freeze' AND deleted = b'0');

SET @page_menu = (SELECT id FROM system_menu WHERE parent_id = @clothing_menu AND path = 'page-listing' AND deleted = b'0' ORDER BY id LIMIT 1);

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '下载素材', 'clothing:page-listing:download-material', 3, 1, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing:download-material' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '提交审核', 'clothing:page-listing:submit-review', 3, 2, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing:submit-review' AND deleted = b'0');

INSERT INTO system_menu (name, permission, type, sort, parent_id, path, status, visible, keep_alive, always_show)
SELECT '冻结', 'clothing:page-listing:freeze', 3, 3, @page_menu, '', 0, b'1', b'1', b'1'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission = 'clothing:page-listing:freeze' AND deleted = b'0');
