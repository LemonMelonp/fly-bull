package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

@Schema(description = "管理后台 - 商品上新任务保存 Request VO")
@Data
public class ClothingTaskSaveReqVO {

    private Long id;

    /** 重新发起时的来源任务编号，原任务和流程保持不变。 */
    private Long sourceTaskId;
    @NotBlank(message = "开发年份季节不能为空")
    private String developmentSeason;
    @NotBlank(message = "品类不能为空")
    private String categoryName;
    @NotBlank(message = "视觉重要层级不能为空")
    private String visualLevel;
    @NotBlank(message = "款号不能为空")
    private String styleNo;
    @NotBlank(message = "主推平台不能为空")
    private String mainPlatform;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    @JsonDeserialize(using = LocalDateTimeDeserializer.class)
    private LocalDateTime listingTime;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    @JsonDeserialize(using = LocalDateTimeDeserializer.class)
    private LocalDateTime processStartTime;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    @JsonDeserialize(using = LocalDateTimeDeserializer.class)
    private LocalDateTime productDeadline;
    private List<String> images;
    private Map<String, Object> extension;
    private List<Map<String, Object>> nodePlans;
    private Boolean submit;
    private Map<String, List<Long>> startUserSelectAssignees;

}
