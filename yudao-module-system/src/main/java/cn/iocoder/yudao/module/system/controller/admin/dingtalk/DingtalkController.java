package cn.iocoder.yudao.module.system.controller.admin.dingtalk;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkSyncRespVO;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkApiClient.SafeFailure;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkSyncService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/system/dingtalk")
@RequiredArgsConstructor
public class DingtalkController {
    private final DingtalkSyncService service;

    @PostMapping("/sync")
    @PreAuthorize("@ss.hasPermission('system:dingtalk:sync')")
    public CommonResult<DingtalkSyncRespVO> sync(@Valid @RequestBody DingtalkReqVO.Sync req) {
        return success(service.sync(req));
    }

    @PostMapping("/bind-user")
    @PreAuthorize("@ss.hasPermission('system:dingtalk:sync')")
    public CommonResult<Boolean> bindUser(@Valid @RequestBody DingtalkReqVO.BindUser req) {
        service.bindUser(req);
        return success(true);
    }

    @PostMapping("/bind-dept")
    @PreAuthorize("@ss.hasPermission('system:dingtalk:sync')")
    public CommonResult<Boolean> bindDept(@Valid @RequestBody DingtalkReqVO.BindDept req) {
        service.bindDept(req);
        return success(true);
    }

    /** 只返回代码中固定安全描述，不透传远端错误、SQL 或个人资料。 */
    @ExceptionHandler(SafeFailure.class)
    public CommonResult<?> safeFailure(SafeFailure ex) {
        return CommonResult.error(400, ex.getMessage());
    }
}