package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 直接办理只接收任务身份，不接收表单变量、意见或自选审批人。 */
@Data
public class ClothingNodePageHandleReqVO {
    @NotNull(message = "业务任务编号不能为空")
    private Long businessId;
    @NotBlank(message = "流程任务编号不能为空")
    private String taskId;
    @NotBlank(message = "流程实例编号不能为空")
    private String processInstanceId;
}
