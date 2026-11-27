package cn.iocoder.yudao.module.ai.service.image;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.codec.Base64;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.extra.spring.SpringUtil;
import cn.hutool.http.HttpUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.*;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.midjourney.AiMidjourneyActionReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.midjourney.AiMidjourneyImagineReqVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper;
import cn.iocoder.yudao.module.ai.enums.image.AiImageStatusEnum;
import cn.iocoder.yudao.module.ai.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi;
import cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageSizes;
import cn.iocoder.yudao.module.ai.framework.ai.core.model.midjourney.api.MidjourneyApi;
import cn.iocoder.yudao.module.ai.framework.ai.core.model.siliconflow.SiliconFlowImageOptions;
import cn.iocoder.yudao.module.ai.service.model.AiModelService;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import com.alibaba.cloud.ai.dashscope.image.DashScopeImageOptions;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.image.ImageModel;
import org.springframework.ai.image.ImageOptions;
import org.springframework.ai.image.ImagePrompt;
import org.springframework.ai.image.ImageResponse;
import org.springframework.ai.openai.OpenAiImageOptions;
import org.springframework.ai.stabilityai.api.StabilityAiImageOptions;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertMap;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertSet;
import static cn.iocoder.yudao.module.ai.enums.ErrorCodeConstants.*;

/**
 * AI 绘画 Service 实现类
 *
 * @author fansili
 */
@Service
@Slf4j
public class AiImageServiceImpl implements AiImageService {

    @Resource
    private AiModelService modelService;

    @Resource
    private AiImageMapper imageMapper;

    @Resource
    private FileApi fileApi;

    @Resource
    private AiBillingService billingService;

    @Resource
    private AiImageGenerationSubmissionService generationSubmissionService;

    @Override
    public PageResult<AiImageDO> getImagePageMy(Long userId, AiImagePageReqVO pageReqVO) {
        return imageMapper.selectPageMy(userId, pageReqVO);
    }

    @Override
    public PageResult<AiImageDO> getImagePagePublic(AiImagePublicPageReqVO pageReqVO) {
        return imageMapper.selectPage(pageReqVO);
    }

    @Override
    public AiImageDO getImage(Long id) {
        return imageMapper.selectById(id);
    }

