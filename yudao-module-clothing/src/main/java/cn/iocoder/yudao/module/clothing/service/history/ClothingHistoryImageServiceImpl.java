package cn.iocoder.yudao.module.clothing.service.history;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImagePageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.history.vo.ClothingHistoryImageDownloadReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskNodeRecordDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingMaterialDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskNodeRecordMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.ClothingMaterialMapper;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationAssetDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationItemDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationAssetMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationItemMapper;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.service.file.FileService;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
@RequiredArgsConstructor
public class ClothingHistoryImageServiceImpl implements ClothingHistoryImageService {
    private static final Set<String> IMAGE_TYPES = Set.of("aiPlanImages", "modelImages", "clothingImages",
            "backgroundImages", "propImages", "mainReferenceImages", "otherReferenceImages", "stillLifeImages",
            "shootingImages");
    private final ClothingTaskMapper taskMapper;
    private final ClothingTaskNodeRecordMapper recordMapper;
    private final ClothingMaterialMapper materialMapper;
    private final AiImageGenerationItemMapper itemMapper;
    private final AiImageGenerationAssetMapper assetMapper;
    private final FileMapper fileMapper;
    private final FileService fileService;
    @jakarta.annotation.Resource
    private cn.iocoder.yudao.module.bpm.service.task.BpmApprovedStyleOutputService approvedStyleOutputService;

    @Override
    public PageResult<ClothingHistoryImageRespVO> page(ClothingHistoryImagePageReqVO reqVO) {
        List<ClothingHistoryImageRespVO> all = availableImages(reqVO);
        int from = (int) Math.min((long) (reqVO.getPageNo() - 1) * reqVO.getPageSize(), all.size());
        int to = Math.min(from + reqVO.getPageSize(), all.size());
        return new PageResult<>(all.subList(from, to), (long) all.size());
    }

