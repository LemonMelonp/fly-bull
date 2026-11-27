package cn.iocoder.yudao.module.bpm.dal.dataobject.task;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bpm_task_action_state")
@KeySequence("bpm_task_action_state_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmTaskActionStateDO extends TenantBaseDO {

    @TableId
    private Long id;
    private String taskId;
    private String actionKey;
    private String outputKey;
    private Long effectiveArtifactId;
    private Integer revision;

}
