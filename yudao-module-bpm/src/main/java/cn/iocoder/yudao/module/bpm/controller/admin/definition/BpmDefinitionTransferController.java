package cn.iocoder.yudao.module.bpm.controller.admin.definition;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionPackageVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionImportResultVO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmDefinitionTransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@Tag(name = "管理后台 - 流程定义迁移")
@RestController
@RequestMapping("/bpm/definition-transfer")
public class BpmDefinitionTransferController {
    @Resource private BpmDefinitionTransferService transferService;

    @GetMapping("/form/export")
    @Operation(summary = "导出指定表单版本及依赖快照")
    @PreAuthorize("@ss.hasPermission('bpm:form:export')")
    public CommonResult<BpmDefinitionPackageVO> exportForm(@RequestParam Long id,
            @RequestParam(required = false) Long versionId) {
        return success(transferService.exportForm(id, versionId));
    }

    @PostMapping("/form/import")
    @Operation(summary = "将表单配置包导入为新草稿")
    @PreAuthorize("@ss.hasPermission('bpm:form:import')")
    public CommonResult<BpmDefinitionImportResultVO> importForm(@RequestBody BpmDefinitionPackageVO data) {
        return success(transferService.importPackage(data, BpmDefinitionTransferService.FORM, getLoginUserId()));
    }

    @GetMapping("/model/export")
    @Operation(summary = "导出模型及实际绑定的表单版本")
    @PreAuthorize("@ss.hasPermission('bpm:model:export') && @ss.hasPermission('bpm:form:export')")
    public CommonResult<BpmDefinitionPackageVO> exportModel(@RequestParam String id) {
        return success(transferService.exportModel(id));
    }

    @PostMapping("/model/import")
    @Operation(summary = "导入模型配置包，不发布或覆盖已有定义")
    @PreAuthorize("@ss.hasPermission('bpm:model:import') && @ss.hasPermission('bpm:form:import')")
    public CommonResult<BpmDefinitionImportResultVO> importModel(@RequestBody BpmDefinitionPackageVO data) {
        return success(transferService.importPackage(data, BpmDefinitionTransferService.MODEL, getLoginUserId()));
    }
}
