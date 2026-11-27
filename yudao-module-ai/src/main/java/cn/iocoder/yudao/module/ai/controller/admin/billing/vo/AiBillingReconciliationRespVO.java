package cn.iocoder.yudao.module.ai.controller.admin.billing.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "AI 计费只读对账结果；差额为实际减预期，待处理差额为当前冻结减当前预占子项")
@Data
public class AiBillingReconciliationRespVO {
    private long openingAvailable;
    private long openingFrozen;
    private long grantedPoints;
    private long reservedPoints;
    private long settledPoints;
    private long releasedPoints;
    private long expectedAvailable;
    private long expectedFrozen;
    private long closingAvailable;
    private long closingFrozen;
    private long availableDifference;
    private long frozenDifference;
    private long currentAvailable;
    private long currentFrozen;
    private long pendingItemPoints;
    private long pendingDifference;
    @Schema(description = "截至结束时间的异常订单数（含孤立流水关联的订单；无订单编号的异常作为独立一项）；历史可变状态仅在更新时间早于结束时校验")
    private long missingOrderCount;
    @Schema(description = "区间异常流水条数；期末边界不连续额外计一项")
    private long brokenLedgerCount;
    private boolean balanced;
    private LocalDateTime beginTime;
    private LocalDateTime endTime;
}