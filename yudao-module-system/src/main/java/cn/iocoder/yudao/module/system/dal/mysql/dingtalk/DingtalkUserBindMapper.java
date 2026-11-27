package cn.iocoder.yudao.module.system.dal.mysql.dingtalk;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkUserBindDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DingtalkUserBindMapper extends BaseMapperX<DingtalkUserBindDO> {
    default DingtalkUserBindDO findRemote(String corpId, String userid) {
        return selectOne(DingtalkUserBindDO::getCorpId, corpId, DingtalkUserBindDO::getDingtalkUserid, userid);
    }
    default DingtalkUserBindDO findLocal(String corpId, Long userId) {
        return selectOne(DingtalkUserBindDO::getCorpId, corpId, DingtalkUserBindDO::getUserId, userId);
    }
}