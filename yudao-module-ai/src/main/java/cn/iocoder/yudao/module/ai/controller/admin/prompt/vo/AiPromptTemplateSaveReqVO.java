package cn.iocoder.yudao.module.ai.controller.admin.prompt.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class AiPromptTemplateSaveReqVO {
    private Long id;
    @Min(1)
    private Integer version;
    @NotBlank @Size(max = 100)
    private String name;
    @NotNull @Pattern(regexp = "IMAGE|VIDEO")
    private String type;
    @Size(max = 50)
    private String scene;
    @Size(max = 200)
    private String tags;
    @NotBlank @Size(max = 5000)
    private String content;
    @Size(max = 500)
    private String description;
    @NotNull @Pattern(regexp = "PRIVATE|SHARED")
    private String visibility;
    @NotNull @Min(0) @Max(1)
    private Integer status;
}
