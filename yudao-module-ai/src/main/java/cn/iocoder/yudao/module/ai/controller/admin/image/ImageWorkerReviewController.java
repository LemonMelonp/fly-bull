package cn.iocoder.yudao.module.ai.controller.admin.image;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerService;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationItemMapper;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationItemDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/ai/image-worker-review")
@RequiredArgsConstructor
public class ImageWorkerReviewController {
    private final ImageWorkerService service;
    private final AiImageGenerationItemMapper items;
    @GetMapping("/unknown")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:review')")
    public CommonResult<List<Map<String, Object>>> unknown() {
        // 不向管理界面返回领取摘要或机器凭据。
        return CommonResult.success(items.selectList(new LambdaQueryWrapper<AiImageGenerationItemDO>()
                .eq(AiImageGenerationItemDO::getExecutionStatus, "UNKNOWN").orderByAsc(AiImageGenerationItemDO::getId)
                .last("LIMIT 100")).stream().map(i -> Map.<String, Object>of("itemId", i.getId(),
                        "taskId", i.getTaskId(), "errorCode", i.getErrorCode() == null ? "UNKNOWN" : i.getErrorCode())).toList());
    }
    public record Decision(long itemId, boolean acceptUploadedAssets, String evidence) { }
    @PostMapping("/resolve")
    @PreAuthorize("@ss.hasPermission('ai:image-worker:review')")
    public CommonResult<Boolean> resolve(@RequestBody Decision decision) {
        service.resolve(decision.itemId(), decision.acceptUploadedAssets(), decision.evidence(), SecurityFrameworkUtils.getLoginUserId());
        return CommonResult.success(true);
    }
}