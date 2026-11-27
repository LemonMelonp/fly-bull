package cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo;

import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 应用由服务端租户默认配置确定，旧参数只用于兼容校验。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DingtalkMessageTestReqVO extends DingtalkMessageSendReqDTO {
    private Long clientId;
    private String corpId;
}