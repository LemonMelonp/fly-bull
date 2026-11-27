package cn.iocoder.yudao.module.bpm.dal.dataobject.task;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.*;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.util.List;
import java.util.Map;

/** 一次款式分发的不可变素材、授权和各待办独立成果。更新时必须锁定批次行。 */
@TableName(value = "bpm_style_assignment_batch", autoResultMap = true)
@KeySequence("bpm_style_assignment_batch_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmStyleAssignmentBatchDO extends TenantBaseDO {
    @TableId
    private Long id;
    private String processInstanceId;
    private String sourceTaskId;
    /** 触发本轮返工的审核待办；首次分发为空串，同一审核待办只能创建一轮。 */
    private String reworkSourceTaskId = "";
    private String targetNodeKey;
    private Long targetFormVersionId;
    private String resultField;
    private String materialField;
    private String status;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> stylesJson;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Long> assigneesJson;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, String> taskIdsJson;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> resultsJson;
}
