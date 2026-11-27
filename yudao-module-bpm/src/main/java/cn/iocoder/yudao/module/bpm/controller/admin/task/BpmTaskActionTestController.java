package cn.iocoder.yudao.module.bpm.controller.admin.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.PermitAll;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.*;
import java.util.stream.IntStream;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** 仅用于验证“表单动作输出 -> 输入槽位”的演示接口。 */
@Tag(name = "管理后台 - 流程表单动作测试")
@RestController
@RequestMapping("/bpm/task/action/test")
@TenantIgnore
public class BpmTaskActionTestController {

    @PostMapping("/cat-images")
    @Operation(summary = "按上传图片数量返回等量猫图")
    @PermitAll
    public CommonResult<List<String>> createCatImages(
            @RequestBody(required = false) Map<String, Object> formVariables) {
        int count = countImageUrls(formVariables);
        String catImageUrl = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .replacePath("/admin-api/bpm/task/action/test/cat-image.png")
                .replaceQuery(null)
                .build()
                .toUriString();
        List<String> urls = IntStream.range(0, count)
                .mapToObj(index -> catImageUrl)
                .toList();
        return success(urls);
    }

    @GetMapping(value = "/cat-image.png", produces = MediaType.IMAGE_PNG_VALUE)
    @Operation(summary = "获得测试猫图")
    @PermitAll
    public ResponseEntity<Resource> getCatImage() {
        Resource resource = new ClassPathResource("bpm/demo/cat.png");
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noCache())
                .body(resource);
    }

    static int countImageUrls(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Map<?, ?> map) {
            return map.values().stream().mapToInt(BpmTaskActionTestController::countImageUrls).sum();
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().mapToInt(BpmTaskActionTestController::countImageUrls).sum();
        }
        if (value.getClass().isArray()) {
            return Arrays.stream((Object[]) value).mapToInt(BpmTaskActionTestController::countImageUrls).sum();
        }
        if (!(value instanceof String text)) {
            return 0;
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        return normalized.contains("/infra/file/")
                || normalized.matches(".*\\.(png|jpe?g|gif|webp|bmp|svg)(\\?.*)?$") ? 1 : 0;
    }

}
