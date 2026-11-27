package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import lombok.Data;

@Data
public class ResourceImagePageReqVO extends PageParam {
    private String library;
    private Long categoryId;
    private String name;
}