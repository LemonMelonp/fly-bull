package cn.iocoder.yudao.module.ai.controller.admin.image.vo;

import cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageSizes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 管理后台 - AI 生图（谷歌 Gemini）Request VO
 *
 * 与 {@link AiImageDrawReqVO} 的区别：支持传入多张参考图，实现图片编辑 / 图生图；
 * 同时输出尺寸使用官方推荐的 {@code aspectRatio} + {@code imageSize}，而非宽高像素。
 *
 * @author 芋道源码
 */
@Schema(description = "管理后台 - AI 生图 Request VO")
@Data
public class AiImageGenerateReqVO {

    @Schema(description = "可选提交幂等标识，同租户同用户不可复用为不同参数")
    @Size(max = 128, message = "提交幂等标识最大 128 字符")
    private String requestKey;

    @Schema(description = "关联业务款号，用于生成资产按款号查询")
    @Size(max = 128, message = "款号最大 128 字符")
    private String styleNo;

    @jakarta.validation.Valid
    @Schema(description = "工作台完成通知上下文；不传则保持旧接口行为")
    private AiImageNotificationContext notificationContext;

    @Schema(description = "模型编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "模型编号不能为空")
    private Long modelId;

    @Schema(description = "提示词", requiredMode = Schema.RequiredMode.REQUIRED, example = "把图片中的背景换成雪景")
    @NotEmpty(message = "提示词不能为空")
    @Size(max = 5000, message = "提示词最大 5000")
    private String prompt;

    // ========== 谷歌 Gemini 专属参数 ==========

    /**
     * 原图地址数组（待处理的主图），最多 {@link cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi#MAX_REFERENCE_IMAGES} 张；
     * 与参考图一起作为输入图片传给谷歌，区别仅在业务语义：原图是“要改的图”，参考图是“风格/素材参考”
     */
    @Schema(description = "原图地址数组，最多 14 张（与参考图合计不超过 14 张）", example = "[\"https://www.iocoder.cn/1.png\"]")
    @Size(max = 14, message = "原图最多 14 张")
    private List<String> originalImages;

    /**
     * 参考图地址数组，最多 {@link cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi#MAX_REFERENCE_IMAGES} 张；
     * 不传则为「文生图」，传了则为「图片编辑 / 图生图」
     */
    @Schema(description = "参考图地址数组，最多 14 张（与参考图合计不超过 14 张）", example = "[\"https://www.iocoder.cn/1.png\"]")
    @Size(max = 14, message = "参考图最多 14 张")
    private List<String> referenceImages;

    /**
     * 输出比例，取值参见 {@link GeminiImageSizes}；不传时默认 1:1
     */
    @Schema(description = "输出比例，例如 1:1、3:4、16:9", example = "3:4")
    private String aspectRatio;

    /**
     * 输出分辨率，支持 1K、2K、4K；不传时默认 2K
     */
    @Schema(description = "输出分辨率，支持 1K、2K、4K", example = "2K")
    private String imageSize;

    /**
     * 输出尺寸（可选），例如 1536x2048；填写后优先按它推导 aspectRatio + imageSize
     */
    @Schema(description = "输出尺寸，例如 1536x2048（填写后优先于 aspectRatio/imageSize）", example = "1536x2048")
    private String size;

    @Schema(description = "生成张数，默认 1", example = "1")
    @Min(value = 1, message = "生成张数最少 1")
    @Max(value = 8, message = "生成张数最多 8")
    private Integer numImages;

    /**
     * 绘制参数，用于扩展；例如 {"seed": "1"}
     */
    @Schema(description = "绘制参数")
    private Map<String, String> options;

}
