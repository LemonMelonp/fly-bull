package cn.iocoder.yudao.module.bpm.dal.dataobject.task;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.Map;

@TableName(value = "bpm_task_node_snapshot", autoResultMap = true)
@KeySequence("bpm_task_node_snapshot_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmTaskNodeSnapshotDO extends TenantBaseDO {

    /** 服务端记录的多实例审核轮次，不属于业务表单数据或按钮输出。 */
    public static final String APPROVAL_ROUND_REF = "_approvalRound";

    @TableId
    private Long id;
    private String processInstanceId;
    private String taskId;
    private String nodeKey;
    private Long formVersionId;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> formDataJson;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> outputRefsJson;
    private LocalDateTime completedTime;

}
