package cn.iocoder.yudao.module.ai.dal.dataobject.image;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 一次供应商调用的计划；PLANNED 不代表实际尚未调用，禁止据此自动重发。 */
@Data
@TableName("ai_image_generation_item")
public class AiImageGenerationItemDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long taskId;
    /** 当前生成子项对应的业务款号；一个生成任务可包含多个款号。 */
    private String styleNo;
    private Integer groupNo;
    private Integer generationNo;
    private Integer itemNo;
    private String inputImages;
    private String executionStatus;
    private String billingStatus;
    private Integer attemptNo;
    private Integer version;
    private String workerId;
    private String tokenHash;
    private java.time.LocalDateTime leaseUntil;
    private java.time.LocalDateTime heartbeatTime;
    private java.time.LocalDateTime callingTime;
    private String errorCode;
    private String reviewNote;
    private String completionHash;
}