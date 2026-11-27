package cn.iocoder.yudao.module.clothing.controller.admin.resource;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.service.resource.ClothingResourceService;
import cn.iocoder.yudao.module.clothing.service.resource.ClothingResourceService.Kind;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/clothing")
@Validated
@RequiredArgsConstructor
public class ClothingResourceController {
    private final ClothingResourceService service;

    @GetMapping("/model/style-groups")
    @PreAuthorize("@ss.hasPermission('clothing:model:query')")
    public CommonResult<PageResult<ModelStyleGroupRespVO>> styleGroups(@Valid ResourcePageReqVO req) {
        return success(service.modelStyleGroups(req));
    }

    // 路径只允许固定常量；它们不会参与任何 SQL 表名构造。
    private Kind kind(String library) {
        return switch (library) {
            case "model" -> Kind.MODEL;
            case "scene" -> Kind.SCENE;
            case "prop" -> Kind.PROP;
            case "material" -> Kind.MATERIAL;
            case "reference" -> Kind.REFERENCE;
            case "asset" -> Kind.ASSET;
            default -> throw new IllegalArgumentException("资源库不存在");
        };
    }

    @GetMapping("/{library:model|scene|prop|material|reference|asset}/page")
    @PreAuthorize("@ss.hasPermission('clothing:' + #library + ':query')")
    public CommonResult<PageResult<ResourceRespVO>> page(@PathVariable String library, @Valid ResourcePageReqVO req) {
        return success(service.page(kind(library), req));
    }

    @GetMapping("/{library:model|scene|prop|material|reference|asset}/get")
    @PreAuthorize("@ss.hasPermission('clothing:' + #library + ':query')")
    public CommonResult<ResourceRespVO> get(@PathVariable String library, @RequestParam Long id) {
        return success(service.get(kind(library), id));
    }

    @PostMapping(value = "/{library:model|scene|prop|material|reference}/upload", consumes = "multipart/form-data")
    @PreAuthorize("@ss.hasPermission('clothing:' + #library + ':create')")
    public CommonResult<ResourceRespVO> upload(@PathVariable String library, @ModelAttribute ResourceSaveReqVO req,
            @RequestParam("file") MultipartFile file) throws IOException {
        return success(service.upload(kind(library), req, file));
    }

    @PutMapping("/{library:model|scene|prop|material|reference}/update")
    @PreAuthorize("@ss.hasPermission('clothing:' + #library + ':update')")
    public CommonResult<Boolean> update(@PathVariable String library, @RequestBody ResourceSaveReqVO req) {
        service.update(kind(library), req);
        return success(true);
    }

    @DeleteMapping("/{library:model|scene|prop|material|reference}/delete")
    @PreAuthorize("@ss.hasPermission('clothing:' + #library + ':delete')")
    public CommonResult<Boolean> delete(@PathVariable String library, @RequestParam Long id) {
        service.delete(kind(library), id);
        return success(true);
    }

    @PostMapping("/material/create-from-asset")
    @PreAuthorize("@ss.hasPermission('clothing:material:create')")
    public CommonResult<ResourceRespVO> createFromAsset(@RequestBody ResourceSaveReqVO req) {
        return success(service.createFromAsset(req));
    }
}