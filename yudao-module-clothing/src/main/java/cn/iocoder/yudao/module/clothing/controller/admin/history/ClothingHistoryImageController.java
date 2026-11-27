package cn.iocoder.yudao.module.clothing.controller.admin.history;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImagePageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageDownloadReqVO;
import cn.iocoder.yudao.module.clothing.service.history.ClothingHistoryImageService;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/clothing/history-images")
@Validated
public class ClothingHistoryImageController {
    @Resource
    private ClothingHistoryImageService service;

    @GetMapping("/page")
    @PreAuthorize("@clothingTaskQueryPermission.hasAnyQuery()")
    public CommonResult<PageResult<ClothingHistoryImageRespVO>> page(@Valid ClothingHistoryImagePageReqVO reqVO) {
        return success(service.page(reqVO));
    }

    @PostMapping("/download")
    @PreAuthorize("@clothingTaskQueryPermission.hasAnyQuery()")
    public void download(@Valid @RequestBody ClothingHistoryImageDownloadReqVO reqVO,
                         HttpServletResponse response) throws Exception {
        byte[] content = service.download(reqVO);
        response.setContentType("application/zip");
        String filename = "历史图片-" + reqVO.getStyleNo().trim() + ".zip";
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''"
                + URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20"));
        response.getOutputStream().write(content);
    }
}