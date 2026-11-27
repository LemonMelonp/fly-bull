package cn.iocoder.yudao.module.ai.api.asset;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationAssetDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationItemDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.infra.api.file.FileReferenceChecker;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.Objects;
import java.util.List;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AiBusinessAssetApiImpl implements AiBusinessAssetApi, FileReferenceChecker {
    private final AiImageGenerationAssetMapper assets;
    private final AiImageGenerationTaskMapper tasks;
    private final AiImageGenerationItemMapper items;

    @Override
    public Asset getOwnCompletedImage(Long assetId) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        Long user = SecurityFrameworkUtils.getLoginUserId();
        var asset = assets.selectById(assetId);
        if (user == null || asset == null || !Objects.equals(tenant, asset.getTenantId()))
            throw new IllegalArgumentException("资产不存在或无权访问");
        var task = tasks.selectById(asset.getTaskId());
        var item = items.selectById(asset.getItemId());
        if (task == null || item == null || !Objects.equals(tenant, task.getTenantId())
                || !Objects.equals(tenant, item.getTenantId())
                || !Objects.equals(task.getId(), item.getTaskId()))
            throw new IllegalArgumentException("资产不存在或无权访问");
        if (!"SUCCEEDED".equals(item.getExecutionStatus()))
            throw new IllegalArgumentException("生成子任务尚未成功");
        if (!"IMAGE".equals(asset.getAssetType()) || asset.getMimeType() == null
                || !asset.getMimeType().startsWith("image/"))
            throw new IllegalArgumentException("仅支持图片资产");
        if (asset.getFileId() == null)
            throw new IllegalArgumentException("历史资产缺少文件编号，请人工审核迁移后再收藏");
        return toAsset(asset, item.getStyleNo());
    }

        @Override
        public PageResult<Asset> pageOwnCompletedAssets(PageParam pageParam, String type,
                                 LocalDateTime[] createTime, String keyword) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        Long user = SecurityFrameworkUtils.getLoginUserId();
        if (user == null) return new PageResult<>(List.of(), 0L);
        // 资产库在租户内共享；成功子项无需等待同批其他子项完成。
        var taskIds = tasks.selectList(new LambdaQueryWrapper<AiImageGenerationTaskDO>()
            .eq(AiImageGenerationTaskDO::getTenantId, tenant))
            .stream().map(AiImageGenerationTaskDO::getId).toList();
        if (taskIds.isEmpty()) return new PageResult<>(List.of(), 0L);
        var completedItems = items.selectList(new LambdaQueryWrapper<AiImageGenerationItemDO>()
            .eq(AiImageGenerationItemDO::getTenantId, tenant)
            .in(AiImageGenerationItemDO::getTaskId, taskIds)
            .eq(AiImageGenerationItemDO::getExecutionStatus, "SUCCEEDED"));
        var itemIds = completedItems.stream().map(AiImageGenerationItemDO::getId).toList();
        if (itemIds.isEmpty()) return new PageResult<>(List.of(), 0L);
        // Collectors.toMap 不允许 value 为 null；历史子项可能尚未回填款号，使用 put 保留空款号。
        var styleNos = new java.util.HashMap<Long, String>();
        for (AiImageGenerationItemDO item : completedItems) {
            styleNos.putIfAbsent(item.getId(), item.getStyleNo());
        }
        var query = new LambdaQueryWrapper<AiImageGenerationAssetDO>()
            .eq(AiImageGenerationAssetDO::getTenantId, tenant)
            .in(AiImageGenerationAssetDO::getTaskId, taskIds)
            .in(AiImageGenerationAssetDO::getItemId, itemIds)
            .eq(AiImageGenerationAssetDO::getAssetType, "IMAGE")
            .likeRight(type != null && !type.trim().isEmpty(), AiImageGenerationAssetDO::getMimeType,
                type != null ? type.trim() : null)
            .between(createTime != null && createTime.length > 1 && createTime[0] != null && createTime[1] != null,
                AiImageGenerationAssetDO::getCreateTime, createTime != null ? createTime[0] : null,
                createTime != null && createTime.length > 1 ? createTime[1] : null)
            .and(keyword != null && !keyword.trim().isEmpty(), w -> w
                // 非 ASCII 关键词不可能匹配 hash，避免 ascii_bin 列与中文参数的字符集冲突。
                .like(keyword.trim().chars().allMatch(c -> c <= 0x7f),
                    AiImageGenerationAssetDO::getContentHash, keyword.trim())
                .or().like(AiImageGenerationAssetDO::getUrl, keyword.trim())
                .or().apply("CAST(id AS CHAR) LIKE {0}", "%" + keyword.trim() + "%")
                // 与 ClothingResourceService 的展示名称保持一致，支持全名和部分名称搜索。
                .or().apply("CONCAT({0}, id) LIKE {1}",
                    "生成资产-", "%" + keyword.trim() + "%"))
            .orderByDesc(AiImageGenerationAssetDO::getId);
        var page = assets.selectPage(pageParam, query);
        return new PageResult<>(page.getList().stream()
            .map(asset -> toAsset(asset, styleNos.get(asset.getItemId()))).toList(), page.getTotal());
        }

        private Asset toAsset(AiImageGenerationAssetDO asset, String styleNo) {
        return new Asset(asset.getId(), asset.getFileId(), asset.getUrl(), asset.getMimeType(),
            asset.getSizeBytes(), asset.getContentHash(), asset.getCreateTime(), styleNo);
        }

    @Override
    public boolean isReferenced(Long fileId) {
        return TenantUtils.executeIgnore(() -> assets.selectCount(new LambdaQueryWrapper<AiImageGenerationAssetDO>()
                .eq(AiImageGenerationAssetDO::getFileId, fileId)) > 0);
    }
}