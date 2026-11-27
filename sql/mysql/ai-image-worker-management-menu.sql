-- Worker 管理菜单增量；仅 DML，不重跑生图/Worker 建表脚本。
-- 已只读核验本地实际数据库：唯一有效 AI 根目录为 2758，系统租户为 1，尚无 Worker 菜单。
-- 编号仅作核验记录，执行仍动态定位；默认给既有 super_admin 授权，不给普通角色扩大审查权限。
-- MySQL 5.7+；执行前选中目标数据库、备份，并确认以下表与仓库结构一致。
-- 整个文件在同一连接执行；不要与其他发布脚本并发修改菜单。
-- 默认：仅当恰有一个有效系统租户（package_id=0）时自动选中该租户。
-- 如需指定租户，在本文件之前同连接 SET @worker_target_tenant_id = 实际租户编号；
-- 普通绘图角色只继承 query；review 为人工干预权限，默认只给既有 super_admin。
-- 可选：SET @worker_review_role_id = 已审批的角色编号；只给同租户且已有查询资格的角色。
-- 不自动修改 system_tenant_package：套餐为共享配置，盲目追加会扩大其他租户权限。
-- 非系统租户须由平台管理员先在“租户套餐”中明确加入 AI 目录、Worker 菜单及所需按钮，
-- 再运行本脚本补充同租户角色授权；首次执行可先创建菜单，再配置套餐并重跑。
-- 不恢复软删除记录，不启用既有停用菜单，不覆盖存在冲突的菜单。
-- 直接 SQL 不触发应用的权限缓存清理；执行后的操作见文件末尾。

SET NAMES utf8mb4;
SET @worker_target_tenant_id = COALESCE(@worker_target_tenant_id, (
    SELECT IF(COUNT(*) = 1, MIN(id), NULL)
    FROM system_tenant
    WHERE deleted = b'0' AND status = 0 AND package_id = 0
      AND (expire_time IS NULL OR expire_time > NOW())
));
SET @worker_review_role_id = COALESCE(@worker_review_role_id, NULL);

-- 命名锁串行化本脚本的并发重跑；获取失败则后续所有写入跳过。
SET @worker_lock_name = CONCAT('ai-worker-menu:', LEFT(SHA2(DATABASE(), 256), 40));
SET @worker_lock_ok = GET_LOCK(@worker_lock_name, 10);
START TRANSACTION;

-- 不用 MIN(id) 任意选取重复目录；仅允许唯一有效的根级 AI 目录。
SET @worker_ai_parent_id = (
    SELECT IF(COUNT(*) = 1, MIN(id), NULL)
    FROM system_menu
    WHERE deleted = b'0' AND status = 0 AND visible = b'1'
      AND type = 1 AND parent_id = 0 AND path IN ('/ai', 'ai')
);
SET @worker_menu_matches = (
    SELECT COUNT(*) FROM system_menu
    WHERE deleted = b'0' AND (
        permission = 'ai:image-worker:query'
        OR component_name = 'AiImageWorker'
        OR component IN ('ai/image/worker/index', 'ai/image/worker/index.vue')
        OR (parent_id = @worker_ai_parent_id AND path = 'image-worker')
    )
);

INSERT INTO system_menu
    (name, permission, type, sort, parent_id, path, icon, component, component_name,
     status, visible, keep_alive, always_show, creator, updater, deleted)
SELECT 'Worker管理', 'ai:image-worker:query', 2, 12, @worker_ai_parent_id,
       'image-worker', 'ep:monitor', 'ai/image/worker/index', 'AiImageWorker',
  0, b'1', b'0', b'1', 'worker-menu-sql', 'worker-menu-sql', b'0'
WHERE @worker_lock_ok = 1 AND @worker_ai_parent_id IS NOT NULL
  AND @worker_menu_matches = 0;

