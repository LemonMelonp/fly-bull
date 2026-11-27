package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 全局 AI 生图尺寸价格配置。 */
@TableName("ai_billing_price")
@TenantIgnore
@KeySequence("ai_billing_price_seq")
@Data
public class AiBillingPriceDO extends BaseDO {
    @TableId
    private Long id;
    private String imageSize;
    private Integer points;
}