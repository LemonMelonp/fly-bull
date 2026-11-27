package cn.iocoder.yudao.module.ai.controller.admin.image;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.*;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/ai/image-worker-authorization")
@RequiredArgsConstructor
public class ImageWorkerAuthorizationController {
    private final ImageWorkerAuthorizationService service;
    @ModelAttribute
    public void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store"); response.setHeader("Pragma", "no-cache");
    }
    /** 绑定与 SQL 异常均不输出原始请求或异常。 */
    @ExceptionHandler(Exception.class)
    public CommonResult<?> failure(HttpServletResponse response, Exception error) {
        noStore(response);
        int code = error instanceof org.springframework.security.access.AccessDeniedException ? 403
                : error instanceof IllegalArgumentException || error instanceof org.springframework.http.converter.HttpMessageNotReadableException ? 400 : 500;
        return CommonResult.error(code, "Worker 授权操作未通过校验或处理失败");
    }
    @GetMapping("/list")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:manage')")
    @ApiAccessLog(enable = false, requestEnable = false, responseEnable = false)
    public CommonResult<List<Authorization>> list() { return CommonResult.success(service.list()); }

    @PostMapping("/save")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:manage')")
    @ApiAccessLog(enable = false, requestEnable = false, responseEnable = false)
    public CommonResult<Boolean> save(@RequestBody Save body) { return CommonResult.success(service.save(body)); }

    @GetMapping("/options")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:manage')")
    @ApiAccessLog(enable = false, requestEnable = false, responseEnable = false)
    public CommonResult<Options> options() { return CommonResult.success(service.options()); }
}