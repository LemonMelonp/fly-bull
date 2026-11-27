package cn.iocoder.yudao.module.ai.service.billing;

import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingPriceDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingVideoPriceDO;

import java.util.List;
import java.util.Map;

/** AI 点数计费服务。 */
public interface AiBillingService {

    /** 查询当前租户 AI 点数账户。 */
    AiBillingAccountDO getCurrentAccount();

    /** 批量查询指定租户的 AI 点数账户。 */
    Map<Long, AiBillingAccountDO> getAccounts(List<Long> tenantIds);

    /** 查询单次生图报价。 */
    int getUnitPrice(String imageSize);

    /** 查询生图价格配置。 */
    List<AiBillingPriceDO> getPrices();

    /** 修改生图价格配置。 */
    void updatePrice(String imageSize, int points);

    List<AiBillingVideoPriceDO> getVideoPrices();

    void updateVideoPrice(Long id, int points, boolean enabled);

    int getVideoUnitPrice(String model, String mode, String resolution, String aspectRatio, int duration);

    /** 管理员向指定租户发放点数。 */
    void grantPoints(Long tenantId, int points, String remark);

    /** 创建订单并预占点数，返回计费订单编号。 */
    Long reserve(Long userId, Long imageId, Long modelId, String aspectRatio, String imageSize, int itemCount);

    Long reserveVideo(Long userId, Long videoId, Long modelId, String model, String mode,
                      String aspectRatio, String resolution, int duration);

    /** 结算一个已成功持久化的子项。重复调用必须幂等。 */
    void settleItem(Long orderId, int itemNo);

    /** 释放一个明确失败的子项。重复调用必须幂等。 */
    void releaseItem(Long orderId, int itemNo);

    /** 释放订单尚未结算的所有子项。 */
    void releaseRemaining(Long orderId);
}