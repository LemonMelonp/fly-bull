package cn.iocoder.yudao.module.ai.dal.mysql.billing;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingPriceDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AiBillingPriceMapper extends BaseMapperX<AiBillingPriceDO> {
    default AiBillingPriceDO selectByImageSize(String imageSize) {
        return selectOne(AiBillingPriceDO::getImageSize, imageSize);
    }
}