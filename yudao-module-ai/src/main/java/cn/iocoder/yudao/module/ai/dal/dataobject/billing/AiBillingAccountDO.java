package cn.iocoder.yudao.module.ai.dal.dataobject.billing;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** AI 点数账户。与人民币钱包、会员积分完全分离。 */
@TableName("ai_billing_account")
@KeySequence("ai_billing_account_seq")
@Data
public class AiBillingAccountDO extends TenantBaseDO {

    @TableId
    private Long id;

    /** 可用点数 */
    private Integer availablePoints;

    /** 预占点数 */
    private Integer frozenPoints;
}