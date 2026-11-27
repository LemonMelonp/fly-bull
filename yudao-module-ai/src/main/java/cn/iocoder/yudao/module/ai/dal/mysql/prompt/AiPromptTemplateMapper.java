package cn.iocoder.yudao.module.ai.dal.mysql.prompt;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.AiPromptTemplatePageReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.AiPromptTemplateRespVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.prompt.AiPromptTemplateDO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface AiPromptTemplateMapper extends BaseMapperX<AiPromptTemplateDO> {
    // 参数全部绑定；联表也显式限定租户，不能仅靠主表的租户拦截器。
    @Select("""
        <script>
        SELECT t.*, COALESCE(u.favorite, 0) AS favorite, u.last_used_time
        FROM ai_prompt_template t
        LEFT JOIN ai_prompt_usage u ON u.template_id=t.id AND u.user_id=#{userId}
          AND u.tenant_id=#{tenantId} AND u.deleted=0
        WHERE t.deleted=0 AND t.tenant_id=#{tenantId}
          AND (t.visibility='SHARED' OR t.owner_id=#{userId})
        <if test="!req.management">AND t.status=0</if>
        <if test="req.management and req.status != null">AND t.status=#{req.status}</if>
        <if test="req.type != null and req.type != ''">AND t.type=#{req.type}</if>
        <if test="req.scene != null and req.scene != ''">AND t.scene=#{req.scene}</if>
        <if test="req.keyword != null and req.keyword != ''">
          AND (t.name LIKE CONCAT('%', #{req.keyword}, '%')
            OR t.content LIKE CONCAT('%', #{req.keyword}, '%')
            OR t.tags LIKE CONCAT('%', #{req.keyword}, '%'))
        </if>
        <if test="req.tab == 'MINE'">AND t.owner_id=#{userId}</if>
        <if test="req.tab == 'SHARED'">AND t.visibility='SHARED'</if>
        <if test="req.tab == 'FAVORITE'">AND u.favorite=1</if>
        <if test="req.tab == 'RECENT'">AND u.last_used_time IS NOT NULL</if>
        <choose>
          <when test="req.tab == 'RECENT'">ORDER BY u.last_used_time DESC, t.id DESC</when>
          <otherwise>ORDER BY t.update_time DESC, t.id DESC</otherwise>
        </choose>
        </script>
        """)
    List<AiPromptTemplateRespVO> selectAccessiblePage(Page<AiPromptTemplateRespVO> page,
            @Param("req") AiPromptTemplatePageReqVO req, @Param("userId") Long userId,
            @Param("tenantId") Long tenantId);

    @Insert("""
        INSERT INTO ai_prompt_usage (tenant_id, user_id, template_id, favorite)
        VALUES (#{tenantId}, #{userId}, #{id}, #{favorite})
        ON DUPLICATE KEY UPDATE favorite=#{favorite}, update_time=CURRENT_TIMESTAMP
        """)
    void saveFavorite(@Param("tenantId") Long tenantId, @Param("userId") Long userId,
                      @Param("id") Long id, @Param("favorite") boolean favorite);

    @Insert("""
        INSERT INTO ai_prompt_usage (tenant_id, user_id, template_id, last_used_time)
        VALUES (#{tenantId}, #{userId}, #{id}, CURRENT_TIMESTAMP(3))
        ON DUPLICATE KEY UPDATE last_used_time=CURRENT_TIMESTAMP(3), update_time=CURRENT_TIMESTAMP
        """)
    void recordUsage(@Param("tenantId") Long tenantId, @Param("userId") Long userId,
                     @Param("id") Long id);
}
