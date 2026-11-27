package cn.iocoder.yudao.module.ai.service.video;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.video.vo.AiVideoGenerateReqVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationItemDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.video.AiVideoDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationItemMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.video.AiVideoMapper;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.ai.service.model.AiModelService;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerGate;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class AiVideoServiceImpl implements AiVideoService {
    private final AiVideoMapper videos;
    private final AiImageGenerationTaskMapper tasks;
    private final AiImageGenerationItemMapper items;
    private final AiModelService models;
    private final ImageWorkerGate workerGate;
    private final AiBillingService billing;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long generate(Long userId, AiVideoGenerateReqVO request) {
        AiModelDO model = models.validateModel(request.getModelId());
        if (!Objects.equals(model.getType(), 4) || !"grok".equalsIgnoreCase(model.getPlatform()))
            throw new IllegalArgumentException("视频模型必须是已启用的 Grok 视频模型");
        String key = request.getRequestKey() == null || request.getRequestKey().isBlank() ? null : request.getRequestKey();
        List<String> images = clean(request.getImageUrls());
        List<String> inputVideos = clean(request.getVideoUrls());
        String mode = request.getMode() == null ? "reference" : request.getMode();
        validate(mode, images, inputVideos, request);
        Map<String, Object> snapshot = new TreeMap<>();
        snapshot.put("version", 1); snapshot.put("prompt", request.getPrompt().trim());
        snapshot.put("model", model.getModel()); snapshot.put("mode", mode);
        snapshot.put("duration", request.getDuration()); snapshot.put("aspectRatio", request.getAspectRatio());
        snapshot.put("resolution", request.getResolution()); snapshot.put("imageUrls", images); snapshot.put("videoUrls", inputVideos);
        String requestSnapshot = JsonUtils.toJsonString(snapshot);
        String route = workerGate.route(model.getId(), key);
        AiVideoDO video = new AiVideoDO().setUserId(userId).setModelId(model.getId()).setModel(model.getModel())
                .setPlatform("grok").setPrompt(request.getPrompt().trim()).setMediaAssets(JsonUtils.toJsonString(Map.of("images", images, "videos", inputVideos)))
                .setMode(mode).setDuration(request.getDuration()).setAspectRatio(request.getAspectRatio())
                .setResolution(request.getResolution()).setStatus("QUEUED");
        video.setTenantId(TenantContextHolder.getRequiredTenantId());
        videos.insert(video);
        AiImageGenerationTaskDO task = new AiImageGenerationTaskDO().setTaskType("VIDEO").setVideoId(video.getId())
                .setModelId(model.getId()).setUserId(userId).setRequestKey(key)
                .setRequestHash(DigestUtil.sha256Hex(requestSnapshot)).setRequestSnapshot(requestSnapshot)
                .setRouteSnapshot(route).setExecutorType("WORKER").setStatus("WAITING").setPlannedCount(1).setVersion(0);
        task.setTenantId(video.getTenantId()); tasks.insert(task);
        AiImageGenerationItemDO item = new AiImageGenerationItemDO().setTaskId(task.getId()).setGroupNo(0).setGenerationNo(0)
                .setItemNo(0).setInputImages(JsonUtils.toJsonString(images.isEmpty() ? inputVideos : images))
                .setExecutionStatus("WAITING").setBillingStatus("RESERVED").setAttemptNo(0).setVersion(0);
        item.setTenantId(video.getTenantId()); items.insert(item);
        Long orderId = billing.reserveVideo(userId, video.getId(), model.getId(), model.getModel(), mode,
            request.getAspectRatio(), request.getResolution(), request.getDuration());
        task.setBillingOrderId(orderId); tasks.updateById(task);
        video.setTaskId(task.getId()).setBillingOrderId(orderId); videos.updateById(video);
        return video.getId();
    }

    private static List<String> clean(List<String> values) {
        return values == null ? List.of() : values.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).toList();
    }
    private static void validate(String mode, List<String> images, List<String> videos, AiVideoGenerateReqVO request) {
        if (!Set.of("reference", "first_frame", "video_edit").contains(mode)) throw new IllegalArgumentException("视频模式不支持");
        if ("video_edit".equals(mode) && (videos.size() != 1 || !videos.get(0).toLowerCase(Locale.ROOT).endsWith(".mp4"))) throw new IllegalArgumentException("视频编辑模式必须上传一个 MP4 视频");
        if ("first_frame".equals(mode) && images.size() > 1) throw new IllegalArgumentException("首帧模式最多一张图片");
        if ("reference".equals(mode) && images.size() > 7) throw new IllegalArgumentException("参考图模式最多七张图片");
        if (request.getDuration() == null || request.getDuration() < 1 || request.getDuration() > 15) throw new IllegalArgumentException("视频时长必须为 1 到 15 秒");
        if (!"video_edit".equals(mode) && !Set.of("480p", "720p").contains(request.getResolution())) throw new IllegalArgumentException("分辨率仅支持 480p 或 720p");
    }
    @Override public AiVideoDO get(Long id, Long userId) {
        return videos.selectOne(new LambdaQueryWrapper<AiVideoDO>().eq(AiVideoDO::getId, id).eq(AiVideoDO::getUserId, userId));
    }
}