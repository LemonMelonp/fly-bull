package cn.iocoder.yudao.module.ai.controller.admin.image;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerGate;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 当前租户授权的 Worker 观测，不忽略租户、不暴露跨租户授权配置。 */
@RestController
@RequestMapping("/ai/image-worker-monitor")
@RequiredArgsConstructor
public class ImageWorkerMonitorController {
    private final ImageWorkerGate gate;

    @GetMapping("/list")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:query')")
    public CommonResult<List<ImageWorkerGate.Monitor>> list() {
        return CommonResult.success(gate.monitors(TenantContextHolder.getRequiredTenantId()));
    }

    @GetMapping("/get")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:query')")
    public CommonResult<ImageWorkerGate.Monitor> get(@RequestParam("workerId") String workerId) {
        return CommonResult.success(gate.monitor(TenantContextHolder.getRequiredTenantId(), workerId));
    }
}