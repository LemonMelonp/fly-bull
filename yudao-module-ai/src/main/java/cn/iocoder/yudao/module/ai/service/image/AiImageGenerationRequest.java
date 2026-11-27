package cn.iocoder.yudao.module.ai.service.image;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.AiImageGenerateReqVO;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 版本化归一化参数；保留图片顺序，不把提示词空白或 URL 擅自改写。 */
public record AiImageGenerationRequest(String requestKey, String styleNo, String snapshot, String hash,
    String aspectRatio, String imageSize, int numImages, List<List<String>> groups) {

    public static AiImageGenerationRequest of(AiImageGenerateReqVO request) {
        String key = request.getRequestKey();
        // 空白标识视为未提供；非空标识按原值区分，避免静默合并不同身份。
        if (key == null || key.isBlank()) {
            key = null;
        } else if (key.length() > 128) {
            throw new IllegalArgumentException("提交幂等标识最大 128 字符");
        }
        String[] size = AiImageServiceImpl.resolveAspectRatioAndSize(request);
        int count = request.getNumImages() == null ? 1 : request.getNumImages();
        if (count < 1 || count > 8) {
            throw new IllegalArgumentException("生成张数必须在 1 到 8 之间");
        }
        Map<String, Object> values = new TreeMap<>();
        values.put("version", 1);
        values.put("modelId", request.getModelId());
        values.put("styleNo", request.getStyleNo());
        values.put("prompt", request.getPrompt());
        values.put("originalImages", emptyIfNull(request.getOriginalImages()));
        values.put("referenceImages", emptyIfNull(request.getReferenceImages()));
        values.put("aspectRatio", size[0]);
        values.put("imageSize", size[1]);
        values.put("numImages", count);
        // 扩展参数也参与冲突检查；显式排序消除 Map 插入顺序影响。
        values.put("options", request.getOptions() == null ? Collections.emptyMap() : new TreeMap<>(request.getOptions()));
        // 不传上下文时保持旧请求摘要不变；重试必须沿用首次提交的上下文。
        if (request.getNotificationContext() != null) {
            values.put("notificationContext", request.getNotificationContext());
        }
        String snapshot = JsonUtils.toJsonString(values);
        return new AiImageGenerationRequest(key, request.getStyleNo(), snapshot, DigestUtil.sha256Hex(snapshot), size[0], size[1], count,
                AiImageServiceImpl.buildImageGroups(request.getOriginalImages(), request.getReferenceImages()));
    }

    private static List<String> emptyIfNull(List<String> values) {
        return values == null ? Collections.emptyList() : values;
    }
}