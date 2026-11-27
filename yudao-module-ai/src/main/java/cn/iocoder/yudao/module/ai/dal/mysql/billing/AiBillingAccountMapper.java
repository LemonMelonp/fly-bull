package cn.iocoder.yudao.module.ai.dal.mysql.billing;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiBillingAccountMapper extends BaseMapperX<AiBillingAccountDO> {
    @Insert("INSERT INTO ai_billing_account (tenant_id, available_points, frozen_points) "
        + "VALUES (#{tenantId}, 0, 0) ON DUPLICATE KEY UPDATE id = id")
    int ensureAccount(@Param("tenantId") Long tenantId);

    default AiBillingAccountDO selectCurrentForUpdate() {
    return selectOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiBillingAccountDO>()
        .eq(AiBillingAccountDO::getTenantId,
            cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId())
        .last("FOR UPDATE"));
    }

    default AiBillingAccountDO selectCurrent() {
        return selectOne(AiBillingAccountDO::getTenantId,
                cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId());
    }

    default int addPoints(Long id, int points) {
        return update(null, new LambdaUpdateWrapper<AiBillingAccountDO>()
                .setSql("available_points = available_points + " + points)
                .eq(AiBillingAccountDO::getId, id));
    }

    default int reserve(Long id, int points) {
        return update(null, new LambdaUpdateWrapper<AiBillingAccountDO>()
                .setSql("available_points = available_points - " + points + ", frozen_points = frozen_points + " + points)
                .eq(AiBillingAccountDO::getId, id)
                .ge(AiBillingAccountDO::getAvailablePoints, points));
    }

    default int settle(Long id, int points) {
        return update(null, new LambdaUpdateWrapper<AiBillingAccountDO>()
                .setSql("frozen_points = frozen_points - " + points)
                .eq(AiBillingAccountDO::getId, id)
                .ge(AiBillingAccountDO::getFrozenPoints, points));
    }

    default int release(Long id, int points) {
        return update(null, new LambdaUpdateWrapper<AiBillingAccountDO>()
                .setSql("available_points = available_points + " + points + ", frozen_points = frozen_points - " + points)
                .eq(AiBillingAccountDO::getId, id)
                .ge(AiBillingAccountDO::getFrozenPoints, points));
    }
}