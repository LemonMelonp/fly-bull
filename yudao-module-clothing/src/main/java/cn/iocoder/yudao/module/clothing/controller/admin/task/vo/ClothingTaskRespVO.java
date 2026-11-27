package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

@Data
public class ClothingTaskRespVO {

    private Long id;

    /** 重新发起时的来源任务编号，原任务和流程保持不变。 */
    private Long sourceTaskId;

    /** 仅动态页面显式选择该列时填充；不代表流程审批状态。 */
    private cn.iocoder.yudao.module.ai.service.image.AiImageWorkflowStatus aiGenerationStatus;
    private String developmentSeason;
    private String categoryName;
    private String visualLevel;
    private String styleNo;
    private String mainPlatform;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime listingTime;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime processStartTime;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime productDeadline;
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime nodeDeadline;
    private String nodeDeadlineStatus;
    private String nodeDurationStatus;
    private String queriedNodeKey;
    private String nodeStatus;
    // 并行节点保留全部信息；旧单节点字段仅作为兼容摘要。
    private List<String> currentNodeKeys;
    private List<String> currentNodeNames;
    private LocalDateTime sampleDeliveryDeadline;
    private LocalDateTime confirmSampleDeadline;
    private List<String> images;
    private Map<String, Object> extension;
    private List<Map<String, Object>> nodePlans;
    private String businessStatus;
    private String deadlineStatus;
    private String durationStatus;
    private String processInstanceId;
    private String currentNodeKey;
    private String currentNodeName;
    private String todoTaskId;
    private Boolean canHandle;
    private Boolean canClaim;
    private cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.Info claim;
    private Long waitingClaimCount;
    private Long claimedCount;
    private Boolean canEdit;
    private Boolean canEditNodePlans;
    private Boolean canTerminate;
    private Boolean canRestart;
    private Boolean canFreeze;
    private Boolean frozen;
    private String freezeReason;
    private String creatorName;
    private LocalDateTime createTime;

}
