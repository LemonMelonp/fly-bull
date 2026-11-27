package cn.iocoder.yudao.module.clothing.controller.admin.nodepage;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleConfigRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageDownloadStatusRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.*;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageService;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/** 动态权限必须从已发布配置和生成菜单解析，每个接口均在服务端校验。 */
@RestController
@RequestMapping("/clothing/node-page")
public class ClothingNodePageController {
    @Resource private ClothingNodePageService nodePageService;
    @Resource private ClothingTaskService taskService;
    @Resource private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageGenerationStatusService generationStatusService;
    @Resource private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageDownloadPackageService downloadPackageService;

    @GetMapping("/approval-context")
    public CommonResult<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingApprovalContextRespVO> resolveApproval(
            @RequestParam String processInstanceId, @RequestParam(required = false) String taskId) {
        return success(nodePageService.resolveApproval(getLoginUserId(), processInstanceId, taskId));
    }

    @GetMapping("/config")
    public CommonResult<ClothingNodePageRespVO> getConfig(@RequestParam String modelId, @RequestParam String pageCode) {
        return success(nodePageService.getConfig(getLoginUserId(), modelId, pageCode));
    }
    @GetMapping("/assignee-stats")
    public CommonResult<java.util.List<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO>> getAssigneeStats(
            @RequestParam(required = false) String modelId,
            @RequestParam(required = false) String pageCode,
            @RequestParam(required = false) Long businessId,
            @RequestParam(required = false) String nodeKey) {
        return success(nodePageService.getAssigneeStats(getLoginUserId(), modelId, pageCode, businessId, nodeKey));
    }
    @GetMapping("/page")
    public CommonResult<PageResult<ClothingTaskRespVO>> getPage(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid ClothingTaskPageReqVO reqVO) {
        var config = nodePageService.getConfig(getLoginUserId(), modelId, pageCode);
        if (Boolean.TRUE.equals(config.getConfig().getOnlyMine())) reqVO.setOnlyMine(true);
        var page = taskService.getConfiguredNodePage(getLoginUserId(), reqVO, config.getNodeKey());
        generationStatusService.enrich(config, page.getList());
        return success(page);
    }
    @GetMapping("/get")
    public CommonResult<ClothingTaskRespVO> getTask(@RequestParam String modelId, @RequestParam String pageCode,
            @RequestParam Long id) {
        // 动态页面查询授权 + 原有任务数据范围，不能借用固定页面接口绕过任一校验。
        nodePageService.getConfig(getLoginUserId(), modelId, pageCode);
        return success(taskService.getTask(getLoginUserId(), id));
    }
    @GetMapping("/process-detail")
    public CommonResult<ClothingProcessDetailRespVO> getDetail(@RequestParam String modelId, @RequestParam String pageCode,
            @RequestParam Long id, @RequestParam(required = false) String taskId,
            @RequestParam(defaultValue = "true") boolean includeReworkHistory) {
        nodePageService.getConfig(getLoginUserId(), modelId, pageCode);
        return success(taskService.getProcessDetail(getLoginUserId(), id, taskId, includeReworkHistory));
    }
    @GetMapping("/rework-history")
    public CommonResult<java.util.List<ClothingProcessDetailRespVO.ReworkRecord>> getReworkHistory(
            @RequestParam String modelId, @RequestParam String pageCode, @RequestParam Long id) {
        nodePageService.getConfig(getLoginUserId(), modelId, pageCode);
        return success(taskService.getReworkHistory(getLoginUserId(), id));
    }
    @GetMapping("/download")
    public void download(@RequestParam String modelId, @RequestParam String pageCode, @RequestParam Long id,
                         @RequestParam(required = false) String packageId,
                         jakarta.servlet.http.HttpServletResponse response) throws Exception {
        downloadPackageService.download(getLoginUserId(), modelId, pageCode, id, packageId, response);
    }

    /** 准备下载包：返回版本键，不暴露文件路径。 */
    @GetMapping("/download/prepare")
    public CommonResult<ClothingNodePageDownloadStatusRespVO> prepareDownload(
            @RequestParam String modelId, @RequestParam String pageCode, @RequestParam Long id) throws Exception {
        return success(downloadPackageService.prepare(getLoginUserId(), modelId, pageCode, id));
    }

    /** 按当前用户页面权限及清单版本查询状态。 */
    @GetMapping("/download/status")
    public CommonResult<ClothingNodePageDownloadStatusRespVO> getDownloadStatus(
            @RequestParam String modelId, @RequestParam String pageCode,
            @RequestParam String packageId, @RequestParam Long id) throws Exception {
        return success(downloadPackageService.getStatus(getLoginUserId(), modelId, pageCode, packageId, id));
    }
    @PutMapping("/freeze")
    public CommonResult<Boolean> freeze(@RequestParam String modelId, @RequestParam String pageCode,
                                       @Valid @RequestBody ClothingTaskFreezeReqVO reqVO) {
        nodePageService.freeze(getLoginUserId(), modelId, pageCode, reqVO.getId(), reqVO.getReason(), true);
        return success(true);
    }
    @PutMapping("/unfreeze")
    public CommonResult<Boolean> unfreeze(@RequestParam String modelId, @RequestParam String pageCode, @RequestParam Long id) {
        nodePageService.freeze(getLoginUserId(), modelId, pageCode, id, null, false);
        return success(true);
    }
    @GetMapping("/handle-config")
    public CommonResult<ClothingNodePageHandleConfigRespVO> getHandleConfig(@RequestParam String modelId,
            @RequestParam String pageCode, @Valid ClothingNodePageHandleReqVO reqVO) {
        return success(nodePageService.getHandleConfig(getLoginUserId(), modelId, pageCode, reqVO));
    }
    @PutMapping("/direct-complete")
    public CommonResult<Boolean> completeDirect(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody ClothingNodePageHandleReqVO reqVO) {
        nodePageService.completeDirect(getLoginUserId(), modelId, pageCode, reqVO);
        return success(true);
    }
    @PutMapping("/claim")
    public CommonResult<Boolean> claim(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody ClothingNodePageHandleReqVO reqVO) {
        nodePageService.claim(getLoginUserId(), modelId, pageCode, reqVO);
        return success(true);
    }
    @GetMapping("/return-config")
    public CommonResult<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnConfigRespVO> getReturnConfig(
            @RequestParam String modelId, @RequestParam String pageCode, @Valid ClothingNodePageHandleReqVO request) {
        return success(nodePageService.getReturnConfig(getLoginUserId(), modelId, pageCode, request));
    }

    @PutMapping("/return")
    public CommonResult<Boolean> returnTask(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnReqVO request) {
        nodePageService.rework(getLoginUserId(), modelId, pageCode, request, false);
        return success(true);
    }

    @PutMapping("/reject-end")
    public CommonResult<Boolean> rejectEnd(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnReqVO request) {
        nodePageService.rework(getLoginUserId(), modelId, pageCode, request, true);
        return success(true);
    }

    @PutMapping("/approve")
    public CommonResult<Boolean> approve(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        nodePageService.handle(getLoginUserId(), modelId, pageCode, reqVO, true); return success(true);
    }
    @PutMapping("/reject")
    public CommonResult<Boolean> reject(@RequestParam String modelId, @RequestParam String pageCode,
            @Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        nodePageService.handle(getLoginUserId(), modelId, pageCode, reqVO, false); return success(true);
    }
}
