package cn.iocoder.yudao.module.system.dal.mysql.dingtalk;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkDeptBindDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DingtalkDeptBindMapper extends BaseMapperX<DingtalkDeptBindDO> {
    default DingtalkDeptBindDO findRemote(String corpId, Long deptId) {
        return selectOne(DingtalkDeptBindDO::getCorpId, corpId, DingtalkDeptBindDO::getDingtalkDeptId, deptId);
    }
    default DingtalkDeptBindDO findLocal(String corpId, Long deptId) {
        return selectOne(DingtalkDeptBindDO::getCorpId, corpId, DingtalkDeptBindDO::getDeptId, deptId);
    }
}