    private List<ClothingHistoryImageRespVO> availableImages(ClothingHistoryImagePageReqVO reqVO) {
        if ("APPROVED_RETOUCH".equals(reqVO.getMode())) return approvedRetouchImages(reqVO);
        if (reqVO.getMode() != null && !"ALL".equals(reqVO.getMode())) throw new IllegalArgumentException("历史图片模式不合法");
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        List<ClothingTaskDO> tasks = taskMapper.selectList(new LambdaQueryWrapper<ClothingTaskDO>()
                .eq(ClothingTaskDO::getTenantId, tenantId)
                .like(ClothingTaskDO::getStyleNo, reqVO.getStyleNo().trim()));
        Set<Long> businessIds = tasks.stream().map(ClothingTaskDO::getId).collect(Collectors.toSet());
        List<ClothingTaskNodeRecordDO> records = businessIds.isEmpty() ? List.of()
            : recordMapper.selectList(new LambdaQueryWrapper<ClothingTaskNodeRecordDO>()
                .eq(ClothingTaskNodeRecordDO::getTenantId, tenantId)
                .in(ClothingTaskNodeRecordDO::getBusinessId, businessIds)
                .orderByDesc(ClothingTaskNodeRecordDO::getOperateTime));
        List<ClothingHistoryImageRespVO> all = new ArrayList<>();
        Map<Long, ClothingTaskDO> taskMap = tasks.stream().collect(Collectors.toMap(ClothingTaskDO::getId, item -> item));
        Set<String> seen = new HashSet<>();
        records.forEach(record -> extract(record, taskMap.get(record.getBusinessId()), all, seen, reqVO.getKeyword()));
        List<ClothingMaterialDO> materials = materialMapper.selectList(new LambdaQueryWrapper<ClothingMaterialDO>()
            .eq(ClothingMaterialDO::getTenantId, tenantId)
            .eq(ClothingMaterialDO::getStyleNo, reqVO.getStyleNo().trim())
            .orderByDesc(ClothingMaterialDO::getId));
        for (ClothingMaterialDO material : materials) {
            if (material.getUrl() == null || material.getUrl().isBlank()
                || !matchesKeyword(reqVO.getKeyword(), material.getName(), material.getUrl())) continue;
            String key = "material|" + material.getId() + "|" + material.getUrl();
            if (!seen.add(key)) continue;
            ClothingHistoryImageRespVO vo = new ClothingHistoryImageRespVO();
            vo.setId(material.getId());
            vo.setStyleNo(material.getStyleNo());
            vo.setNodeKey("clothing_material");
            vo.setNodeName("素材库");
            vo.setOperateTime(material.getCreateTime());
            vo.setImageType("clothingImages");
            vo.setStyleName(material.getName());
            vo.setUrl(material.getUrl());
            all.add(vo);
        }
        List<AiImageGenerationItemDO> items = itemMapper.selectList(new LambdaQueryWrapper<AiImageGenerationItemDO>()
                .eq(AiImageGenerationItemDO::getTenantId, tenantId)
                .eq(AiImageGenerationItemDO::getStyleNo, reqVO.getStyleNo().trim())
                .eq(AiImageGenerationItemDO::getExecutionStatus, "SUCCEEDED")
                .orderByDesc(AiImageGenerationItemDO::getId));
        if (!items.isEmpty()) {
            Map<Long, AiImageGenerationItemDO> itemMap = items.stream()
                    .collect(Collectors.toMap(AiImageGenerationItemDO::getId, item -> item));
            Set<Long> itemIds = items.stream().map(AiImageGenerationItemDO::getId).collect(Collectors.toSet());
            List<AiImageGenerationAssetDO> assets = assetMapper.selectList(new LambdaQueryWrapper<AiImageGenerationAssetDO>()
                    .eq(AiImageGenerationAssetDO::getTenantId, tenantId)
                    .in(AiImageGenerationAssetDO::getItemId, itemIds)
                    .eq(AiImageGenerationAssetDO::getAssetType, "IMAGE")
                    .orderByDesc(AiImageGenerationAssetDO::getId));
            for (AiImageGenerationAssetDO asset : assets) {
                if (asset.getUrl() == null || asset.getUrl().isBlank()) continue;
                AiImageGenerationItemDO item = itemMap.get(asset.getItemId());
                String styleNo = item == null ? null : item.getStyleNo();
                // 与资源库展示名一致；子项仅保存款号，不臆造图片内容或款式名称。
                String displayName = "生成资产-" + asset.getId();
                if (!matchesKeyword(reqVO.getKeyword(), displayName, styleNo, asset.getUrl())) continue;
                String key = "ai-asset|" + asset.getId() + "|" + asset.getUrl();
                if (!seen.add(key)) continue;
                ClothingHistoryImageRespVO vo = new ClothingHistoryImageRespVO();
                vo.setId(asset.getId()); vo.setStyleNo(styleNo);
                vo.setNodeKey("ai_image_generation_asset"); vo.setNodeName("资产库");
                vo.setOperateTime(asset.getCreateTime()); vo.setImageType("aiPlanImages");
                vo.setStyleName(displayName); vo.setUrl(asset.getUrl());
                all.add(vo);
            }
        }
        all.sort(Comparator.comparing(ClothingHistoryImageRespVO::getOperateTime,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return all;
    }

    private List<ClothingHistoryImageRespVO> approvedRetouchImages(ClothingHistoryImagePageReqVO reqVO) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        String styleNo = reqVO.getStyleNo().trim();
        List<ClothingTaskDO> tasks = taskMapper.selectList(new LambdaQueryWrapper<ClothingTaskDO>()
                .eq(ClothingTaskDO::getTenantId, tenantId).eq(ClothingTaskDO::getStyleNo, styleNo));
        List<ClothingHistoryImageRespVO> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ClothingTaskDO task : tasks) {
            // 查询和内存两层约束，不能把子款号或其他租户的成果混入主款号。
            if (!Objects.equals(tenantId, task.getTenantId()) || !styleNo.equals(task.getStyleNo())) continue;
            for (var snapshot : approvedStyleOutputService.approvedRetouchHistory(task.getProcessInstanceId(), tenantId)) {
                Map<?, ?> value = (Map<?, ?>) snapshot.value();
                for (Object raw : (List<?>) value.get("items")) {
                    Map<?, ?> item = (Map<?, ?>) raw;
                    String name = Objects.toString(item.get("styleName"), "");
                    for (Object image : (List<?>) item.get("retouchedImages")) {
                        String url = (String) image;
                        if (!matchesKeyword(reqVO.getKeyword(), name, url)
                                || !seen.add(task.getId() + "|" + snapshot.nodeKey() + "|" + url)) continue;
                        ClothingHistoryImageRespVO row = new ClothingHistoryImageRespVO();
                        row.setId(task.getId()); row.setBusinessId(task.getId()); row.setStyleNo(styleNo);
                        row.setNodeKey(snapshot.nodeKey()); row.setNodeName(snapshot.nodeName());
                        row.setOperateTime(snapshot.completedAt().toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime());
                        row.setImageType("retouchedImages"); row.setStyleName(name); row.setUrl(url);
                        result.add(row);
                    }
                }
            }
        }
        result.sort(Comparator.comparing(ClothingHistoryImageRespVO::getOperateTime).reversed());
        return result;
    }

