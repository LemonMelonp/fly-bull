package cn.iocoder.yudao.module.clothing.controller.admin.history.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class ClothingHistoryImageDownloadReqVO {
    @NotBlank(message = "款号不能为空")
    private String styleNo;
    @jakarta.validation.constraints.Pattern(regexp = "ALL|APPROVED_RETOUCH")
    private String mode = "ALL";

    @Valid
    @NotEmpty(message = "请选择要下载的图片")
    private List<Item> items;

    @Data
    public static class Item {
        private Long id;
        private String nodeKey;
        private String imageType;
        @NotBlank(message = "图片地址不能为空")
        private String url;
    }
}