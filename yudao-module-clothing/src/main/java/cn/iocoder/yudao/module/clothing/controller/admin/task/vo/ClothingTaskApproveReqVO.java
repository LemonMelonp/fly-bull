package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ClothingTaskApproveReqVO {

    @NotNull(message = "业务任务编号不能为空")
    private Long businessId;
    @NotEmpty(message = "流程任务编号不能为空")
    private String taskId;
    @NotEmpty(message = "流程实例编号不能为空")
    private String processInstanceId;
    private String reason;
    private Map<String, Object> variables;
    /** 仅保存为退回时的只读历史，不写入业务变量或审核通过成果。 */
    private Map<String, Object> historyFormVariables;
    @jakarta.validation.constraints.Size(max = 3900, message = "审批意见内容过长")
    private String historyFormReason;
    private Map<String, List<Long>> nextAssignees;
    private List<String> attachments;

}
