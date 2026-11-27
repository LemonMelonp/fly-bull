package cn.iocoder.yudao.module.system.dal.dataobject.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.LocalDateTime;

/** 钉钉部门到本地部门的显式映射。 */
@TableName("system_dingtalk_dept_bind")
@Data
@EqualsAndHashCode(callSuper = true)
public class DingtalkDeptBindDO extends TenantBaseDO {
    @TableId
    private Long id;
    private String corpId;
    private Long deptId;
    private Long dingtalkDeptId;
    private LocalDateTime lastSyncTime;
}