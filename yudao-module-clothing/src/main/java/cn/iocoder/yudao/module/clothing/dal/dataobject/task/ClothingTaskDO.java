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
import java.util.List;
import java.util.Map;

@TableName(value = "clothing_task", autoResultMap = true)
@KeySequence("clothing_task_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingTaskDO extends TenantBaseDO {

    @TableId
    private Long id;

    /** 重新发起时的来源任务编号，原任务和流程保持不变。 */
    private Long sourceTaskId;
    private String developmentSeason;
    private String categoryName;
    private String visualLevel;
    private String styleNo;
    private String mainPlatform;
    private LocalDateTime listingTime;
    private LocalDateTime processStartTime;
    private LocalDateTime productDeadline;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> images;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extension;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> nodePlans;
    private Long deptId;
    private String businessStatus;
    private String processInstanceId;
    private String currentNodeKey;
    private String currentNodeName;
    private Boolean frozen;
    private String freezeReason;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<cn.iocoder.yudao.module.clothing.service.task.ClothingTaskTiming.FreezePeriod> freezePeriods;

}
