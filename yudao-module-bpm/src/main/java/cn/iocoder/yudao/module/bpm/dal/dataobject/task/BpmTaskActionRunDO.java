package cn.iocoder.yudao.module.bpm.dal.dataobject.task;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bpm_task_action_run")
@KeySequence("bpm_task_action_run_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmTaskActionRunDO extends TenantBaseDO {

    @TableId
    private Long id;
    private String processInstanceId;
    private String taskId;
    private String nodeKey;
    private Long formVersionId;
    private String actionKey;
    private String status;
    private String inputSnapshot;
    private String idempotencyKey;
    private Integer attemptCount;
    private String errorMessage;
    private LocalDateTime startedTime;
    private LocalDateTime finishedTime;

}
