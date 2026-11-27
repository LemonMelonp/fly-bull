package cn.iocoder.yudao.module.ai.controller.admin.billing;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingRecordPageReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingReconciliationRespVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingLedgerDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingOrderDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingPriceDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingVideoPriceDO;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingQueryService;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.system.controller.admin.tenant.vo.tenant.TenantPageReqVO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - AI 点数计费")
@RestController
@RequestMapping("/ai/billing")
@Validated
public class AiBillingController {

    @Resource
    private AiBillingService billingService;

    @Resource
    private AiBillingQueryService billingQueryService;

    @Resource
    private TenantService tenantService;

    @GetMapping("/tenant-options")
    @Operation(summary = "查询计费租户选项（含停用租户）")
    @PreAuthorize("@ss.hasPermission('system:tenant:query')")
    public CommonResult<List<TenantOptionRespVO>> getTenantOptions() {
        TenantPageReqVO reqVO = new TenantPageReqVO();
        reqVO.setPageSize(PageParam.PAGE_SIZE_NONE);
        return success(tenantService.getTenantPage(reqVO).getList().stream().map(tenant -> {
            TenantOptionRespVO option = new TenantOptionRespVO();
            option.setId(tenant.getId());
            option.setName(tenant.getName());
            return option;
        }).toList());
    }

    @GetMapping("/order-page")
    @Operation(summary = "分页查询指定租户计费订单")
    @PreAuthorize("@ss.hasPermission('ai:billing:order-query')")
    public CommonResult<PageResult<AiBillingOrderDO>> getOrderPage(@Valid AiBillingRecordPageReqVO reqVO) {
        return success(billingQueryService.getOrderPage(reqVO));
    }

    @GetMapping("/ledger-page")
    @Operation(summary = "分页查询指定租户计费流水")
    @PreAuthorize("@ss.hasPermission('ai:billing:ledger-query')")
    public CommonResult<PageResult<AiBillingLedgerDO>> getLedgerPage(@Valid AiBillingRecordPageReqVO reqVO) {
        return success(billingQueryService.getLedgerPage(reqVO));
    }

    @GetMapping("/reconciliation")
    @Operation(summary = "指定租户计费对账", description = "默认本月初至当前时间，左闭右开，最长366天。"
            + "忽略记录筛选条件，对整个租户对账；跨租户还需system:tenant:query权限。"
            + "历史订单、子项、截至结束时间流水各最多20000条，超限拒绝而非截断。"
            + "子项更新时间不早于结束时间时，不以当前状态推断历史状态，只检查已有终态流水的重复及金额。"
            + "当前余额和待处理子项始终取本次快照，不代表历史期末余额；不修复或生成流水。")
    @PreAuthorize("@ss.hasPermission('ai:billing:reconcile')")
    public CommonResult<AiBillingReconciliationRespVO> reconcile(@Valid AiBillingRecordPageReqVO reqVO) {
        return success(billingQueryService.reconcile(reqVO));
    }

    @GetMapping("/account")
    @Operation(summary = "查询当前租户 AI 点数账户")
    public CommonResult<AiBillingAccountDO> getAccount() {
        return success(billingService.getCurrentAccount());
    }

    @GetMapping("/accounts")
    @Operation(summary = "批量查询租户 AI 点数账户")
    @PreAuthorize("@ss.hasAnyPermissions('ai:billing:query', 'system:tenant:query')")
    public CommonResult<Map<Long, AiBillingAccountDO>> getAccounts(@RequestParam("tenantIds") String tenantIds) {
        List<Long> ids = java.util.Arrays.stream(tenantIds.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).map(Long::valueOf).toList();
        return success(billingService.getAccounts(ids));
    }

    @GetMapping("/quote")
    @Operation(summary = "查询生图单价")
    public CommonResult<Integer> getQuote(@RequestParam(required = false, defaultValue = "2K") String imageSize) {
        return success(billingService.getUnitPrice(imageSize));
    }

    @GetMapping("/prices")
    @Operation(summary = "查询 AI 生图价格配置")
    @PreAuthorize("@ss.hasPermission('ai:billing:price-query')")
    public CommonResult<List<AiBillingPriceDO>> getPrices() {
        return success(billingService.getPrices());
    }

    @PutMapping("/price")
    @Operation(summary = "修改 AI 生图价格配置")
    @PreAuthorize("@ss.hasPermission('ai:billing:price-update')")
    public CommonResult<Boolean> updatePrice(@Valid @RequestBody PriceReqVO reqVO) {
        billingService.updatePrice(reqVO.getImageSize(), reqVO.getPoints());
        return success(true);
    }

    @GetMapping("/video-prices")
    @Operation(summary = "查询 AI 视频价格配置")
    @PreAuthorize("@ss.hasPermission('ai:billing:video-price-query')")
    public CommonResult<List<AiBillingVideoPriceDO>> getVideoPrices() {
        return success(billingService.getVideoPrices());
    }

    @GetMapping("/video-quote")
    @Operation(summary = "查询 AI 视频价格")
    public CommonResult<Integer> getVideoQuote(@RequestParam String model, @RequestParam String mode,
                                                @RequestParam String resolution, @RequestParam String aspectRatio,
                                                @RequestParam int duration) {
        return success(billingService.getVideoUnitPrice(model, mode, resolution, aspectRatio, duration));
    }

    @PutMapping("/video-price")
    @Operation(summary = "修改 AI 视频价格配置")
    @PreAuthorize("@ss.hasPermission('ai:billing:video-price-update')")
    public CommonResult<Boolean> updateVideoPrice(@Valid @RequestBody VideoPriceReqVO reqVO) {
        billingService.updateVideoPrice(reqVO.getId(), reqVO.getPoints(), reqVO.getEnabled());
        return success(true);
    }

    @PostMapping("/grant")
    @Operation(summary = "管理员给租户发放 AI 点数")
    @PreAuthorize("@ss.hasPermission('ai:billing:grant')")
    public CommonResult<Boolean> grant(@Valid @RequestBody GrantReqVO reqVO) {
        billingService.grantPoints(reqVO.getTenantId(), reqVO.getPoints(), reqVO.getRemark());
        return success(true);
    }

    @Data
    public static class TenantOptionRespVO {
        private Long id;
        private String name;
    }

    @Data
    public static class GrantReqVO {
        @NotNull(message = "租户编号不能为空")
        private Long tenantId;
        @Min(value = 1, message = "发放点数必须大于 0")
        private int points;
        private String remark;
    }

    @Data
    public static class PriceReqVO {
        @NotNull(message = "图片尺寸不能为空")
        private String imageSize;
        @Min(value = 1, message = "价格点数必须大于 0")
        private int points;
    }

    @Data
    public static class VideoPriceReqVO {
        @NotNull(message = "视频价格编号不能为空")
        private Long id;
        @Min(value = 1, message = "价格点数必须大于 0")
        private int points;
        @NotNull(message = "启用状态不能为空")
        private Boolean enabled;
    }
}