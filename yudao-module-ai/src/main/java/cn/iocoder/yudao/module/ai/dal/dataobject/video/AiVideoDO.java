package cn.iocoder.yudao.module.ai.dal.dataobject.video;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_video")
public class AiVideoDO extends BaseDO {
    @TableId
    private Long id;
    private Long tenantId;
    private Long userId;
    private Long taskId;
    private Long modelId;
    private String model;
    private String platform;
    private String prompt;
    private String mediaAssets;
    private String mode;
    private Integer duration;
    private String aspectRatio;
    private String resolution;
    private String status;
    private String videoUrl;
    private String errorMessage;
    private Long billingOrderId;
    private LocalDateTime finishTime;
}