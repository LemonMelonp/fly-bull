package cn.iocoder.yudao.module.clothing.controller.admin.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskFreezeReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@RestController
@RequestMapping("/clothing/sample-delivery")
public class ClothingSampleDeliveryController {

    @Resource
    private ClothingTaskService taskService;

    @GetMapping("/page")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:query')")
    public CommonResult<PageResult<ClothingTaskRespVO>> getPage(@Valid ClothingTaskPageReqVO reqVO) {
        return success(taskService.getTaskPage(getLoginUserId(), reqVO, ClothingTaskService.NODE_SAMPLE_DELIVERY));
    }

    @GetMapping("/get")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:query')")
    public CommonResult<ClothingTaskRespVO> get(@RequestParam("id") Long id) {
        return success(taskService.getTask(getLoginUserId(), id));
    }

    @PutMapping("/approve")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:approve')")
    public CommonResult<Boolean> approve(@Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        taskService.approveTask(getLoginUserId(), ClothingTaskService.NODE_SAMPLE_DELIVERY, reqVO);
        return success(true);
    }

    @PutMapping("/reject")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:return')")
    public CommonResult<Boolean> reject(@Valid @RequestBody ClothingTaskApproveReqVO reqVO) {
        taskService.rejectTask(getLoginUserId(), ClothingTaskService.NODE_SAMPLE_DELIVERY, reqVO);
        return success(true);
    }

    @PutMapping("/freeze")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:freeze')")
    public CommonResult<Boolean> freeze(@Valid @RequestBody ClothingTaskFreezeReqVO reqVO) {
        taskService.freezeTask(getLoginUserId(), reqVO.getId(), reqVO.getReason());
        return success(true);
    }

    @PutMapping("/unfreeze")
    @PreAuthorize("@ss.hasPermission('clothing:sample-delivery:freeze')")
    public CommonResult<Boolean> unfreeze(@RequestParam("id") Long id) {
        taskService.unfreezeTask(getLoginUserId(), id);
        return success(true);
    }

}
