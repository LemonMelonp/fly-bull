package cn.iocoder.yudao.module.clothing.controller.admin.evaluation;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO;
import cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@RestController
@RequestMapping("/clothing/image-evaluation")
@Validated
public class ClothingImageEvaluationController {
    @Resource private ClothingImageEvaluationService service;

    @Data
    public static class Image {
        @NotBlank @Size(max = 100) private String styleId;
        @Size(max = 100) private String sourceStyleId;
        @Size(max = 100) private String batchId;
        @Min(1) private Integer batchNo;
        @NotBlank @Size(max = 1500) private String resultId;
        @NotBlank @Size(max = 2048) private String url;
        private Long imageId;
        private String source;
    }
    @Data
    public static class Query {
        @NotBlank @Size(max = 64) private String taskId;
        @NotBlank @Size(max = 100) private String field;
        @NotNull @Size(max = 1000) private List<@Valid Image> images;
    }
    @Data
    public static class Save {
        @NotBlank @Size(max = 64) private String taskId;
        @NotBlank @Size(max = 100) private String field;
        @NotNull @Valid private Image image;
        @Min(1) @Max(5) private Integer rating;
        @Min(1) @Max(5) private Integer mainImageNo;
        @NotNull @Size(max = 500) private String commentText = "";
        @NotNull @Min(0) private Integer version = 0;
    }
    @Data
    public static class RetouchQuery {
        @NotBlank @Size(max = 64) private String taskId;
        @NotBlank @Size(max = 100) private String field;
    }
    @Data
    public static class RetouchContext {
        private boolean canComment;
        private List<ClothingImageEvaluationDO> records;
        private List<RetouchSourceImage> sourceImages;
        private java.util.Map<String, String> imageNames;
    }
    @Data
    public static class RetouchSourceImage {
        private String styleId;
        private String resultId;
        private String url;
        private boolean selected;
        private List<ClothingImageEvaluationDO> records;
    }
    @PostMapping("/retouch-context")
    public CommonResult<RetouchContext> retouchContext(@Valid @RequestBody RetouchQuery query) {
        return success(service.retouchContext(getLoginUserId(), query));
    }
    @PostMapping("/list")
    public CommonResult<List<ClothingImageEvaluationDO>> list(@Valid @RequestBody Query query) {
        return success(service.list(getLoginUserId(), query));
    }
    @PutMapping("/save")
    public CommonResult<ClothingImageEvaluationDO> save(@Valid @RequestBody Save request) {
        return success(service.save(getLoginUserId(), request));
    }
}