    @Override
    public byte[] download(ClothingHistoryImageDownloadReqVO reqVO) throws Exception {
        String styleNo = reqVO.getStyleNo().trim();
        ClothingHistoryImagePageReqVO pageReq = new ClothingHistoryImagePageReqVO();
        pageReq.setStyleNo(styleNo);
        pageReq.setMode(reqVO.getMode());
        // 下载按相同模式重新获取完整候选，不受列表页大小限制。
        List<ClothingHistoryImageRespVO> available = availableImages(pageReq);
        Set<String> availableKeys = available.stream().map(this::downloadKey).collect(Collectors.toSet());
        List<ClothingHistoryImageRespVO> selected = reqVO.getItems().stream().map(item -> {
            ClothingHistoryImageRespVO row = new ClothingHistoryImageRespVO();
            row.setId(item.getId()); row.setNodeKey(item.getNodeKey());
            row.setImageType(item.getImageType()); row.setUrl(item.getUrl());
            row.setStyleNo(styleNo);
            return row;
        }).toList();
        if (selected.size() > 200) throw new IllegalArgumentException("一次最多下载200张图片");
        for (ClothingHistoryImageRespVO row : selected) {
            if (!availableKeys.contains(downloadKey(row)))
                throw new IllegalArgumentException("存在无权下载或已失效的历史图片");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            int index = 0;
            for (ClothingHistoryImageRespVO row : selected) {
                FileDO file = fileMapper.selectOne(new LambdaQueryWrapper<FileDO>()
                        .eq(FileDO::getUrl, row.getUrl()).orderByDesc(FileDO::getId).last("LIMIT 1"));
                // 不再限制图片大小，4K 原图按文件库原始字节输出，不做压缩或缩放。
                if (file == null
                        || file.getType() == null || !Set.of("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif").contains(file.getType()))
                    throw new IllegalArgumentException("图片未登记在系统文件库或文件类型不受支持");
                byte[] content = fileService.getFileContent(file.getConfigId(), file.getPath());
                if (content == null) throw new IllegalArgumentException("图片读取失败");
                String ext = switch (file.getType()) { case "image/jpeg" -> ".jpg"; case "image/png" -> ".png"; case "image/webp" -> ".webp"; case "image/gif" -> ".gif"; default -> ".avif"; };
                zip.putNextEntry(new ZipEntry((index + 1) + ext));
                zip.write(content); zip.closeEntry(); index++;
            }
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(JsonUtils.toJsonString(Map.of("styleNo", styleNo, "imageCount", selected.size())).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private boolean matchesKeyword(String keyword, String... values) {
        if (keyword == null || keyword.isBlank()) return true;
        String text = keyword.trim();
        return Arrays.stream(values).anyMatch(value -> value != null && value.contains(text));
    }

    private String downloadKey(ClothingHistoryImageRespVO row) {
        return Objects.toString(row.getId(), "") + "|" + Objects.toString(row.getNodeKey(), "") + "|"
                + Objects.toString(row.getImageType(), "") + "|" + row.getUrl();
    }

    private void extract(ClothingTaskNodeRecordDO record, ClothingTaskDO task,
                         List<ClothingHistoryImageRespVO> result, Set<String> seen, String keyword) {
        collectStyles(record.getFormVariables(), record, task, result, seen, keyword);
    }

    private void collectStyles(Object raw, ClothingTaskNodeRecordDO record, ClothingTaskDO task,
                               List<ClothingHistoryImageRespVO> result, Set<String> seen, String keyword) {
        if (raw instanceof Map<?, ?> map) {
            Object stylesValue = map.get("styles");
            if (stylesValue instanceof List<?> styles) {
                extractStyles(styles, record, task, result, seen, keyword);
                return;
            }
            for (Object value : map.values()) collectStyles(value, record, task, result, seen, keyword);
        } else if (raw instanceof List<?> list) {
            for (Object value : list) collectStyles(value, record, task, result, seen, keyword);
        }
    }

    private void extractStyles(List<?> styles, ClothingTaskNodeRecordDO record, ClothingTaskDO task,
                               List<ClothingHistoryImageRespVO> result, Set<String> seen, String keyword) {
        for (Object style : styles) {
            if (!(style instanceof Map<?, ?> styleMap)) continue;
            String styleName = Objects.toString(styleMap.get("styleName"), "");
            for (String imageType : IMAGE_TYPES) {
                Object images = styleMap.get(imageType);
                if (!(images instanceof List<?> imageList)) continue;
                for (Object image : imageList) {
                    String url = Objects.toString(image, "");
                        if (url.isBlank() || !matchesKeyword(keyword, styleName, url)) continue;
                        String key = record.getId() + "|" + imageType + "|" + url;
                        if (!seen.add(key)) continue;
                    ClothingHistoryImageRespVO vo = new ClothingHistoryImageRespVO();
                    vo.setId(record.getId()); vo.setBusinessId(record.getBusinessId());
                    vo.setStyleNo(task == null ? null : task.getStyleNo());
                    vo.setNodeKey(record.getNodeKey()); vo.setNodeName(record.getNodeName());
                    vo.setOperateTime(record.getOperateTime()); vo.setImageType(imageType);
                    vo.setStyleName(styleName); vo.setUrl(url); result.add(vo);
                }
            }
        }
    }
}