package cn.iocoder.yudao.module.clothing.controller.admin.history.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingHistoryImagePageReqVO extends PageParam {
    @NotBlank(message = "款号不能为空")
    private String styleNo;
    private String keyword;
    @jakarta.validation.constraints.Pattern(regexp = "ALL|APPROVED_RETOUCH")
    private String mode = "ALL";
}
