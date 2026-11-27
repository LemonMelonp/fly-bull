package cn.iocoder.yudao.module.ai.service.billing;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingItemDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingLedgerDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingOrderDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingPriceDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingVideoPriceDO;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingAccountMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingPriceMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingVideoPriceMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingItemMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingLedgerMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingOrderMapper;
import cn.iocoder.yudao.module.ai.enums.billing.AiBillingItemStatusEnum;
import cn.iocoder.yudao.module.ai.enums.billing.AiBillingOrderStatusEnum;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** AI 点数计费服务实现，使用平台统一配置的生图单价。 */
@Service
public class AiBillingServiceImpl implements AiBillingService {

    @Resource
    private AiBillingAccountMapper accountMapper;
    @Resource
    private AiBillingOrderMapper orderMapper;
    @Resource
    private AiBillingItemMapper itemMapper;
    @Resource
    private AiBillingLedgerMapper ledgerMapper;
    @Resource
    private AiBillingPriceMapper priceMapper;
    @Resource
    private AiBillingVideoPriceMapper videoPriceMapper;

    @Override
    public AiBillingAccountDO getCurrentAccount() {
        return accountMapper.selectCurrent();
    }

    @Override
    public Map<Long, AiBillingAccountDO> getAccounts(List<Long> tenantIds) {
        if (tenantIds == null || tenantIds.isEmpty()) {
            return new HashMap<>();
        }
        List<AiBillingAccountDO> accountList = TenantUtils.executeIgnore(() ->
                accountMapper.selectList(new LambdaQueryWrapper<AiBillingAccountDO>()
                        .in(AiBillingAccountDO::getTenantId, tenantIds)));
        Map<Long, AiBillingAccountDO> accounts = new HashMap<>();
        accountList.forEach(account -> accounts.put(account.getTenantId(), account));
        return accounts;
    }

    @Override
    public int getUnitPrice(String imageSize) {
        AiBillingPriceDO price = priceMapper.selectByImageSize(normalizeImageSize(imageSize));
        if (price == null) {
            throw new IllegalArgumentException("未配置 " + imageSize + " 生图价格");
        }
        return price.getPoints();
    }

