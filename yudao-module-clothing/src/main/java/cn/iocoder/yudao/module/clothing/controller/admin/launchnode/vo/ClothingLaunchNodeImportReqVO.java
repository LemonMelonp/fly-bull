package cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Schema(description = "管理后台 - 商品上新节点导入 Request VO")
@Data
@Builder
public class ClothingLaunchNodeImportReqVO {

    @Schema(description = "Excel 文件", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "Excel 文件不能为空")
    private MultipartFile file;

    @Schema(description = "是否按款号更新唯一匹配的本人未发起流程草稿，默认新增独立任务", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    @NotNull(message = "是否支持更新不能为空")
    private Boolean updateSupport;

    @Schema(description = "预览返回的导入基准日期，跨日后须重新预览")
    @org.springframework.format.annotation.DateTimeFormat(pattern = "yyyy-MM-dd")
    private java.time.LocalDate previewDate;

    @Schema(description = "已停用的旧客户端参数；开发年份季节按 Excel 每行读取", deprecated = true)
    private String defaultDevelopmentSeason;
    @Schema(description = "已停用的旧客户端参数；主推平台空值固定默认天猫唯品", deprecated = true)
    private String defaultMainPlatform;
    @Schema(description = "已停用的旧客户端参数；视觉等级空值固定默认常规款", deprecated = true)
    private String defaultVisualLevel;

}
