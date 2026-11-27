package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 一次 AI 图片或视频计费订单。 */
@TableName("ai_billing_order")
@KeySequence("ai_billing_order_seq")
@Data
public class AiBillingOrderDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long userId;
    private Long imageId;
    private Long videoId;
    /** IMAGE / VIDEO。 */
    private String resourceType;
    private Long modelId;
    private String imageSize;
    private String aspectRatio;
    private Integer plannedCount;
    private Integer reservedPoints;
    private Integer settledPoints;
    /** 10 预占中，20 部分成功，30 已完成，40 已释放 */
    private Integer status;
}