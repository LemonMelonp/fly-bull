package cn.iocoder.yudao.module.ai.controller.admin.video;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.ai.controller.admin.video.vo.*;
import cn.iocoder.yudao.module.ai.service.video.AiVideoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@RestController
@RequestMapping("/ai/video")
@RequiredArgsConstructor
public class AiVideoController {
    private final AiVideoService service;
    @PostMapping("/generate") public CommonResult<Long> generate(@Valid @RequestBody AiVideoGenerateReqVO request) { return success(service.generate(getLoginUserId(), request)); }
    @GetMapping("/get-my") public CommonResult<AiVideoRespVO> get(@RequestParam Long id) { return success(BeanUtils.toBean(service.get(id, getLoginUserId()), AiVideoRespVO.class)); }
}