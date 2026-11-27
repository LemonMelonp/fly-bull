package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDateTime;

@Data
public class ResourcePageReqVO extends PageParam {
    /** 0查询未分类，正数查询指定分类，null不筛选。 */
    private Long categoryId;
    private String galleryPurpose;
    private String name;
    private String styleNo;
    private String color;
    /** 仅资源库使用：资源分类，为空时不过滤。 */
    private String category;
    private String type;
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime[] createTime;
}