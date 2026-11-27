package cn.iocoder.yudao.module.clothing.dal.dataobject.launchnode;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;
import java.util.Map;

@TableName(value = "clothing_launch_node", autoResultMap = true)
@KeySequence("clothing_launch_node_seq")
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
public class ClothingLaunchNodeDO extends TenantBaseDO {

    @TableId
    private Long id;
    private String batchNo;
    private String styleNo;
    private String developmentSeason;
    private String categoryName;
    private String visualLevel;
    private String mainPlatform;
    private LocalDateTime listingTime;
    private LocalDateTime productDeadline;
    private Integer sourceRowNo;
    private String sourceStatus;
    private String importMessage;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extension;

}
