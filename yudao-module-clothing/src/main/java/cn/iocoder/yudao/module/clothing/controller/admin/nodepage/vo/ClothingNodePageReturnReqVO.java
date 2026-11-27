package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 返工不提交业务变量；表单内容仅用于只读历史。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingNodePageReturnReqVO extends ClothingNodePageHandleReqVO {
    @NotBlank(message = "退回或驳回原因不能为空")
    @Size(max = 1000, message = "原因不能超过1000字")
    private String reason;
    private String targetNodeKey;
    private java.util.Map<String, Object> historyFormVariables;
    @Size(max = 3900, message = "审批意见内容过长")
    private String historyFormReason;
}
