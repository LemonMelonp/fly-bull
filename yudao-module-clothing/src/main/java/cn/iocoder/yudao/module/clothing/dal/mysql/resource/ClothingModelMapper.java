package cn.iocoder.yudao.module.clothing.dal.mysql.resource;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingModelDO;
import org.apache.ibatis.annotations.Mapper;
@Mapper
public interface ClothingModelMapper extends BaseMapperX<ClothingModelDO> {
    // 与图片分页使用相同的筛选语义；显式租户条件之外仍保留框架租户拦截器。
    String FILTER = " FROM clothing_model WHERE tenant_id = #{tenantId} AND deleted = 0"
	    + " AND gallery_purpose = #{req.galleryPurpose} AND style_no IS NOT NULL AND style_no != ''"
	    + "<if test='req.styleNo != null'> AND style_no = #{req.styleNo}</if>"
	    + "<if test='req.name != null and req.name != &quot;&quot;'> AND name LIKE CONCAT('%', #{req.name}, '%')</if>"
	    + "<if test='req.type != null and req.type != &quot;&quot;'> AND type LIKE CONCAT(#{req.type}, '%')</if>"
	    + "<if test='req.createTime != null and req.createTime.length > 0 and req.createTime[0] != null'> AND create_time &gt;= #{req.createTime[0]}</if>"
	    + "<if test='req.createTime != null and req.createTime.length > 1 and req.createTime[1] != null'> AND create_time &lt;= #{req.createTime[1]}</if>";

    @org.apache.ibatis.annotations.Select("<script>SELECT COUNT(DISTINCT style_no)" + FILTER + "</script>")
    long countStyleGroups(@org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
	    @org.apache.ibatis.annotations.Param("req") cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourcePageReqVO req);

    @org.apache.ibatis.annotations.Select("<script>SELECT style_no, COUNT(*) AS image_count" + FILTER
	    + " GROUP BY style_no ORDER BY style_no LIMIT #{limit} OFFSET #{offset}</script>")
    java.util.List<cn.iocoder.yudao.module.clothing.controller.admin.resource.ModelStyleGroupRespVO> selectStyleGroups(
	    @org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
	    @org.apache.ibatis.annotations.Param("req") cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourcePageReqVO req,
	    @org.apache.ibatis.annotations.Param("offset") long offset,
	    @org.apache.ibatis.annotations.Param("limit") int limit);
}