    @Override
    public List<AiImageDO> getImageList(List<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return Collections.emptyList();
        }
        return imageMapper.selectByIds(ids);
    }

    @Override
    public Long drawImage(Long userId, AiImageDrawReqVO drawReqVO) {
        // 1. 校验模型
        AiModelDO model = modelService.validateModel(drawReqVO.getModelId());

        // 2. 保存数据库
        AiImageDO image = BeanUtils.toBean(drawReqVO, AiImageDO.class).setUserId(userId)
                .setPlatform(model.getPlatform()).setModelId(model.getId()).setModel(model.getModel())
                .setPublicStatus(false).setStatus(AiImageStatusEnum.IN_PROGRESS.getStatus());
        imageMapper.insert(image);

        // 3. 异步绘制，后续前端通过返回的 id 进行轮询结果
        getSelf().executeDrawImage(image, drawReqVO, model);
        return image.getId();
    }

    @Async
    @SuppressWarnings("ConstantValue")
    public void executeDrawImage(AiImageDO image, AiImageDrawReqVO reqVO, AiModelDO model) {
        try {
            // 1.1 构建请求
            ImageOptions request = buildImageOptions(reqVO, model);
            // 1.2 执行请求
            ImageModel imageModel = modelService.getImageModel(model.getId());
            ImageResponse response = imageModel.call(new ImagePrompt(reqVO.getPrompt(), request));
            if (response.getResult() == null) {
                throw new IllegalArgumentException("生成结果为空");
            }

            // 2. 上传到文件服务
            String b64Json = response.getResult().getOutput().getB64Json();
            byte[] fileContent = StrUtil.isNotEmpty(b64Json) ? Base64.decode(b64Json)
                    : HttpUtil.downloadBytes(response.getResult().getOutput().getUrl());
            String filePath = fileApi.createFile(fileContent);

            // 3. 更新数据库
            imageMapper.updateById(new AiImageDO().setId(image.getId()).setStatus(AiImageStatusEnum.SUCCESS.getStatus())
                    .setPicUrl(filePath).setFinishTime(LocalDateTime.now()));
        } catch (Exception ex) {
            log.error("[executeDrawImage][image({}) 生成异常]", image, ex);
            imageMapper.updateById(new AiImageDO().setId(image.getId())
                    .setStatus(AiImageStatusEnum.FAIL.getStatus())
                    .setErrorMessage(ex.getMessage()).setFinishTime(LocalDateTime.now()));
        }
    }

    private static ImageOptions buildImageOptions(AiImageDrawReqVO draw, AiModelDO model) {
        if (ObjUtil.equal(model.getPlatform(), AiPlatformEnum.OPENAI.getPlatform())) {
            // https://platform.openai.com/docs/api-reference/images/create
            return OpenAiImageOptions.builder().model(model.getModel())
                    .height(draw.getHeight()).width(draw.getWidth())
                    .style(MapUtil.getStr(draw.getOptions(), "style")) // 风格
                    .responseFormat("b64_json")
                    .build();
        } else if (ObjUtil.equal(model.getPlatform(), AiPlatformEnum.SILICON_FLOW.getPlatform())) {
            // https://docs.siliconflow.cn/cn/api-reference/images/images-generations
            return SiliconFlowImageOptions.builder().model(model.getModel())
                    .height(draw.getHeight()).width(draw.getWidth())
                    .build();
        }  else if (ObjUtil.equal(model.getPlatform(), AiPlatformEnum.STABLE_DIFFUSION.getPlatform())) {
            // https://platform.stability.ai/docs/api-reference#tag/SDXL-and-SD1.6/operation/textToImage
            // https://platform.stability.ai/docs/api-reference#tag/Text-to-Image/operation/textToImage
            return StabilityAiImageOptions.builder().model(model.getModel())
                    .height(draw.getHeight()).width(draw.getWidth())
                    .seed(Long.valueOf(draw.getOptions().get("seed")))
                    .cfgScale(Float.valueOf(draw.getOptions().get("scale")))
                    .steps(Integer.valueOf(draw.getOptions().get("steps")))
                    .sampler(String.valueOf(draw.getOptions().get("sampler")))
                    .stylePreset(String.valueOf(draw.getOptions().get("stylePreset")))
                    .clipGuidancePreset(String.valueOf(draw.getOptions().get("clipGuidancePreset")))
                    .build();
        } else if (ObjUtil.equal(model.getPlatform(), AiPlatformEnum.TONG_YI.getPlatform())) {
            return DashScopeImageOptions.builder()
                    .model(model.getModel()).n(1)
                    .height(draw.getHeight()).width(draw.getWidth())
                    .build();
        }
        throw new IllegalArgumentException("不支持的 AI 平台：" + model.getPlatform());
    }

    @Override
    public void deleteImageMy(Long id, Long userId) {
        // 1. 校验是否存在
        AiImageDO image = validateImageExists(id);
        if (ObjUtil.notEqual(image.getUserId(), userId)) {
            throw exception(IMAGE_NOT_EXISTS);
        }
        // 2. 删除记录
        imageMapper.deleteById(id);
    }

    @Override
    public PageResult<AiImageDO> getImagePage(AiImagePageReqVO pageReqVO) {
        return imageMapper.selectPage(pageReqVO);
    }

    @Override
    public void updateImage(AiImageUpdateReqVO updateReqVO) {
        // 1. 校验存在
        validateImageExists(updateReqVO.getId());
        // 2. 更新发布状态
        imageMapper.updateById(BeanUtils.toBean(updateReqVO, AiImageDO.class));
    }

    @Override
    public void deleteImage(Long id) {
        // 1. 校验存在
        validateImageExists(id);
        // 2. 删除
        imageMapper.deleteById(id);
    }

    private AiImageDO validateImageExists(Long id) {
        AiImageDO image = imageMapper.selectById(id);
        if (image == null) {
            throw exception(IMAGE_NOT_EXISTS);
        }
        return image;
    }

    // ================ 谷歌 Gemini 生图（支持多参考图） ================

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Long generateImage(Long userId, AiImageGenerateReqVO generateReqVO) {
        try {
            return doGenerateImage(userId, generateReqVO);
        } catch (ServiceException ex) {
            // 业务异常，原样抛出（错误码已经在 ex 里）
            throw ex;
        } catch (Exception ex) {
            // 非预期异常：打印堆栈，并转为可读的业务错误，便于前端/联调定位
            // 不输出完整请求，避免图片 URL、提示词或扩展参数进入错误日志。
            log.error("[generateImage][user({}) 生图提交异常]", userId, ex);
            throw exception(IMAGE_GENERATE_FAIL, StrUtil.blankToDefault(ex.getMessage(), ex.getClass().getSimpleName()));
        }
    }

    private Long doGenerateImage(Long userId, AiImageGenerateReqVO generateReqVO) {
        // 1. 校验模型
        AiModelDO model = modelService.validateModel(generateReqVO.getModelId());
        if (!java.util.Set.of(AiPlatformEnum.GEMINI.getPlatform(),
                AiPlatformEnum.RUNNING_HUB.getPlatform(),
                AiPlatformEnum.DOU_BAO.getPlatform()).contains(model.getPlatform())) {
            throw exception(IMAGE_PLATFORM_NOT_SUPPORT, model.getName(), model.getPlatform());
        }
        // 2.1 校验单次请求的图片数量（谷歌限制最多 14 张）：
        //     - 多原图：每张原图单独成组，单组 = 1 张原图 + 全部参考图
        //     - 无原图 / 单原图：原图与参考图合并为一次请求
        List<String> originalImages = generateReqVO.getOriginalImages();
        List<String> referenceImages = generateReqVO.getReferenceImages();
        int requestImageCount = CollUtil.size(originalImages) > 1
                ? 1 + CollUtil.size(referenceImages)
                : CollUtil.size(originalImages) + CollUtil.size(referenceImages);
        if (requestImageCount > GeminiImageApi.MAX_REFERENCE_IMAGES) {
            throw exception(IMAGE_REFERENCE_TOO_MANY, GeminiImageApi.MAX_REFERENCE_IMAGES);
        }
        // 2.2 解析输出尺寸：size 优先，其次 aspectRatio + imageSize
        AiImageGenerationRequest request = AiImageGenerationRequest.of(generateReqVO);
        String aspectRatio = request.aspectRatio();
        String imageSize = request.imageSize();
        int numImages = request.numImages();
        // 2.3 换算实际像素宽高（ai_image 的 width/height 是 NOT NULL 列，必须赋值）
        int[] pixels = GeminiImageSizes.toPixels(aspectRatio, imageSize);

        // 3. 保存数据库
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("aspectRatio", aspectRatio);
        options.put("imageSize", imageSize);
        options.put("numImages", numImages);
        if (CollUtil.isNotEmpty(generateReqVO.getOptions())) {
            options.putAll(generateReqVO.getOptions());
        }
        AiImageDO image = BeanUtils.toBean(generateReqVO, AiImageDO.class).setUserId(userId)
                .setPlatform(model.getPlatform()).setModelId(model.getId()).setModel(model.getModel())
                .setPublicStatus(false).setStatus(AiImageStatusEnum.IN_PROGRESS.getStatus())
                .setWidth(pixels[0]).setHeight(pixels[1])
                .setOriginalImages(originalImages).setReferenceImages(referenceImages).setOptions(options);
        // 4. 独立事务原子保存批次、提交身份、执行计划和预占；代理返回时已经提交。
        AiImageGenerationSubmissionService.Submission submission = generationSubmissionService.submit(image, request);
        if (!submission.created() || submission.worker()) {
            // 包括唯一键并发竞争命中：不得再次派发或预占。
            return submission.imageId();
        }
        Long billingOrderId = submission.billingOrderId();
        try {
            if (ObjUtil.notEqual(model.getPlatform(), AiPlatformEnum.GEMINI.getPlatform())) {
                throw new IllegalStateException("当前模型平台需通过 Image Worker 通道执行，请检查 Worker 配置");
            }
            // 5. 异步生成，后续前端通过返回的 id 进行轮询结果
            getSelf().executeGenerateImage(image, generateReqVO, model, aspectRatio, imageSize, numImages, billingOrderId);
        } catch (Exception submitEx) {
            try {
                billingService.releaseRemaining(billingOrderId);
            } catch (Exception releaseEx) {
                log.error("[generateImage][order({}) 提交失败后释放预占失败]", billingOrderId, releaseEx);
                submitEx.addSuppressed(releaseEx);
            }
            imageMapper.updateById(new AiImageDO().setId(image.getId()).setBillingOrderId(billingOrderId)
                    .setStatus(AiImageStatusEnum.FAIL.getStatus()).setFinishTime(LocalDateTime.now())
                    .setErrorMessage("任务提交失败：" + StrUtil.maxLength(submitEx.getMessage(), 450)));
            throw submitEx;
        }
        return image.getId();
    }

    /**
     * 解析输出尺寸：size 填写时优先按它推导，否则校验 aspectRatio + imageSize
     */
    static String[] resolveAspectRatioAndSize(AiImageGenerateReqVO reqVO) {
        if (StrUtil.isNotBlank(reqVO.getSize())) {
            return GeminiImageSizes.convert(reqVO.getSize());
        }
        return new String[]{GeminiImageSizes.normalizeAspectRatio(reqVO.getAspectRatio()),
                GeminiImageSizes.normalizeImageSize(reqVO.getImageSize())};
    }

    @Async
    public void executeGenerateImage(AiImageDO image, AiImageGenerateReqVO reqVO, AiModelDO model,
                                    String aspectRatio, String imageSize, int numImages, Long billingOrderId) {
        int itemNo = 0;
        List<String> picUrls = new ArrayList<>();
        try {
            // 1. 构建图片分组：多原图时每张原图单独成组（避免多张原图被模型混合），每组 = 1 张原图 + 全部参考图
            List<List<String>> imageGroups = buildImageGroups(reqVO.getOriginalImages(), reqVO.getReferenceImages());

            // 2. 逐组、逐张调用 API
            GeminiImageApi api = modelService.getGeminiImageApi(model.getId());
            for (List<String> imageGroup : imageGroups) {
                GeminiImageApi.GenerateContentRequest request = buildGenerateRequest(
                        reqVO.getPrompt(), imageGroup, aspectRatio, imageSize);
                for (int i = 0; i < numImages; i++) {
                    try {
                        GeminiImageApi.GenerateContentResponse response = api.generateContent(model.getModel(), request);
                        // 2.1 处理内容被安全策略拦截、或返回为空的情况
                        GeminiImageApi.Content content = response.getFirstContent();
                        if (content == null || CollUtil.isEmpty(content.getParts())) {
                            throw new IllegalArgumentException(buildBlockedMessage(response));
                        }
                        // 2.2 提取 base64 图片，上传到文件服务
                        boolean persisted = false;
                        for (GeminiImageApi.Part part : content.getParts()) {
                            if (part.getInlineData() == null || StrUtil.isBlank(part.getInlineData().getData())) {
                                continue;
                            }
                            picUrls.add(fileApi.createFile(Base64.decode(part.getInlineData().getData())));
                            persisted = true;
                        }
                        if (!persisted) {
                            throw new IllegalArgumentException("生成结果为空");
                        }
                        billingService.settleItem(billingOrderId, itemNo);
                        itemNo++;
                    } catch (Exception itemEx) {
                        throw itemEx;
                    }
                }
            }
            if (CollUtil.isEmpty(picUrls)) {
                throw new IllegalArgumentException("生成结果为空");
            }

            // 3. 更新数据库：picUrl 冗余第一张，兼容旧逻辑
            imageMapper.updateById(new AiImageDO().setId(image.getId())
                    .setStatus(AiImageStatusEnum.SUCCESS.getStatus()).setPicUrl(picUrls.get(0))
                    .setPicUrls(picUrls).setFinishTime(LocalDateTime.now()));
            log.info("[executeGenerateImage][image({}) 生成成功，共 {} 张]", image.getId(), picUrls.size());
        } catch (Exception ex) {
            log.error("[executeGenerateImage][image({}) 生成异常]", image, ex);
            try {
                billingService.releaseRemaining(billingOrderId);
            } catch (Exception releaseEx) {
                // 保留异常与原始冻结数据，由对账页暴露差异，不直接改余额抹平。
                log.error("[executeGenerateImage][order({}) 释放剩余预占失败]", billingOrderId, releaseEx);
            }
            imageMapper.updateById(new AiImageDO().setId(image.getId())
                    .setStatus(AiImageStatusEnum.FAIL.getStatus())
                    .setPicUrls(picUrls).setPicUrl(picUrls.isEmpty() ? null : picUrls.get(0))
                    .setErrorMessage(StrUtil.maxLength(ex.getMessage(), 500))
                    .setFinishTime(LocalDateTime.now()));
        }
    }

    /**
     * 构建图片分组
     *
     * 1. 多原图：每张原图单独成组（避免多张原图被模型混合），每组 = 1 张原图 + 全部参考图
     * 2. 无原图 / 单原图：原图与参考图合并为一次请求
     */
    static List<List<String>> buildImageGroups(List<String> originalImages, List<String> referenceImages) {
        List<String> originals = CollUtil.emptyIfNull(originalImages);
        List<String> references = CollUtil.emptyIfNull(referenceImages);
        List<List<String>> groups = new ArrayList<>();
        if (originals.size() > 1) {
            for (String originalImage : originals) {
                List<String> group = new ArrayList<>();
                group.add(originalImage);
                group.addAll(references);
                groups.add(group);
            }
            return groups;
        }
        List<String> group = new ArrayList<>(originals);
        group.addAll(references);
        groups.add(group);
        return groups;
    }

    /**
     * 构建谷歌调用请求：提示词 + 图片列表（原图/参考图一起传入，谷歌只有一个图片列表）
     */
    private static GeminiImageApi.GenerateContentRequest buildGenerateRequest(String prompt, List<String> imageUrls,
                                                                             String aspectRatio, String imageSize) {
        List<GeminiImageApi.Part> parts = new ArrayList<>();
        parts.add(GeminiImageApi.Part.text(prompt));
        for (String imageUrl : imageUrls) {
            byte[] content = HttpUtil.downloadBytes(imageUrl);
            parts.add(GeminiImageApi.Part.inlineData(getImageMimeType(imageUrl), Base64.encode(content)));
        }
        GeminiImageApi.ImageConfig imageConfig = new GeminiImageApi.ImageConfig();
        imageConfig.setAspectRatio(aspectRatio);
        imageConfig.setImageSize(imageSize);
        GeminiImageApi.GenerationConfig generationConfig = new GeminiImageApi.GenerationConfig();
        generationConfig.setResponseModalities(Arrays.asList("TEXT", "IMAGE"));
        generationConfig.setImageConfig(imageConfig);
        GeminiImageApi.GenerateContentRequest request = new GeminiImageApi.GenerateContentRequest();
        request.setContents(Collections.singletonList(GeminiImageApi.Content.of("user", parts)));
        request.setGenerationConfig(generationConfig);
        return request;
    }

    /**
     * 构建内容被拦截时的友好提示
     */
    private static String buildBlockedMessage(GeminiImageApi.GenerateContentResponse response) {
        GeminiImageApi.PromptFeedback feedback = response.getPromptFeedback();
        if (feedback != null && StrUtil.isNotBlank(feedback.getBlockReason())) {
            return StrUtil.format("内容被谷歌安全策略拦截，原因：{}-{}", feedback.getBlockReason(),
                    StrUtil.blankToDefault(feedback.getBlockReasonMessage(), ""));
        }
        return "生成结果为空，可能是内容被安全策略拦截，请尝试调整提示词或参考图";
    }

    /**
     * 根据参考图地址后缀，推断 MIME 类型
     */
    private static String getImageMimeType(String imageUrl) {
        // 去掉 query 参数，避免 xxx.png?sign=xxx 这类地址判断失败
        String url = imageUrl == null ? "" : imageUrl;
        int questionIndex = url.indexOf('?');
        if (questionIndex > -1) {
            url = url.substring(0, questionIndex);
        }
        url = url.toLowerCase(Locale.ROOT);
        if (url.endsWith(".png")) {
            return "image/png";
        }
        if (url.endsWith(".webp")) {
            return "image/webp";
        }
        if (url.endsWith(".gif")) {
            return "image/gif";
        }
        return "image/jpeg";
    }

    // ================ midjourney 专属 ================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long midjourneyImagine(Long userId, AiMidjourneyImagineReqVO drawReqVO) {
        // 1. 校验模型
        AiModelDO model = modelService.validateModel(drawReqVO.getModelId());
        Assert.equals(model.getPlatform(), AiPlatformEnum.MIDJOURNEY.getPlatform(), "平台不匹配");
        MidjourneyApi midjourneyApi = modelService.getMidjourneyApi(model.getId());

        // 2. 保存数据库
        AiImageDO image = BeanUtils.toBean(drawReqVO, AiImageDO.class).setUserId(userId).setPublicStatus(false)
                .setStatus(AiImageStatusEnum.IN_PROGRESS.getStatus())
                .setPlatform(AiPlatformEnum.MIDJOURNEY.getPlatform()).setModelId(model.getId()).setModel(model.getName());
        imageMapper.insert(image);

        // 3. 调用 Midjourney Proxy 提交任务
        List<String> base64Array = StrUtil.isBlank(drawReqVO.getReferImageUrl()) ? null :
                Collections.singletonList("data:image/jpeg;base64,".concat(Base64.encode(HttpUtil.downloadBytes(drawReqVO.getReferImageUrl()))));
        MidjourneyApi.ImagineRequest imagineRequest = new MidjourneyApi.ImagineRequest(
                base64Array, drawReqVO.getPrompt(),null,
                MidjourneyApi.ImagineRequest.buildState(drawReqVO.getWidth(),
                        drawReqVO.getHeight(), drawReqVO.getVersion(), model.getModel()));
        MidjourneyApi.SubmitResponse imagineResponse = midjourneyApi.imagine(imagineRequest);

        // 4.1 情况一【失败】：抛出业务异常
        if (!MidjourneyApi.SubmitCodeEnum.SUCCESS_CODES.contains(imagineResponse.code())) {
            String description = imagineResponse.description().contains("quota_not_enough") ?
                    "账户余额不足" : imagineResponse.description();
            throw exception(IMAGE_MIDJOURNEY_SUBMIT_FAIL, description);
        }

        // 4.2 情况二【成功】：更新 taskId 和参数
        imageMapper.updateById(new AiImageDO().setId(image.getId())
                .setTaskId(imagineResponse.result()).setOptions(BeanUtil.beanToMap(drawReqVO)));
        return image.getId();
    }

    @Override
    public Integer midjourneySync() {
        // 1.1 获取 Midjourney 平台，状态在 “进行中” 的 image
        List<AiImageDO> images = imageMapper.selectListByStatusAndPlatform(
                AiImageStatusEnum.IN_PROGRESS.getStatus(), AiPlatformEnum.MIDJOURNEY.getPlatform());
        if (CollUtil.isEmpty(images)) {
            return 0;
        }
        // 1.2 调用 Midjourney Proxy 获取任务进展
        MidjourneyApi midjourneyApi = modelService.getMidjourneyApi(images.get(0).getModelId());
        List<MidjourneyApi.Notify> taskList = midjourneyApi.getTaskList(convertSet(images, AiImageDO::getTaskId));
        Map<String, MidjourneyApi.Notify> taskMap = convertMap(taskList, MidjourneyApi.Notify::id);

        // 2. 逐个处理，更新进展
        int count = 0;
        for (AiImageDO image : images) {
            MidjourneyApi.Notify notify = taskMap.get(image.getTaskId());
            if (notify == null) {
                log.error("[midjourneySync][image({}) 查询不到进展]", image);
                continue;
            }
            count++;
            updateMidjourneyStatus(image, notify);
        }
        return count;
    }

    @Override
    public void midjourneyNotify(MidjourneyApi.Notify notify) {
        // 1. 校验 image 存在
        AiImageDO image = imageMapper.selectByTaskId(notify.id());
        if (image == null) {
            log.warn("[midjourneyNotify][回调任务({}) 不存在]", notify.id());
            return;
        }
        // 2. 更新状态
        updateMidjourneyStatus(image, notify);
    }

    private void updateMidjourneyStatus(AiImageDO image, MidjourneyApi.Notify notify) {
        // 1. 转换状态
        Integer status = null;
        LocalDateTime finishTime = null;
        if (StrUtil.isNotBlank(notify.status())) {
            MidjourneyApi.TaskStatusEnum taskStatusEnum = MidjourneyApi.TaskStatusEnum.valueOf(notify.status());
            if (MidjourneyApi.TaskStatusEnum.SUCCESS == taskStatusEnum) {
                status = AiImageStatusEnum.SUCCESS.getStatus();
                finishTime = LocalDateTime.now();
            } else if (MidjourneyApi.TaskStatusEnum.FAILURE == taskStatusEnum) {
                status = AiImageStatusEnum.FAIL.getStatus();
                finishTime = LocalDateTime.now();
            }
        }

        // 2. 上传图片
        String picUrl = null;
        if (StrUtil.isNotBlank(notify.imageUrl())) {
            try {
                picUrl = fileApi.createFile(HttpUtil.downloadBytes(notify.imageUrl()));
            } catch (Exception e) {
                picUrl = notify.imageUrl();
                log.warn("[updateMidjourneyStatus][图片({}) 地址({}) 上传失败]", image.getId(), notify.imageUrl(), e);
            }
        }

        // 3. 更新 image 状态
        imageMapper.updateById(new AiImageDO().setId(image.getId()).setStatus(status)
                .setPicUrl(picUrl).setButtons(notify.buttons()).setErrorMessage(notify.failReason())
                .setFinishTime(finishTime));
    }

    @Override
    public Long midjourneyAction(Long userId, AiMidjourneyActionReqVO reqVO) {
        // 1.1 检查 image
        AiImageDO image = validateImageExists(reqVO.getId());
        if (ObjUtil.notEqual(userId, image.getUserId())) {
            throw exception(IMAGE_NOT_EXISTS);
        }
        MidjourneyApi midjourneyApi = modelService.getMidjourneyApi(image.getModelId());
        // 1.2 检查 customId
        MidjourneyApi.Button button = CollUtil.findOne(image.getButtons(),
                buttonX -> buttonX.customId().equals(reqVO.getCustomId()));
        if (button == null) {
            throw exception(IMAGE_CUSTOM_ID_NOT_EXISTS);
        }

        // 2. 调用 Midjourney Proxy 提交任务
        MidjourneyApi.SubmitResponse actionResponse = midjourneyApi.action(
                new MidjourneyApi.ActionRequest(button.customId(), image.getTaskId(), null));
        if (!MidjourneyApi.SubmitCodeEnum.SUCCESS_CODES.contains(actionResponse.code())) {
            String description = actionResponse.description().contains("quota_not_enough") ?
                    "账户余额不足" : actionResponse.description();
            throw exception(IMAGE_MIDJOURNEY_SUBMIT_FAIL, description);
        }

        // 3. 新增 image 记录
        AiImageDO newImage = new AiImageDO().setUserId(image.getUserId()).setPublicStatus(false).setPrompt(image.getPrompt())
                .setStatus(AiImageStatusEnum.IN_PROGRESS.getStatus())
                .setPlatform(AiPlatformEnum.MIDJOURNEY.getPlatform())
                .setModel(image.getModel()).setWidth(image.getWidth()).setHeight(image.getHeight())
                .setOptions(image.getOptions()).setTaskId(actionResponse.result());
        imageMapper.insert(newImage);
        return newImage.getId();
    }

    /**
     * 获得自身的代理对象，解决 AOP 生效问题
     *
     * @return 自己
     */
    private AiImageServiceImpl getSelf() {
        return SpringUtil.getBean(getClass());
    }

}
