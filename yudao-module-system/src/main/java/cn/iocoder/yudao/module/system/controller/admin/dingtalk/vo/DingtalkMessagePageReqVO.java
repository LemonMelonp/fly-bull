package cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class DingtalkMessagePageReqVO extends PageParam {
    private Long userId;
    private Long clientId;
    private Integer status;
    private String businessKey;
}