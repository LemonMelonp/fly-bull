package cn.iocoder.yudao.module.clothing.controller.admin.nodepage;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingWorkflowTransferGuard;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static cn.iocoder.yudao.framework.web.core.util.WebFrameworkUtils.getLoginUserId;

/** 独立工作流成果入口：服务层校验当前办理人、租户和真实业务页面权限。 */
@RestController
@RequestMapping("/clothing/workflow-asset")
public class ClothingWorkflowAssetController {
    @Resource private ClothingWorkflowTransferGuard guard;
    @GetMapping("/page")
    public CommonResult<PageResult<Map<String, Object>>> page(@RequestParam String taskId,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("页码或分页大小非法");
        var results = guard.images(getLoginUserId(), taskId);
        return CommonResult.success(new PageResult<>(results.stream().skip((long) (pageNo - 1) * pageSize)
                .limit(pageSize).toList(), (long) results.size()));
    }
}