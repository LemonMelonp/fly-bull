package cn.iocoder.yudao.module.system.dal.mysql.dingtalk;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkMessagePageReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkMessageLogDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DingtalkMessageLogMapper extends BaseMapperX<DingtalkMessageLogDO> {
    default PageResult<DingtalkMessageLogDO> selectPage(Long tenantId, DingtalkMessagePageReqVO req) {
        return selectPage(req, new LambdaQueryWrapperX<DingtalkMessageLogDO>()
                .eq(DingtalkMessageLogDO::getTenantId, tenantId)
                .eqIfPresent(DingtalkMessageLogDO::getUserId, req.getUserId())
                .eqIfPresent(DingtalkMessageLogDO::getClientId, req.getClientId())
                .eqIfPresent(DingtalkMessageLogDO::getStatus, req.getStatus())
                .eqIfPresent(DingtalkMessageLogDO::getBusinessKey, req.getBusinessKey())
                .orderByDesc(DingtalkMessageLogDO::getId));
    }
}