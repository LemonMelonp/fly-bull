package cn.iocoder.yudao.module.ai.controller.admin.prompt;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.*;
import cn.iocoder.yudao.module.ai.dal.dataobject.prompt.AiPromptTemplateDO;
import cn.iocoder.yudao.module.ai.service.prompt.AiPromptTemplateService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - 提示词库")
@RestController
@RequestMapping("/ai/prompt-template")
@Validated
@PreAuthorize("isAuthenticated()")
public class AiPromptTemplateController {
    @Resource
    private AiPromptTemplateService service;

    // 工作台用户无需管理菜单权限即可访问自己的和租户共享的启用模板。
    @GetMapping("/page")
    public CommonResult<PageResult<AiPromptTemplateRespVO>> page(@Valid AiPromptTemplatePageReqVO req) {
        return success(service.page(req));
    }
    @PostMapping("/create")
    public CommonResult<Long> create(@Valid @RequestBody AiPromptTemplateSaveReqVO req) {
        return success(service.create(req));
    }
    @PutMapping("/update")
    public CommonResult<Boolean> update(@Valid @RequestBody AiPromptTemplateSaveReqVO req) {
        service.update(req);
        return success(true);
    }
    @DeleteMapping("/delete")
    public CommonResult<Boolean> delete(@RequestParam @Positive Long id) {
        service.delete(id);
        return success(true);
    }
    @PutMapping("/favorite")
    public CommonResult<Boolean> favorite(@RequestParam @Positive Long id, @RequestParam boolean favorite) {
        service.favorite(id, favorite);
        return success(true);
    }
    @PostMapping("/use")
    public CommonResult<AiPromptTemplateDO> use(@RequestParam @Positive Long id,
            @RequestParam @Min(1) Integer version,
            @RequestParam @Pattern(regexp = "IMAGE|VIDEO") String type) {
        return success(service.use(id, version, type));
    }
}
