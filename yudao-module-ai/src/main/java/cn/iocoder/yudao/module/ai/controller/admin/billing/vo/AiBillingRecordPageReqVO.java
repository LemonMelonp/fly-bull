package cn.iocoder.yudao.module.ai.controller.admin.billing.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - AI 计费记录查询参数；时间范围为左闭右开")
@Data
@EqualsAndHashCode(callSuper = true)
public class AiBillingRecordPageReqVO extends PageParam {

    @NotNull(message = "租户编号不能为空")
    private Long tenantId;
    @Schema(description = "订单状态，仅订单分页使用")
    private Integer status;
    @Schema(description = "流水类型，仅流水分页使用：10发放、20预占、30结算、40释放")
    private Integer type;
    private Long imageId;
    private Long orderId;
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}