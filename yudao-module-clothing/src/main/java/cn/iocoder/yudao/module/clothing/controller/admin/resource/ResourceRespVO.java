package cn.iocoder.yudao.module.clothing.controller.admin.resource;
import lombok.Data;
import java.time.LocalDateTime;
@Data
public class ResourceRespVO {
    private String library;
    private Long categoryId;
    private String galleryPurpose;
    private Long id;
    private Long fileId;
    private String name;
    private String description;
    private String url;
    private String type;
    private Long size;
    private String styleNo;
    private String color;
    /** 仅资源库使用：资源分类。 */
    private String category;
    private LocalDateTime createTime;
    private String sourceType;
    private Long sourceAssetId;
}