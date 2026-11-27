package cn.iocoder.yudao.module.bpm.controller.admin.definition;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormPageReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormVersionSimpleRespVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertList;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@Tag(name = "管理后台 - 动态表单")
@RestController
@RequestMapping("/bpm/form")
@Validated
public class BpmFormController {

    @Resource
    private BpmFormService formService;

    @PostMapping("/create")
    @Operation(summary = "创建动态表单")
    @PreAuthorize("@ss.hasPermission('bpm:form:create')")
    public CommonResult<Long> createForm(@Valid @RequestBody BpmFormSaveReqVO createReqVO) {
        return success(formService.createForm(createReqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新动态表单")
    @PreAuthorize("@ss.hasPermission('bpm:form:update')")
    public CommonResult<Boolean> updateForm(@Valid @RequestBody BpmFormSaveReqVO updateReqVO) {
        formService.updateForm(updateReqVO);
        return success(true);
    }

    @PostMapping("/save-and-publish")
    @Operation(summary = "保存并发布动态表单")
    @PreAuthorize("(#saveReqVO.id == null && @ss.hasPermission('bpm:form:create')) "
            + "|| (#saveReqVO.id != null && @ss.hasPermission('bpm:form:update'))")
    public CommonResult<Long> saveAndPublishForm(@Valid @RequestBody BpmFormSaveReqVO saveReqVO) {
        return success(formService.saveAndPublishForm(getLoginUserId(), saveReqVO));
    }

    @PutMapping("/publish")
    @Operation(summary = "发布当前草稿版本")
    @PreAuthorize("@ss.hasPermission('bpm:form:update')")
    public CommonResult<Boolean> publishForm(@RequestParam("id") Long id,
                                             @RequestParam("revision") Integer revision) {
        formService.publishForm(getLoginUserId(), id, revision);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除动态表单")
    @Parameter(name = "id", description = "编号", required = true)
    @PreAuthorize("@ss.hasPermission('bpm:form:delete')")
    public CommonResult<Boolean> deleteForm(@RequestParam("id") Long id) {
        formService.deleteForm(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得动态表单")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('bpm:form:query')")
    public CommonResult<BpmFormRespVO> getForm(@RequestParam("id") Long id) {
        BpmFormDO form = formService.getForm(id);
        return success(buildFormRespVO(form, formService.getCurrentFormVersion(id)));
    }

    @GetMapping({"/list-all-simple", "/simple-list"})
    @Operation(summary = "获得动态表单的精简列表", description = "id 为表单定义编号")
    public CommonResult<List<BpmFormRespVO>> getFormSimpleList() {
        List<BpmFormDO> list = formService.getFormList();
        return success(convertList(list, formDO -> // 只返回 id、name 字段
                new BpmFormRespVO().setId(formDO.getId()).setName(formDO.getName())
                        .setStatus(formDO.getStatus())
                        .setCurrentPublishedVersionId(formDO.getCurrentPublishedVersionId())));
    }

    @GetMapping("/version/simple-list")
    @Operation(summary = "获得已发布表单版本精简列表", description = "流程模型的 formId/formKey 使用版本编号")
    public CommonResult<List<BpmFormVersionSimpleRespVO>> getPublishedFormVersionSimpleList() {
        return success(convertList(formService.getPublishedFormVersionList(), version ->
                new BpmFormVersionSimpleRespVO().setId(version.getId()).setFormId(version.getFormId())
                        .setName(version.getFormName()).setVersionNo(version.getVersionNo())));
    }

    @GetMapping("/version/get")
    @Operation(summary = "按版本编号获得动态表单")
    public CommonResult<BpmFormRespVO> getFormVersion(@RequestParam("id") Long id) {
        BpmFormVersionDO version = formService.getFormVersion(id);
        return success(version == null ? null : buildFormRespVO(formService.getForm(version.getFormId()), version));
    }

    @GetMapping("/version/list")
    @Operation(summary = "获得动态表单版本列表")
    @PreAuthorize("@ss.hasPermission('bpm:form:query')")
    public CommonResult<List<BpmFormRespVO>> getFormVersionList(@RequestParam("formId") Long formId) {
        BpmFormDO form = formService.getForm(formId);
        return success(convertList(formService.getFormVersionList(formId), version -> buildFormRespVO(form, version)));
    }

    @GetMapping("/page")
    @Operation(summary = "获得动态表单分页")
    @PreAuthorize("@ss.hasPermission('bpm:form:query')")
    public CommonResult<PageResult<BpmFormRespVO>> getFormPage(@Valid BpmFormPageReqVO pageVO) {
        PageResult<BpmFormDO> pageResult = formService.getFormPage(pageVO);
        List<Long> versionIds = pageResult.getList().stream()
                .flatMap(form -> Stream.of(form.getCurrentDraftVersionId(), form.getCurrentPublishedVersionId()))
                .filter(Objects::nonNull).toList();
        Map<Long, BpmFormVersionDO> versionMap = formService.getFormVersionMap(versionIds);
        List<BpmFormRespVO> list = convertList(pageResult.getList(), form -> {
            BpmFormRespVO respVO = BeanUtils.toBean(form, BpmFormRespVO.class);
            BpmFormVersionDO draft = versionMap.get(form.getCurrentDraftVersionId());
            BpmFormVersionDO published = versionMap.get(form.getCurrentPublishedVersionId());
            return respVO.setCurrentDraftVersionNo(draft != null ? draft.getVersionNo() : null)
                    .setCurrentPublishedVersionNo(published != null ? published.getVersionNo() : null);
        });
        return success(new PageResult<>(list, pageResult.getTotal()));
    }

    private BpmFormRespVO buildFormRespVO(BpmFormDO form, BpmFormVersionDO version) {
        if (form == null) {
            return null;
        }
        BpmFormRespVO respVO = BeanUtils.toBean(form, BpmFormRespVO.class);
        if (version != null) {
            respVO.setVersionId(version.getId()).setVersionNo(version.getVersionNo())
                    .setVersionStatus(version.getStatus()).setConf(version.getConf()).setFields(version.getFields());
        }
        return respVO;
    }

}
