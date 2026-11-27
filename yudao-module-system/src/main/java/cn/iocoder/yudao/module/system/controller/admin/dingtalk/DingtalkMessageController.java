package cn.iocoder.yudao.module.system.controller.admin.dingtalk;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkMessagePageReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkMessageTestReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkMessageLogDO;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.DingtalkMessageLogMapper;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkApiClient.SafeFailure;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkMessageService;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkClientResolver;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkProperties;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/system/dingtalk")
@RequiredArgsConstructor
public class DingtalkMessageController {
    private final DingtalkMessageService service;
    private final DingtalkMessageLogMapper logs;
    private final DingtalkProperties properties;

    /** 同步测试返回日志编号、受理状态和钉钉任务编号，不代表最终送达。 */
    @PostMapping("/send-message")
    @PreAuthorize("@ss.hasPermission('system:dingtalk:message')")
    public CommonResult<DingtalkMessageLogDO> send(@Valid @RequestBody DingtalkMessageTestReqVO req) {
        return success(service.sendManual(req.getClientId(), req.getCorpId(), req));
    }

    @GetMapping("/message-page")
    @PreAuthorize("@ss.hasPermission('system:dingtalk:message')")
    public CommonResult<PageResult<DingtalkMessageLogDO>> page(@Valid DingtalkMessagePageReqVO req) {
        if (TenantContextHolder.getTenantId() == null || TenantContextHolder.isIgnore()) {
            throw new SafeFailure("当前租户无效");
        }
        req.setClientId(DingtalkClientResolver.defaultClient(properties, req.getClientId()));
        return success(logs.selectPage(TenantContextHolder.getTenantId(), req));
    }

    @ExceptionHandler(SafeFailure.class)
    public CommonResult<?> failure(SafeFailure ignored) {
        return CommonResult.error(400, "当前租户或发送上下文无效");
    }
}