-- 既有记录必须完整匹配才复用；有冲突时不强制覆盖或再建一个。
SET @worker_menu_id = (
    SELECT IF(COUNT(*) = 1, MIN(id), NULL) FROM system_menu
    WHERE deleted = b'0' AND (
        permission = 'ai:image-worker:query'
        OR component_name = 'AiImageWorker'
        OR component IN ('ai/image/worker/index', 'ai/image/worker/index.vue')
        OR (parent_id = @worker_ai_parent_id AND path = 'image-worker')
    )
);
SET @worker_menu_id = (
    SELECT id FROM system_menu
    WHERE id = @worker_menu_id AND parent_id = @worker_ai_parent_id
      AND deleted = b'0' AND status = 0 AND visible = b'1' AND type = 2
      AND path = 'image-worker' AND component = 'ai/image/worker/index'
      AND component_name = 'AiImageWorker' AND permission = 'ai:image-worker:query'
);

INSERT INTO system_menu
    (name, permission, type, sort, parent_id, path, icon, component,
     status, visible, keep_alive, always_show, creator, updater, deleted)
SELECT 'Worker人工审查', 'ai:image-worker:review', 3, 1, @worker_menu_id,
       '', '#', '', 0, b'1', b'1', b'1', 'worker-menu-sql', 'worker-menu-sql', b'0'
WHERE @worker_lock_ok = 1 AND @worker_menu_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM system_menu
      WHERE deleted = b'0' AND permission = 'ai:image-worker:review'
  );
SET @worker_review_id = (
    SELECT IF(COUNT(*) = 1, MIN(id), NULL) FROM system_menu
    WHERE deleted = b'0' AND permission = 'ai:image-worker:review'
);
SET @worker_review_id = (
    SELECT id FROM system_menu
    WHERE id = @worker_review_id AND parent_id = @worker_menu_id
      AND deleted = b'0' AND status = 0 AND type = 3
);

-- system_menu 不含 tenant_id；system_role_menu 必须显式写入角色本身的 tenant_id。
-- 系统租户套餐号为 0；其他租户必须已有有效套餐并包含全部待授菜单。
-- 不通过仅拥有 AI 根目录来扩大权限：查询继承要求已有同目录下的绘图页面授权。
INSERT INTO system_role_menu (role_id, menu_id, tenant_id, creator, updater, deleted)
SELECT r.id, target.id, r.tenant_id, 'worker-menu-sql', 'worker-menu-sql', b'0'
FROM system_role r
JOIN system_tenant t ON t.id = r.tenant_id AND t.deleted = b'0' AND t.status = 0
LEFT JOIN system_tenant_package p ON p.id = t.package_id AND p.deleted = b'0' AND p.status = 0
JOIN system_menu target ON target.id IN (@worker_ai_parent_id, @worker_menu_id, @worker_review_id)
WHERE @worker_lock_ok = 1 AND @worker_menu_id IS NOT NULL
  AND r.deleted = b'0' AND r.status = 0 AND r.tenant_id = @worker_target_tenant_id
  AND (t.expire_time IS NULL OR t.expire_time > NOW())
  AND (
      r.code = 'super_admin'
      OR EXISTS (
          SELECT 1 FROM system_role_menu source_grant
          JOIN system_menu source_menu ON source_menu.id = source_grant.menu_id
          WHERE source_grant.role_id = r.id AND source_grant.tenant_id = r.tenant_id
            AND source_grant.deleted = b'0'
            AND source_menu.deleted = b'0' AND source_menu.status = 0 AND source_menu.type = 2
            AND (source_menu.component IN ('ai/image/index/index', 'ai/image/index/index.vue',
                                          'ai/image/manager/index', 'ai/image/manager/index.vue')
                 OR source_menu.component_name IN ('AiImage', 'AiImageManager'))
            AND (source_menu.parent_id = @worker_ai_parent_id OR EXISTS (
                SELECT 1 FROM system_menu source_parent
                WHERE source_parent.id = source_menu.parent_id AND source_parent.deleted = b'0'
                  AND source_parent.status = 0 AND source_parent.parent_id = @worker_ai_parent_id
            ))
      )
  )
  AND (target.id <> COALESCE(@worker_review_id, -1)
       OR r.code = 'super_admin' OR r.id = @worker_review_role_id)
  AND (t.package_id = 0 OR (
      JSON_CONTAINS(IF(JSON_VALID(p.menu_ids), p.menu_ids, '[]'), CAST(@worker_ai_parent_id AS JSON))
      AND JSON_CONTAINS(IF(JSON_VALID(p.menu_ids), p.menu_ids, '[]'), CAST(@worker_menu_id AS JSON))
      AND JSON_CONTAINS(IF(JSON_VALID(p.menu_ids), p.menu_ids, '[]'), CAST(target.id AS JSON))
  ))
  AND NOT EXISTS (
      SELECT 1 FROM system_role_menu existing_grant
      WHERE existing_grant.role_id = r.id AND existing_grant.menu_id = target.id
        AND existing_grant.tenant_id = r.tenant_id AND existing_grant.deleted = b'0'
  );

