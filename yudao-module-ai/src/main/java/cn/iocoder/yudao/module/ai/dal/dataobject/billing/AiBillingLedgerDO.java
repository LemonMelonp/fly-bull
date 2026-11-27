package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** AI 点数流水，所有赠送、预占、消费、释放均可追溯。 */
@TableName("ai_billing_ledger")
@KeySequence("ai_billing_ledger_seq")
@Data
public class AiBillingLedgerDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long accountId;
    private Long orderId;
    private Long itemId;
    /** 10 赠送，20 预占，30 结算，40 释放 */
    private Integer type;
    private Integer points;
    private Integer availableBefore;
    private Integer availableAfter;
    private Integer frozenBefore;
    private Integer frozenAfter;
    private String remark;
}