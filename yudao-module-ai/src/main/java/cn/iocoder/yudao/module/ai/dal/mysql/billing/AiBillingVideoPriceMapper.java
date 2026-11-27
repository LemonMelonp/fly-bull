package cn.iocoder.yudao.module.ai.dal.mysql.billing;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingVideoPriceDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AiBillingVideoPriceMapper extends BaseMapperX<AiBillingVideoPriceDO> {
    default AiBillingVideoPriceDO selectActive(String model, String mode, String resolution,
                                                String aspectRatio, int duration) {
        return selectOne(new LambdaQueryWrapper<AiBillingVideoPriceDO>()
                .eq(AiBillingVideoPriceDO::getModel, model)
                .eq(AiBillingVideoPriceDO::getMode, mode)
                .eq(AiBillingVideoPriceDO::getResolution, resolution)
                .eq(AiBillingVideoPriceDO::getAspectRatio, aspectRatio)
                .eq(AiBillingVideoPriceDO::getDuration, duration)
                .eq(AiBillingVideoPriceDO::getEnabled, true)
                .last("LIMIT 1"));
    }
}