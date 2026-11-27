-- 仅供人工审核执行；本次开发未连接数据库、未执行 SQL。
-- 全局身份与精确授权，不使用租户拦截。先备份，再在同一连接执行。
CREATE TABLE IF NOT EXISTS ai_image_worker_identity (
    worker_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BIT(1) NOT NULL DEFAULT b'0',
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (worker_id)
) ENGINE=InnoDB COMMENT='Worker全局机器身份，仅存摘要';

CREATE TABLE IF NOT EXISTS ai_image_worker_grant (
    worker_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id BIGINT NOT NULL,
    model_id BIGINT NOT NULL,
    PRIMARY KEY (worker_id,tenant_id,model_id),
    CONSTRAINT fk_ai_worker_grant_identity FOREIGN KEY (worker_id)
        REFERENCES ai_image_worker_identity(worker_id)
) ENGINE=InnoDB COMMENT='Worker精确租户模型授权';

START TRANSACTION;
-- 仅首次迁移已有配置；重跑不覆盖后续停用、令牌轮换或授权编辑。
SET @worker_seed_new = NOT EXISTS (
    SELECT 1 FROM ai_image_worker_identity WHERE worker_id='worker-one'
);
INSERT INTO ai_image_worker_identity(worker_id,enabled,token_hash)
SELECT 'worker-one',b'1','ae54ba9278d2722961c95519bde403b8183b2a4b90aa9b996ec972679cf98a81'
WHERE @worker_seed_new;
INSERT INTO ai_image_worker_grant(worker_id,tenant_id,model_id)
SELECT 'worker-one',1,63 WHERE @worker_seed_new;
COMMIT;

-- 前置：已运行 ai-image-worker-management-menu.sql。只复用唯一启用 Worker 菜单。
SET @worker_auth_parent = (
    SELECT IF(COUNT(*)=1,MIN(id),NULL) FROM system_menu
    WHERE permission='ai:image-worker:query' AND deleted=0 AND status=0 AND type=2
);
START TRANSACTION;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,
                        status,visible,keep_alive,always_show,creator,updater,deleted)
SELECT 'Worker授权管理','ai:image-worker:manage',3,2,@worker_auth_parent,'','#','',
       0,b'1',b'1',b'1','worker-auth-sql','worker-auth-sql',b'0'
WHERE @worker_auth_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM system_menu WHERE permission='ai:image-worker:manage' AND deleted=0
);
SET @worker_auth_menu = (
    SELECT IF(COUNT(*)=1,MIN(id),NULL) FROM system_menu
    WHERE permission='ai:image-worker:manage' AND parent_id=@worker_auth_parent
      AND deleted=0 AND status=0 AND type=3
);
-- 不追加套餐，不给普通租户 super_admin，也不向其他角色扩散 manage。
INSERT INTO system_role_menu(role_id,menu_id,tenant_id,creator,updater,deleted)
SELECT r.id,@worker_auth_menu,r.tenant_id,'worker-auth-sql','worker-auth-sql',b'0'
FROM system_role r JOIN system_tenant t ON t.id=r.tenant_id
WHERE @worker_auth_menu IS NOT NULL AND r.code='super_admin' AND r.status=0 AND r.deleted=0
  AND t.package_id=0 AND t.status=0 AND t.deleted=0 AND (t.expire_time IS NULL OR t.expire_time>NOW())
  AND NOT EXISTS (SELECT 1 FROM system_role_menu rm WHERE rm.role_id=r.id
                  AND rm.tenant_id=r.tenant_id AND rm.menu_id=@worker_auth_menu AND rm.deleted=0);
COMMIT;
-- 执行后按既有发布流程定向刷新菜单/权限缓存并重新登录，禁止 FLUSHDB/FLUSHALL。