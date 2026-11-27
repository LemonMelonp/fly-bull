package cn.iocoder.yudao.module.clothing.dal.dataobject.task;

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

@TableName(value = "clothing_task_node_record", autoResultMap = true)
@KeySequence("clothing_task_node_record_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingTaskNodeRecordDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long businessId;
    private String processInstanceId;
    private String taskId;
    private String nodeKey;
    private String nodeName;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> formVariables;
    private Long operatorId;
    private LocalDateTime operateTime;
    private String reason;
    private String status;

}
