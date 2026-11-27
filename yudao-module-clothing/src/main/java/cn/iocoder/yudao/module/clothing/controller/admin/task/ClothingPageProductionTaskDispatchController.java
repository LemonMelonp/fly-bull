package cn.iocoder.yudao.module.clothing.controller.admin.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@RestController
@RequestMapping("/clothing/page-production-task-dispatch")
public class ClothingPageProductionTaskDispatchController {

    @Resource
    private ClothingTaskService taskService;

    @PutMapping("/approve")
    @PreAuthorize("@ss.hasPermission('clothing:page-production-task-dispatch:dispatch')")
    public CommonResult<Boolean> approve(@Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        taskService.approveTask(getLoginUserId(), ClothingTaskService.NODE_PAGE_DISPATCH, reqVO);
        return success(true);
    }

    @PutMapping("/reject")
    @PreAuthorize("@ss.hasPermission('clothing:page-production-task-dispatch:dispatch')")
    public CommonResult<Boolean> reject(@Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        taskService.rejectTask(getLoginUserId(), ClothingTaskService.NODE_PAGE_DISPATCH, reqVO);
        return success(true);
    }

}
