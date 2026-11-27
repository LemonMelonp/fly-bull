package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingTaskPageReqVO extends PageParam {

    /** true=仅当前节点分配给我的待办；false/null=原有可见范围。 */
    private Boolean onlyMine;
    private String developmentSeason;
    private String categoryName;
    private String visualLevel;
    private String styleNo;
    private String mainPlatform;
    private String processStatus;
    /** 按当前页面节点的最新办理轮次筛选，与整单流程状态独立。 */
    private String nodeStatus;
    private String claimStatus;
    private String deadlineStatus;
    private String durationStatus;
    private Long creatorId;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] nodeDeadline;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] listingTime;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] processStartTime;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] productDeadline;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] sampleDeliveryDeadline;
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] confirmSampleDeadline;

}
