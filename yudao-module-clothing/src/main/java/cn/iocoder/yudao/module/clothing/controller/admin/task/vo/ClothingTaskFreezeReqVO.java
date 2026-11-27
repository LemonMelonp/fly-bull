package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ClothingTaskFreezeReqVO {

    @NotNull(message = "任务编号不能为空")
    private Long id;
    private String reason;

}
