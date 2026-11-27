package cn.iocoder.yudao.module.ai.dal.dataobject.image;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 持久化提交身份；第一阶段仅由旧异步执行器负责。 */
@Data
@TableName("ai_image_generation_task")
public class AiImageGenerationTaskDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long userId;
    private Long imageId;
    private Long videoId;
    private String taskType;
    private Long billingOrderId;
    private String requestKey;
    private String requestHash;
    private String executorType;
    private Long modelId;
    /** 只保存参数，不保存模型密钥。 */
    private String requestSnapshot;
    private String routeSnapshot;
    private String status;
    /** NONE 兼容历史任务；PENDING 待通知；SENT 已发送。 */
    private String notificationStatus;
    /** 实际办理任务 ID；只作索引关联，使用时仍需校验租户、处理人和表单字段。 */
    private String workflowTaskId;
    private Integer plannedCount;
    private Integer version;
    private LocalDateTime finishTime;
}