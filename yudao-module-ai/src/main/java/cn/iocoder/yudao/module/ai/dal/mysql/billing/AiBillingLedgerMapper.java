package cn.iocoder.yudao.module.ai.dal.mysql.billing;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingLedgerDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AiBillingLedgerMapper extends BaseMapperX<AiBillingLedgerDO> {
}