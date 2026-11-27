package cn.iocoder.yudao.module.clothing.dal.mysql.resource;

import cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourceImagePageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourceRespVO;
import org.apache.ibatis.annotations.*;
import java.util.List;

/** 固定四表联合查询，各分支显式约束租户及逻辑删除。 */
@Mapper
public interface ClothingResourceImageMapper {
    @SelectProvider(type = Sql.class, method = "count")
    long count(@Param("tenantId") Long tenantId, @Param("req") ResourceImagePageReqVO req);

    @SelectProvider(type = Sql.class, method = "page")
    List<ResourceRespVO> page(@Param("tenantId") Long tenantId, @Param("req") ResourceImagePageReqVO req,
                              @Param("offset") long offset);

    @SelectProvider(type = Sql.class, method = "references")
    long references(@Param("tenantId") Long tenantId, @Param("categoryId") Long categoryId);

    class Sql {
        private static String union() {
            return java.util.stream.Stream.of("material", "model", "scene", "prop").map(library ->
                "SELECT id,file_id,name,description,url,type,size,style_no,color,source_type,source_asset_id,create_time,category_id,'"
                + library + "' library," + (library.equals("model") ? "gallery_purpose" : "NULL")
                + " gallery_purpose," + (library.equals("prop") ? "category" : "NULL")
                + " category FROM clothing_" + library + " WHERE tenant_id=#{tenantId} AND deleted=0")
                .collect(java.util.stream.Collectors.joining(" UNION ALL "));
        }
        private static String filtered() {
            return " FROM (" + union() + ") images WHERE type LIKE 'image/%'"
                + " <if test='req.library != null'>AND library=#{req.library}</if>"
                + " <if test='req.categoryId != null and req.categoryId == 0'>AND category_id IS NULL</if>"
                + " <if test='req.categoryId != null and req.categoryId > 0'>AND category_id=#{req.categoryId}</if>"
                + " <if test='req.name != null'>AND name LIKE CONCAT('%',#{req.name},'%')</if>";
        }
        public static String count() { return "<script>SELECT COUNT(*)" + filtered() + "</script>"; }
        public static String page() {
            return "<script>SELECT *" + filtered()
                + " ORDER BY create_time DESC,library ASC,id DESC LIMIT #{req.pageSize} OFFSET #{offset}</script>";
        }
        public static String references() {
            return "SELECT COUNT(*) FROM (" + union() + ") images WHERE category_id=#{categoryId}";
        }
    }
}