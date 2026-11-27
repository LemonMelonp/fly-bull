package cn.iocoder.yudao.module.ai.controller.admin.prompt.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class AiPromptTemplatePageReqVO extends PageParam {
    @Size(max = 100)
    private String keyword;
    @Pattern(regexp = "IMAGE|VIDEO")
    private String type;
    @Size(max = 50)
    private String scene;
    @NotNull @Pattern(regexp = "ALL|RECENT|FAVORITE|MINE|SHARED")
    private String tab = "ALL";
    /** 管理视图可见停用模板，仍不能查看其他人的私有模板。 */
    private boolean management;
    @Min(0) @Max(1)
    private Integer status;
}
