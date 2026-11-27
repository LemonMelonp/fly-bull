package cn.iocoder.yudao.module.clothing.controller.admin.launchnode;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.excel.core.util.ExcelUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.*;
import cn.iocoder.yudao.module.clothing.service.launchnode.ClothingLaunchNodeService;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import static cn.iocoder.yudao.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - 商品上新节点导入")
@RestController
@RequestMapping("/clothing/launch-node")
@Validated
public class ClothingLaunchNodeController {
    @Resource private ClothingLaunchNodeService launchNodeService;

    @GetMapping("/get-import-template")
    @Operation(summary = "获得商品上新节点导入模板")
    @PreAuthorize("@ss.hasPermission('clothing:launch-node:import-template')")
    @ApiAccessLog(operateType = EXPORT)
    public void importTemplate(HttpServletResponse response) throws IOException {
        List<ClothingLaunchNodeImportExcelVO> list = List.of(ClothingLaunchNodeImportExcelVO.builder()
                .styleNo("JJG64886").developmentSeason("2026秋冬").categoryName("毛绒外套")
                .visualLevel("重点款").mainPlatform("天猫")
                .listingTime(LocalDateTime.of(2026, 11, 30, 0, 0))
                .productDeadline(LocalDateTime.of(2026, 11, 21, 0, 0))
                .remark("支持直接导入业务原表；按导入日期及业务计划日期推算起止时间，缺失日期留空并提示").build());
        ExcelUtils.write(response, "商品上新节点导入模板.xls", "上新节点列表", ClothingLaunchNodeImportExcelVO.class, list);
    }

    @PostMapping("/preview")
    @Operation(summary = "预览商品上新节点导入（不保存、不发起流程）")
    @PreAuthorize("@ss.hasPermission('clothing:launch-node:import')")
    public CommonResult<ClothingLaunchNodePreviewRespVO> preview(@Valid ClothingLaunchNodeImportReqVO request) throws IOException {
        return success(launchNodeService.preview(SecurityFrameworkUtils.getLoginUserId(), read(request), request));
    }

    @PostMapping("/import")
    @Operation(summary = "导入商品上新节点")
    @PreAuthorize("@ss.hasPermission('clothing:launch-node:import')")
    public CommonResult<ClothingLaunchNodeImportRespVO> importExcel(@Valid ClothingLaunchNodeImportReqVO request) throws IOException {
        return success(launchNodeService.importLaunchNodeList(SecurityFrameworkUtils.getLoginUserId(), read(request), request));
    }

    private List<ClothingLaunchNodeImportExcelVO> read(ClothingLaunchNodeImportReqVO request) throws IOException {
        var file = request.getFile();
        if (file == null || file.isEmpty()) throw new ServiceException(400, "导入文件不能为空");
        if (file.getSize() > 100L * 1024 * 1024) throw new ServiceException(400, "导入文件不能超过 100MB");
        if (file.getOriginalFilename() == null || !file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT).matches(".*\\.xlsx?")) {
            throw new ServiceException(400, "请选择 xls 或 xlsx 文件");
        }
        try { return ClothingLaunchNodeExcelReader.read(file.getBytes(), request); }
        catch (IllegalArgumentException ex) { throw new ServiceException(400, ex.getMessage()); }
    }
}
