package cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.Map;

@Data
public class BpmTaskActionRunReqVO {

    @NotEmpty(message = "任务编号不能为空")
    private String taskId;
    @NotEmpty(message = "动作编码不能为空")
    private String actionKey;
    @NotEmpty(message = "幂等键不能为空")
    private String idempotencyKey;
    private Map<String, Object> formVariables;

}
