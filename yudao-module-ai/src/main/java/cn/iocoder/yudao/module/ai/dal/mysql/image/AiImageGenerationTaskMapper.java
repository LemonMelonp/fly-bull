package cn.iocoder.yudao.module.ai.dal.mysql.image;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AiImageGenerationTaskMapper extends BaseMapperX<AiImageGenerationTaskDO> {
        /** 业务锁之后当前读，包含软删和所有历史办理人，不能漏掉未确认的生成。 */
        @Select("SELECT * FROM ai_image_generation_task WHERE tenant_id = #{tenantId} AND workflow_task_id = #{taskId} ORDER BY id FOR UPDATE")
        @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
        java.util.List<AiImageGenerationTaskDO> lockWorkflowTasks(@Param("tenantId") Long tenantId, @Param("taskId") String taskId);

    // 仅内部已授权的当前办理任务使用。显式租户条件与逻辑删除条件，索引避免扫描全历史。
    @Select({"<script>SELECT * FROM ai_image_generation_task WHERE tenant_id = #{tenantId}",
            "AND image_id IS NOT NULL AND deleted = 0 AND workflow_task_id IN",
            "<foreach collection='taskIds' item='taskId' open='(' separator=',' close=')'>#{taskId}</foreach>",
            "</script>"})
    java.util.List<AiImageGenerationTaskDO> selectWorkflowTasks(@Param("tenantId") Long tenantId,
            @Param("taskIds") java.util.List<String> taskIds);

    // 自定义 SQL 不过滤逻辑删除：删除后仍不得重用同一提交身份；显式绑定租户和用户。
    @Select("SELECT * FROM ai_image_generation_task WHERE tenant_id = #{tenantId} "
            + "AND user_id = #{userId} AND request_key = #{requestKey}")
    AiImageGenerationTaskDO selectIdentity(@Param("tenantId") Long tenantId,
            @Param("userId") Long userId, @Param("requestKey") String requestKey);

    // 仅内部扫描跨租户；实际发送在所属租户内再锁定、校验。ai_image 本身不含 tenant_id。
    @com.baomidou.mybatisplus.annotation.InterceptorIgnore(tenantLine = "true")
    @Select("SELECT t.* FROM ai_image_generation_task t JOIN ai_image i ON i.id = t.image_id "
            + "AND i.user_id = t.user_id WHERE t.notification_status = 'PENDING' "
            + "AND t.deleted = 0 AND i.deleted = 0 AND i.status IN (20,30) "
            + "AND t.id > #{afterId} ORDER BY t.id LIMIT 100")
    java.util.List<AiImageGenerationTaskDO> notificationCandidates(@Param("afterId") long afterId);

    @Select("SELECT * FROM ai_image_generation_task WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    @org.apache.ibatis.annotations.Options(useCache = false,
            flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AiImageGenerationTaskDO lockForNotification(@Param("id") Long id);
}
