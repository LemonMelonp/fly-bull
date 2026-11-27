package cn.iocoder.yudao.module.ai.dal.mysql.image;

import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.Credential;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.Grant;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.IdentityView;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.TenantOption;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.ModelOption;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.*;
import java.util.List;

/** 平台全局机器授权表；安全检查须经独立 Reader 事务，禁用缓存本身不能消除 RR 旧快照。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface ImageWorkerAuthorizationMapper {
    @Select("SELECT worker_id, enabled, token_hash FROM ai_image_worker_identity WHERE worker_id=#{id}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Credential credential(String id);

    @Select("SELECT COUNT(*) FROM ai_image_worker_identity w JOIN ai_image_worker_grant g ON g.worker_id=w.worker_id "
            + "WHERE w.worker_id=#{worker} AND w.enabled=1 AND g.tenant_id=#{tenant} AND g.model_id=#{model}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    int authorized(@Param("worker") String worker, @Param("tenant") Long tenant, @Param("model") Long model);

    @Select("SELECT worker_id, enabled, (token_hash IS NOT NULL AND CHAR_LENGTH(token_hash)=64) AS has_credential "
            + "FROM ai_image_worker_identity ORDER BY worker_id")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<IdentityView> identities();

    @Select("SELECT tenant_id, model_id FROM ai_image_worker_grant WHERE worker_id=#{id} ORDER BY tenant_id,model_id")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<Grant> grants(String id);

    @Select("SELECT COUNT(*) FROM system_tenant WHERE id=#{id} AND package_id=0 AND deleted=0 AND status=0 "
            + "AND (expire_time IS NULL OR expire_time > NOW())")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    int systemTenant(Long id);

    @Select("SELECT id,name FROM system_tenant WHERE deleted=0 AND status=0 "
            + "AND (expire_time IS NULL OR expire_time > NOW()) ORDER BY id")
    List<TenantOption> tenants();

    @Select("SELECT id,name,model,platform FROM ai_model WHERE deleted=0 AND status=0 AND type IN (2, 4) ORDER BY id")
    List<ModelOption> models();

    /** 先争用唯一主键锁，避免并发编辑的授权集合交错。缺省 token 不覆盖摘要。 */
    @Insert("INSERT INTO ai_image_worker_identity(worker_id,enabled,token_hash) VALUES(#{worker},#{enabled},#{hash}) "
            + "ON DUPLICATE KEY UPDATE enabled=VALUES(enabled),token_hash=COALESCE(VALUES(token_hash),token_hash)")
    int save(@Param("worker") String worker, @Param("enabled") boolean enabled, @Param("hash") String hash);

        @Update("UPDATE ai_image_worker_identity SET enabled=#{enabled} WHERE worker_id=#{worker}")
        int setEnabled(@Param("worker") String worker, @Param("enabled") boolean enabled);

    @Delete("DELETE FROM ai_image_worker_grant WHERE worker_id=#{id}")
    int deleteGrants(String id);

    @Insert("INSERT INTO ai_image_worker_grant(worker_id,tenant_id,model_id) VALUES(#{worker},#{tenant},#{model})")
    int insertGrant(@Param("worker") String worker, @Param("tenant") Long tenant, @Param("model") Long model);
}