package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import lombok.Data;

/** 款号文件夹；数量来自数据库完整匹配集，不读取图片后分组。 */
@Data
public class ModelStyleGroupRespVO {
    private String styleNo;
    private Long imageCount;
}