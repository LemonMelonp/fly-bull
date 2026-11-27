package cn.iocoder.yudao.module.ai.controller.admin.image;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.ai.service.image.worker.*;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.Set;

/** PermitAll 只跳过用户登录，每个入口仍强制校验独立机器身份。 */
@RestController
@RequestMapping("/ai/image-worker/v1")
@TenantIgnore
@RequiredArgsConstructor
public class ImageWorkerController {
    private final ImageWorkerGate gate;
    private final ImageWorkerService service;
    private final ImageWorkerProperties properties;

    /** 包括参数绑定失败在内，机器协议不进入会记录原始异常/SQL 参数的通用处理器。 */
    @ExceptionHandler(Exception.class)
    public CommonResult<?> machineException(HttpServletResponse response, Exception error) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        int code = error instanceof org.springframework.web.server.ResponseStatusException status
                ? status.getStatusCode().value() : error instanceof IllegalArgumentException ? 400 : 500;
        return CommonResult.error(code, "机器请求未通过校验或处理失败，请核查身份、租约及连接配置");
    }

    @ModelAttribute
    public void preventCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
    }

    private String auth(HttpServletRequest request) {
        String id = request.getHeader("X-Worker-Id");
        gate.authenticate(id, request.getHeader("X-Worker-Token"));
        // 不接收客户端 tenant/order；TenantIgnore 的范围仅限专用机器协议。
        return id;
    }
    public record Capabilities(Set<String> credentialRefs, ImageWorkerGate.Metadata metadata) {
        public Capabilities(Set<String> credentialRefs) { this(credentialRefs, null); }
    }
    public record ConnectionQuery(Long tenantId, Set<Long> modelIds) { }

    @PostMapping("/connections/query") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false, requestEnable = false, responseEnable = false)
    public CommonResult<java.util.List<ImageWorkerConnections.Snapshot>> queryConnections(HttpServletRequest request,
            HttpServletResponse response, @RequestBody ConnectionQuery body) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        return CommonResult.success(gate.queryConnections(auth(request), body.tenantId(), body.modelIds()));
    }

    @PostMapping("/connections/resolve") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false, requestEnable = false, responseEnable = false)
    public CommonResult<ImageWorkerConnections.Resolved> resolveConnection(HttpServletRequest request,
            HttpServletResponse response, @RequestBody ImageWorkerService.ConnectionResolve body) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        return CommonResult.success(service.resolveConnection(auth(request), body));
    }

    @PostMapping("/ready") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<Boolean> ready(HttpServletRequest request, @RequestBody Capabilities body) {
        gate.ready(auth(request), body.credentialRefs(), body.metadata());
        return CommonResult.success(true);
    }

    @PostMapping("/claim") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<ImageWorkerService.Claim> claim(HttpServletRequest request, @RequestBody Capabilities body) {
        return CommonResult.success(service.claim(auth(request), body.credentialRefs(), body.metadata()));
    }
    @PostMapping("/started") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<Boolean> started(HttpServletRequest request, @RequestBody ImageWorkerService.Event event) {
        service.started(auth(request), event); return CommonResult.success(true);
    }
    @PostMapping("/heartbeat") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<Boolean> heartbeat(HttpServletRequest request, @RequestBody ImageWorkerService.Event event) {
        service.heartbeat(auth(request), event); return CommonResult.success(true);
    }
    @PostMapping("/fail") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<Boolean> fail(HttpServletRequest request, @RequestBody ImageWorkerService.Event event) {
        service.fail(auth(request), event); return CommonResult.success(true);
    }
    @PostMapping("/complete") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<Boolean> complete(HttpServletRequest request, @RequestBody ImageWorkerService.Completion body) {
        service.complete(auth(request), body); return CommonResult.success(true);
    }
    @PostMapping(value = "/assets", consumes = "multipart/form-data") @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    public CommonResult<String> upload(HttpServletRequest request, @RequestParam long itemId,
            @RequestParam int attemptNo, @RequestParam String leaseToken, @RequestParam int imageNo,
            @RequestPart("file") MultipartFile file) throws java.io.IOException {
        String worker = auth(request);
        if (file.getSize() > properties.getMaxAssetBytes()) throw new IllegalArgumentException("文件过大");
        return CommonResult.success(service.upload(worker, new ImageWorkerService.Event(itemId, attemptNo, leaseToken),
                imageNo, file.getBytes(), file.getContentType()));
    }
}