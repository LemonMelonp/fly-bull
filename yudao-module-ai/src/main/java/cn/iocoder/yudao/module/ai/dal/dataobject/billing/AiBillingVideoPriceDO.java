package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 全局 AI 视频价格配置；价格快照写入订单后，后续改价不影响历史订单。 */
@TableName("ai_billing_video_price")
@TenantIgnore
@KeySequence("ai_billing_video_price_seq")
@Data
public class AiBillingVideoPriceDO extends BaseDO {
    @TableId
    private Long id;
    private String model;
    private String mode;
    private String resolution;
    private String aspectRatio;
    private Integer duration;
    private Integer points;
    private Boolean enabled;
}