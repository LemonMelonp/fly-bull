package cn.iocoder.yudao.module.ai.service.image;

import lombok.Data;

/** 仅返回计数与状态；不携带提示词、URL、供应商错误。完成不等于已审核或已推进流程。 */
@Data
public class AiImageWorkflowStatus {
    private String status;
    private int batchCount;
    private int activeCount;
    private int successCount;
    private int plannedCount;

    public static AiImageWorkflowStatus of(String status) {
        return new AiImageWorkflowStatus().setStatus(status);
    }
}
