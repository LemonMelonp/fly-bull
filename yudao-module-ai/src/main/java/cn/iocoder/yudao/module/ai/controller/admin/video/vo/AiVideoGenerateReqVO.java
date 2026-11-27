package cn.iocoder.yudao.module.ai.controller.admin.video.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class AiVideoGenerateReqVO {
    @NotNull(message = "模型编号不能为空")
    private Long modelId;
    @NotBlank(message = "提示词不能为空")
    @Size(max = 2000, message = "提示词最大 2000 字符")
    private String prompt;
    @Size(max = 128, message = "提交幂等标识最大 128 字符")
    private String requestKey;
    private List<String> imageUrls;
    private List<String> videoUrls;
    private String mode = "reference";
    private Integer duration = 5;
    private String aspectRatio = "16:9";
    private String resolution = "720p";
}