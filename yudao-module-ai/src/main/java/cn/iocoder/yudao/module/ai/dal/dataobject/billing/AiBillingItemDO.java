package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 一次供应商生图调用对应一个计费子项。 */
@TableName("ai_billing_item")
@KeySequence("ai_billing_item_seq")
@Data
public class AiBillingItemDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long orderId;
    private Integer itemNo;
    private Integer points;
    /** 10 已预占，20 已结算，30 已释放 */
    private Integer status;
}