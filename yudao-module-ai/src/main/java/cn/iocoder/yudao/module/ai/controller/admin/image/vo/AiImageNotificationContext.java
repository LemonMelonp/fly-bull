package cn.iocoder.yudao.module.ai.controller.admin.image.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

/** 仅用于本人生成完成提醒，不参与供应商参数，也不作为流程授权依据。 */
@Data
public class AiImageNotificationContext {
    @NotBlank @Size(max = 128)
    private String taskId;
    private Long businessId;
    @Size(max = 128) private String processInstanceId;
    @Size(max = 128) private String modelId;
    @Size(max = 128) private String pageCode;
    @Size(max = 128) private String field;
    @Size(max = 128) private String styleId;
    /** 上游分发款式；styleId 仍是工作台内部标识。缺省时不改变旧请求摘要。 */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @Size(max = 128) private String sourceStyleId;
    @Size(max = 100) private String styleName;
    @Size(max = 128) private String batchId;
    @Min(1) private Integer batchNo;
}
