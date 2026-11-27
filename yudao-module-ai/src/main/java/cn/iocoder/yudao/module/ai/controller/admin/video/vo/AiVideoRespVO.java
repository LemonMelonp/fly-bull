package cn.iocoder.yudao.module.ai.controller.admin.video.vo;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AiVideoRespVO {
    private Long id;
    private Long taskId;
    private Long modelId;
    private String model;
    private String platform;
    private String prompt;
    private String mode;
    private Integer duration;
    private String aspectRatio;
    private String resolution;
    private String status;
    private String videoUrl;
    private String errorMessage;
    private Long billingOrderId;
    private LocalDateTime finishTime;
    private LocalDateTime createTime;
}