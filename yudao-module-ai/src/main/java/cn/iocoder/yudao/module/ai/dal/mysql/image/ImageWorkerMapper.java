package cn.iocoder.yudao.module.ai.dal.mysql.image;

import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.*;
import java.util.List;
import java.util.Set;

/** 只有两个有限候选/定位查询跨租户；所有写操作均回到任务租户。 */
@Mapper
public interface ImageWorkerMapper {
    /** 精确三元组 EXISTS 位于 LIMIT 前；不能拆成 tenant IN 与 model IN。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
            + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 AND t.tenant_id=i.tenant_id "
            + "AND EXISTS (SELECT 1 FROM ai_image_worker_identity w JOIN ai_image_worker_grant g ON g.worker_id=w.worker_id "
            + "WHERE w.worker_id=#{worker} AND w.enabled=1 AND g.tenant_id=i.tenant_id AND g.model_id=t.model_id) "
            + "<choose><when test='database'>"
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.schemaVersion'))='INTEGER' "
            + "AND JSON_EXTRACT(t.route_snapshot, '$.schemaVersion')=2 "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.modelId'))='INTEGER' "
            + "AND JSON_EXTRACT(t.route_snapshot, '$.modelId')=t.model_id "
            + "AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.provider')) IN ('gemini','grok','runninghub','doubao') "
            + "AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.protocol')) IN ('gemini','xai','runninghub','ark') "
            + "</when><otherwise>AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.credentialRef')) IN "
            + "<foreach collection='references' item='reference' open='(' separator=',' close=')'>#{reference}</foreach> "
            + "</otherwise></choose>"
            + "AND (i.execution_status='WAITING' OR (i.execution_status IN ('CLAIMED','CALLING') AND i.lease_until &lt;= NOW())) "
            + "ORDER BY i.id LIMIT 100</script>")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<AiImageGenerationItemDO> authorizedCandidates(@Param("worker") String worker, @Param("database") boolean database,
            @Param("references") Set<String> references);

                /** 租约统一使用数据库会话时间，且每次读取真实时间，不复用事务查询缓存。 */
                @Select("SELECT NOW()")
                @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
                java.time.LocalDateTime databaseNow();

        @InterceptorIgnore(tenantLine = "true")
        @Select("SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
                        + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 "
                        + "AND i.execution_status IN ('CLAIMED','CALLING') AND i.lease_until <= NOW() ORDER BY i.id LIMIT 100")
        List<AiImageGenerationItemDO> expired();

    /** 超时未人工核查的 UNKNOWN 子项；只选长期无人处理的，避免和现场核查抢锁。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
            + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 AND t.tenant_id=i.tenant_id "
            + "AND i.execution_status='UNKNOWN' "
            + "AND i.update_time < TIMESTAMPADD(MINUTE, -#{minutes}, NOW()) ORDER BY i.id LIMIT 100")
    List<AiImageGenerationItemDO> unknownBefore(@Param("minutes") int minutes);
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
            + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 AND t.tenant_id=i.tenant_id "
            + "AND i.tenant_id IN <foreach collection='tenants' item='tenant' open='(' separator=',' close=')'>#{tenant}</foreach> "
            + "AND t.model_id IN <foreach collection='models' item='model' open='(' separator=',' close=')'>#{model}</foreach> "
            + "AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.credentialRef')) IN "
            + "<foreach collection='references' item='reference' open='(' separator=',' close=')'>#{reference}</foreach> AND "
            + "(i.execution_status='WAITING' OR (i.execution_status IN ('CLAIMED','CALLING') AND i.lease_until &lt;= NOW())) "
            + "ORDER BY i.id LIMIT 100</script>")
    List<AiImageGenerationItemDO> candidates(@Param("tenants") Set<Long> tenants,
            @Param("models") Set<Long> models, @Param("references") Set<String> references);

    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
            + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 AND t.tenant_id=i.tenant_id "
            + "AND i.tenant_id IN <foreach collection='tenants' item='tenant' open='(' separator=',' close=')'>#{tenant}</foreach> "
            + "AND t.model_id IN <foreach collection='models' item='model' open='(' separator=',' close=')'>#{model}</foreach> "
                        + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.schemaVersion'))='INTEGER' "
            + "AND JSON_EXTRACT(t.route_snapshot, '$.schemaVersion')=2 "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.modelId'))='INTEGER' "
            + "AND JSON_EXTRACT(t.route_snapshot, '$.modelId')=t.model_id "
                        + "AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.provider')) IS NOT NULL "
                        + "AND JSON_UNQUOTE(JSON_EXTRACT(t.route_snapshot, '$.protocol')) IS NOT NULL "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.apiKeyId'))='INTEGER' "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.model'))='STRING' "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.baseUrl'))='STRING' "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.modelRevision'))='STRING' "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.apiKeyRevision'))='STRING' "
            + "AND JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.connectionFingerprint'))='STRING' "
            + "AND (i.execution_status='WAITING' OR (i.execution_status IN ('CLAIMED','CALLING') AND i.lease_until &lt;= NOW())) "
            + "ORDER BY i.id LIMIT 100</script>")
    List<AiImageGenerationItemDO> databaseCandidates(@Param("tenants") Set<Long> tenants, @Param("models") Set<Long> models);

    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT i.* FROM ai_image_generation_item i JOIN ai_image_generation_task t ON t.id=i.task_id "
            + "WHERE t.executor_type='WORKER' AND t.deleted=0 AND i.deleted=0 AND t.tenant_id=i.tenant_id AND i.id=#{id}")
    AiImageGenerationItemDO locate(long id);

    @Select("SELECT * FROM ai_image_generation_item WHERE id=#{id} AND deleted=0 FOR UPDATE")
    AiImageGenerationItemDO lockItem(long id);

    @Select("SELECT * FROM ai_image_generation_task WHERE id=#{id} AND deleted=0 FOR UPDATE")
    AiImageGenerationTaskDO lockTask(long id);

    @Update("UPDATE ai_image_generation_item SET execution_status='CLAIMED',worker_id=#{worker},token_hash=#{hash},"
            + "attempt_no=attempt_no+1,lease_until=TIMESTAMPADD(SECOND,#{seconds},NOW()),heartbeat_time=NOW(),version=version+1 "
            + "WHERE id=#{id} AND version=#{version} AND deleted=0 AND execution_status='WAITING'")
    int claim(@Param("id") long id, @Param("version") int version, @Param("worker") String worker,
              @Param("hash") String hash, @Param("seconds") int seconds);
}