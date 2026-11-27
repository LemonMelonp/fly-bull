package cn.iocoder.yudao.module.system.dal.dataobject.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.LocalDateTime;

/** 通讯录映射，不参与社交登录。 */
@TableName("system_dingtalk_user_bind")
@Data
@EqualsAndHashCode(callSuper = true)
public class DingtalkUserBindDO extends TenantBaseDO {
    @TableId
    private Long id;
    private String corpId;
    private Long userId;
    private String dingtalkUserid;
    private String unionId;
    /** 钉钉全部部门编号，JSON 数组字符串。 */
    private String deptIds;
    private LocalDateTime lastSyncTime;
}