COMMIT;
SELECT @worker_lock_ok AS lock_acquired, @worker_ai_parent_id AS ai_parent_id,
       @worker_menu_id AS worker_menu_id, @worker_review_id AS review_button_id,
       @worker_target_tenant_id AS target_tenant_id,
       CASE WHEN COALESCE(@worker_lock_ok, 0) <> 1 THEN '未获得锁，未写入'
            WHEN @worker_ai_parent_id IS NULL THEN 'AI父目录缺失、重复、停用或隐藏，未创建菜单'
            WHEN @worker_menu_id IS NULL THEN 'Worker菜单冲突或停用，请人工核对，未授权'
            WHEN @worker_target_tenant_id IS NULL THEN '菜单已就绪；未选中唯一系统租户，未授权'
            WHEN @worker_review_id IS NULL THEN '查询菜单已就绪；审查按钮冲突，请人工核对'
            ELSE '菜单已就绪；请核对下方角色授权及租户套餐结果' END AS result;
SELECT m.id, m.name, m.permission, m.parent_id, m.path, m.component, m.component_name
FROM system_menu m WHERE m.deleted = b'0' AND m.id IN (@worker_menu_id, @worker_review_id);
SELECT r.tenant_id, r.id AS role_id, r.code, rm.menu_id, m.permission
FROM system_role_menu rm
JOIN system_role r ON r.id = rm.role_id AND r.tenant_id = rm.tenant_id
JOIN system_menu m ON m.id = rm.menu_id AND m.deleted = b'0'
WHERE rm.deleted = b'0' AND r.deleted = b'0' AND r.status = 0
  AND r.tenant_id = @worker_target_tenant_id AND rm.menu_id IN (@worker_menu_id, @worker_review_id);
SELECT t.id AS tenant_id, t.package_id, p.status AS package_status,
       CASE WHEN t.package_id = 0 THEN '系统租户：无需追加套餐'
            ELSE '非系统租户：套餐须显式包含AI目录、Worker菜单及所需按钮；本脚本不修改套餐' END AS package_notice
FROM system_tenant t LEFT JOIN system_tenant_package p ON p.id = t.package_id AND p.deleted = b'0'
WHERE t.deleted = b'0' AND t.id = @worker_target_tenant_id;
DO RELEASE_LOCK(@worker_lock_name);

-- 执行报错时先 ROLLBACK 并释放本脚本命名锁，不要忽略错误继续执行 COMMIT。
-- 执行成功后：退出当前账号并重新登录，清除前端路由缓存后刷新。
-- SQL 绕过了应用 @CacheEvict：由运维定向清理菜单/权限相关 Redis 缓存，
-- 若菜单服务还使用本地缓存则重启相应后端实例；仅重启不保证清除 Redis 缓存。
-- 禁止 FLUSHDB/FLUSHALL，禁止为了显示菜单给全部角色或全部套餐授权。