    @Override
    public List<AiBillingPriceDO> getPrices() {
        return priceMapper.selectList(new LambdaQueryWrapper<AiBillingPriceDO>()
            .orderByAsc(AiBillingPriceDO::getImageSize));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePrice(String imageSize, int points) {
        if (points <= 0) {
            throw new IllegalArgumentException("点数必须大于 0");
        }
        String normalized = normalizeImageSize(imageSize);
        AiBillingPriceDO price = priceMapper.selectByImageSize(normalized);
        if (price == null) {
            throw new IllegalArgumentException("不支持的图片尺寸：" + imageSize);
        }
        priceMapper.updateById(new AiBillingPriceDO().setId(price.getId()).setPoints(points));
    }

    @Override
    public List<AiBillingVideoPriceDO> getVideoPrices() {
        return TenantUtils.executeIgnore(() -> videoPriceMapper.selectList(new LambdaQueryWrapper<AiBillingVideoPriceDO>()
            .orderByAsc(AiBillingVideoPriceDO::getModel, AiBillingVideoPriceDO::getMode,
                AiBillingVideoPriceDO::getResolution, AiBillingVideoPriceDO::getAspectRatio,
                AiBillingVideoPriceDO::getDuration)));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateVideoPrice(Long id, int points, boolean enabled) {
        if (points <= 0) throw new IllegalArgumentException("视频价格点数必须大于 0");
        AiBillingVideoPriceDO price = videoPriceMapper.selectById(id);
        if (price == null) throw new IllegalArgumentException("视频价格配置不存在");
        videoPriceMapper.updateById(new AiBillingVideoPriceDO().setId(id).setPoints(points).setEnabled(enabled));
    }

    @Override
    public int getVideoUnitPrice(String model, String mode, String resolution, String aspectRatio, int duration) {
        if (duration <= 0) throw new IllegalArgumentException("视频时长必须大于 0");
        AiBillingVideoPriceDO price = TenantUtils.executeIgnore(() -> videoPriceMapper.selectActive(model, mode, resolution,
            aspectRatio == null || aspectRatio.isBlank() ? "*" : aspectRatio, duration));
        if (price == null) throw new IllegalArgumentException("未配置匹配的视频价格");
        return price.getPoints();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void grantPoints(Long tenantId, int points, String remark) {
        if (points <= 0) {
            throw new IllegalArgumentException("发放点数必须大于 0");
        }
        TenantUtils.execute(tenantId, () -> {
            accountMapper.ensureAccount(tenantId);
            AiBillingAccountDO account = accountMapper.selectCurrentForUpdate();
            int before = account.getAvailablePoints();
            Math.addExact(before, points);
            accountMapper.addPoints(account.getId(), points);
            ledgerMapper.insert(new AiBillingLedgerDO().setAccountId(account.getId()).setType(10)
                    .setPoints(points).setAvailableBefore(before).setAvailableAfter(before + points)
                    .setFrozenBefore(account.getFrozenPoints()).setFrozenAfter(account.getFrozenPoints())
                    .setRemark(remark));
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long reserve(Long userId, Long imageId, Long modelId, String aspectRatio, String imageSize,
                        int itemCount) {
        if (itemCount <= 0) {
            throw new IllegalArgumentException("计费子项数量必须大于 0");
        }
        // 单次读取单价，避免管理员改价造成订单预占总额和子项金额不一致。
        String normalizedSize = normalizeImageSize(imageSize);
        int unitPoints = getUnitPrice(normalizedSize);
        int points = Math.multiplyExact(unitPoints, itemCount);
        AiBillingAccountDO account = accountMapper.selectCurrentForUpdate();
        if (account == null) {
            throw new ServiceException(1_040_005_006, "当前租户尚未开通 AI 点数账户");
        }
        if (accountMapper.reserve(account.getId(), points) == 0) {
            throw new ServiceException(1_040_005_007, "AI 点数不足，请联系管理员充值");
        }
        AiBillingOrderDO order = new AiBillingOrderDO().setUserId(userId).setImageId(imageId).setModelId(modelId)
                .setAspectRatio(aspectRatio).setImageSize(normalizedSize).setPlannedCount(itemCount)
                .setReservedPoints(points).setSettledPoints(0)
                .setStatus(AiBillingOrderStatusEnum.RESERVED.getStatus());
        orderMapper.insert(order);
        writeLedger(account, order.getId(), null, 20, points, -points, points, "生图任务预占");
        for (int i = 0; i < itemCount; i++) {
            itemMapper.insert(new AiBillingItemDO().setOrderId(order.getId()).setItemNo(i)
                    .setPoints(unitPoints).setStatus(AiBillingItemStatusEnum.RESERVED.getStatus()));
        }
        return order.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long reserveVideo(Long userId, Long videoId, Long modelId, String model, String mode,
                             String aspectRatio, String resolution, int duration) {
        int unitPoints = getVideoUnitPrice(model, mode, resolution,
                aspectRatio == null || aspectRatio.isBlank() ? "*" : aspectRatio, duration);
        AiBillingAccountDO account = accountMapper.selectCurrentForUpdate();
        if (account == null) throw new ServiceException(1_040_005_006, "当前租户尚未开通 AI 点数账户");
        if (accountMapper.reserve(account.getId(), unitPoints) == 0)
            throw new ServiceException(1_040_005_007, "AI 点数不足，请联系管理员充值");
        AiBillingOrderDO order = new AiBillingOrderDO().setUserId(userId).setVideoId(videoId)
                .setResourceType("VIDEO").setModelId(modelId).setAspectRatio(aspectRatio)
                .setImageSize(resolution).setPlannedCount(1).setReservedPoints(unitPoints).setSettledPoints(0)
                .setStatus(AiBillingOrderStatusEnum.RESERVED.getStatus());
        orderMapper.insert(order);
        writeLedger(account, order.getId(), null, 20, unitPoints, -unitPoints, unitPoints, "视频任务预占");
        itemMapper.insert(new AiBillingItemDO().setOrderId(order.getId()).setItemNo(0)
                .setPoints(unitPoints).setStatus(AiBillingItemStatusEnum.RESERVED.getStatus()));
        return order.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void settleItem(Long orderId, int itemNo) {
        AiBillingAccountDO account = getAccount();
        AiBillingItemDO item = getItem(orderId, itemNo);
        if (!AiBillingItemStatusEnum.RESERVED.getStatus().equals(item.getStatus())) {
            return;
        }
        if (accountMapper.settle(account.getId(), item.getPoints()) == 0) {
            throw new IllegalStateException("AI 点数结算失败，冻结点数不足");
        }
        itemMapper.updateById(new AiBillingItemDO().setId(item.getId()).setStatus(AiBillingItemStatusEnum.SETTLED.getStatus()));
        writeLedger(account, orderId, item.getId(), 30, item.getPoints(), 0, -item.getPoints(), "生图成功结算");
        refreshOrder(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void releaseItem(Long orderId, int itemNo) {
        AiBillingAccountDO account = getAccount();
        AiBillingItemDO item = getItem(orderId, itemNo);
        if (!AiBillingItemStatusEnum.RESERVED.getStatus().equals(item.getStatus())) {
            return;
        }
        if (accountMapper.release(account.getId(), item.getPoints()) == 0) {
            throw new IllegalStateException("AI 点数释放失败，冻结点数不足");
        }
        itemMapper.updateById(new AiBillingItemDO().setId(item.getId()).setStatus(AiBillingItemStatusEnum.RELEASED.getStatus()));
        writeLedger(account, orderId, item.getId(), 40, item.getPoints(), item.getPoints(), -item.getPoints(), "生图失败释放");
        refreshOrder(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void releaseRemaining(Long orderId) {
        AiBillingAccountDO account = getAccount();
        List<AiBillingItemDO> items = itemMapper.selectList(new LambdaQueryWrapper<AiBillingItemDO>()
                .eq(AiBillingItemDO::getOrderId, orderId).orderByAsc(AiBillingItemDO::getId).last("FOR UPDATE"));
        for (AiBillingItemDO item : items) {
            if (!AiBillingItemStatusEnum.RESERVED.getStatus().equals(item.getStatus())) continue;
            if (accountMapper.release(account.getId(), item.getPoints()) == 0) {
                throw new IllegalStateException("AI 点数释放失败，冻结点数不足");
            }
            itemMapper.updateById(new AiBillingItemDO().setId(item.getId())
                    .setStatus(AiBillingItemStatusEnum.RELEASED.getStatus()));
            writeLedger(account, orderId, item.getId(), 40, item.getPoints(), item.getPoints(), -item.getPoints(), "任务中止释放剩余预占");
            account.setAvailablePoints(account.getAvailablePoints() + item.getPoints());
            account.setFrozenPoints(account.getFrozenPoints() - item.getPoints());
        }
        refreshOrder(orderId);
    }

    private void writeLedger(AiBillingAccountDO account, Long orderId, Long itemId, int type,
                             int points, int availableDelta, int frozenDelta, String remark) {
        ledgerMapper.insert(new AiBillingLedgerDO().setAccountId(account.getId()).setOrderId(orderId)
                .setItemId(itemId).setType(type).setPoints(points)
                .setAvailableBefore(account.getAvailablePoints())
                .setAvailableAfter(Math.addExact(account.getAvailablePoints(), availableDelta))
                .setFrozenBefore(account.getFrozenPoints())
                .setFrozenAfter(Math.addExact(account.getFrozenPoints(), frozenDelta)).setRemark(remark));
    }

    private AiBillingItemDO getItem(Long orderId, int itemNo) {
        AiBillingItemDO item = itemMapper.selectOne(new LambdaQueryWrapper<AiBillingItemDO>()
            .eq(AiBillingItemDO::getOrderId, orderId).eq(AiBillingItemDO::getItemNo, itemNo).last("FOR UPDATE"));
        if (item == null) {
            throw new IllegalArgumentException("计费子项不存在");
        }
        return item;
    }

    private AiBillingAccountDO getAccount() {
        AiBillingAccountDO account = accountMapper.selectCurrentForUpdate();
        if (account == null) {
            throw new IllegalStateException("AI 点数账户不存在");
        }
        return account;
    }

    private void refreshOrder(Long orderId) {
        List<AiBillingItemDO> items = itemMapper.selectList(AiBillingItemDO::getOrderId, orderId);
        long reserved = items.stream().filter(item -> AiBillingItemStatusEnum.RESERVED.getStatus().equals(item.getStatus())).count();
        long settled = items.stream().filter(item -> AiBillingItemStatusEnum.SETTLED.getStatus().equals(item.getStatus())).count();
        Integer status = reserved > 0 ? (settled > 0 ? AiBillingOrderStatusEnum.PARTIAL_SUCCESS.getStatus()
                : AiBillingOrderStatusEnum.RESERVED.getStatus())
                : (settled > 0 ? AiBillingOrderStatusEnum.SUCCESS.getStatus() : AiBillingOrderStatusEnum.RELEASED.getStatus());
        orderMapper.updateById(new AiBillingOrderDO().setId(orderId).setSettledPoints(
                items.stream().filter(item -> AiBillingItemStatusEnum.SETTLED.getStatus().equals(item.getStatus()))
                        .mapToInt(AiBillingItemDO::getPoints).sum()).setStatus(status));
    }

    private static String normalizeImageSize(String imageSize) {
        String normalized = imageSize == null ? "" : imageSize.trim().toUpperCase();
        if (!"1K".equals(normalized) && !"2K".equals(normalized) && !"4K".equals(normalized)) {
            throw new IllegalArgumentException("不支持的图片尺寸：" + imageSize);
        }
        return normalized;
    }
}