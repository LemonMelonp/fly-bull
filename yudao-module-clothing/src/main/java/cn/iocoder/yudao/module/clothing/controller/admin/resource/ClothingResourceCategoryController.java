package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.service.resource.ClothingResourceCategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** 沿用全局登录鉴权和租户隔离，不新增角色权限码。 */
@RestController
@RequestMapping("/clothing")
@RequiredArgsConstructor
public class ClothingResourceCategoryController {
    private final ClothingResourceCategoryService service;
    @GetMapping("/resource-category/list")
    public CommonResult<List<ResourceCategoryVO>> list(@RequestParam(required = false) String library) {
        return success(service.list(library));
    }
    @GetMapping("/resource-category/get")
    public CommonResult<ResourceCategoryVO> get(@RequestParam Long id) { return success(service.get(id)); }
    @PostMapping("/resource-category/create")
    public CommonResult<Long> create(@RequestBody ResourceCategoryVO req) { return success(service.create(req)); }
    @PutMapping("/resource-category/update")
    public CommonResult<Boolean> update(@RequestBody ResourceCategoryVO req) {
        service.update(req); return success(true);
    }
    @DeleteMapping("/resource-category/delete")
    public CommonResult<Boolean> delete(@RequestParam Long id) { service.delete(id); return success(true); }
    @GetMapping("/resource-image/page")
    public CommonResult<PageResult<ResourceRespVO>> page(@Valid ResourceImagePageReqVO req) {
        return success(service.page(req));
    }
}