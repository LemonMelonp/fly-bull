package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import lombok.Data;

/** 刻意不提供 fileId/url/tenantId/sourceType，文件只能由服务端取得。 */
@Data
public class ResourceSaveReqVO {
    /** 省略或null保留原分类，0清空分类，正数关联分类。 */
    private Long categoryId;
    private String galleryPurpose;
    private Long id;
    private String name;
    private String description;
    private String styleNo;
    private String color;
    /** 仅资源库使用：资源分类标识。 */
    private String category;
    private Long sourceAssetId;
}