package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import lombok.Data;

/** 分类读写契约；status：0启用，1停用。 */
@Data
public class ResourceCategoryVO {
    private Long id;
    private String library;
    private String name;
    private Integer sort;
    private Integer status;
}