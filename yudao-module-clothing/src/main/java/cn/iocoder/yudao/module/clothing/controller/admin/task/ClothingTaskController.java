package cn.iocoder.yudao.module.clothing.controller.admin.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskNodePlanSaveReqVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@Tag(name = "管理后台 - 商品上新任务")
@RestController
@RequestMapping("/clothing/task")
public class ClothingTaskController {

    @Resource
    private ClothingTaskService taskService;

    @GetMapping("/restart-data")
    @Operation(summary = "获取已终止任务重新发起的商品资料")
    @PreAuthorize("@ss.hasPermission('clothing:task:create')")
    public CommonResult<ClothingTaskRespVO> getRestartData(@RequestParam("id") Long id) {
        return success(taskService.getRestartData(getLoginUserId(), id));
    }

    @GetMapping("/plan-nodes")
    @Operation(summary = "获得当前已发布上新流程的计划节点")
    @PreAuthorize("@ss.hasAnyPermissions('clothing:task:create', 'clothing:task:update')")
    public CommonResult<List<Map<String, Object>>> getPlanNodes() {
        return success(taskService.getPlanNodes());
    }

    @PostMapping("/create")
    @Operation(summary = "创建商品上新任务，可同时发起流程")
    @PreAuthorize("@ss.hasPermission('clothing:task:create')")
    public CommonResult<Long> createTask(@Valid @RequestBody ClothingTaskSaveReqVO reqVO) {
        return success(taskService.createTask(getLoginUserId(), reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改草稿任务，可同时发起流程")
    @PreAuthorize("@ss.hasPermission('clothing:task:update')")
    public CommonResult<Boolean> updateTask(@Valid @RequestBody ClothingTaskSaveReqVO reqVO) {
        taskService.updateTask(getLoginUserId(), reqVO);
        return success(true);
    }

    @PutMapping("/node-plan")
    @Operation(summary = "修改任务节点计划时间")
    @PreAuthorize("@ss.hasAnyPermissions('clothing:task:update', 'clothing:task:manage')")
    public CommonResult<List<Map<String, Object>>> updateNodePlan(@Valid @RequestBody ClothingTaskNodePlanSaveReqVO reqVO) {
        return success(taskService.updateNodePlan(getLoginUserId(), reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "获得商品上新任务")
    @PreAuthorize("@clothingTaskQueryPermission.hasAnyQuery()")
    public CommonResult<ClothingTaskRespVO> getTask(@RequestParam("id") Long id) {
        return success(taskService.getTask(getLoginUserId(), id));
    }

    @GetMapping("/process-detail")
    @PreAuthorize("@clothingTaskQueryPermission.hasAnyQuery()")
    public CommonResult<ClothingProcessDetailRespVO> getProcessDetail(@RequestParam("id") Long id,
            @RequestParam(value = "taskId", required = false) String taskId) {
        return success(taskService.getProcessDetail(getLoginUserId(), id, taskId));
    }

    @GetMapping("/page")
    @Operation(summary = "获得商品上新任务分页")
    @PreAuthorize("@ss.hasPermission('clothing:task:query')")
    public CommonResult<PageResult<ClothingTaskRespVO>> getTaskPage(@Valid ClothingTaskPageReqVO reqVO) {
        return success(taskService.getTaskPage(getLoginUserId(), reqVO, null));
    }

    @GetMapping("/node-page")
    @Operation(summary = "按实际流程待办查询阶段任务")
    @PreAuthorize("@clothingTaskQueryPermission.hasNodeQuery(#nodeKey)")
    public CommonResult<PageResult<ClothingTaskRespVO>> getNodeTaskPage(
            @RequestParam("nodeKey") String nodeKey, @Valid ClothingTaskPageReqVO reqVO) {
        return success(taskService.getTaskPage(getLoginUserId(), reqVO, nodeKey));
    }

    @PutMapping("/terminate")
    @Operation(summary = "终止商品上新任务流程")
    @PreAuthorize("@ss.hasPermission('clothing:task:terminate')")
    public CommonResult<Boolean> terminateTask(@RequestParam("id") Long id) {
        taskService.terminateTask(getLoginUserId(), id);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除草稿任务")
    @PreAuthorize("@ss.hasPermission('clothing:task:delete')")
    public CommonResult<Boolean> deleteTask(@RequestParam("id") Long id) {
        taskService.deleteTask(getLoginUserId(), id);
        return success(true);
    }

}
