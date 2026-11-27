package cn.iocoder.yudao.module.bpm.dal.mysql.definition;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

@Mapper
public interface BpmFormVersionMapper extends BaseMapperX<BpmFormVersionDO> {

    default List<BpmFormVersionDO> selectListByFormId(Long formId) {
        return selectList(new LambdaQueryWrapperX<BpmFormVersionDO>()
                .eq(BpmFormVersionDO::getFormId, formId)
                .orderByDesc(BpmFormVersionDO::getVersionNo));
    }

    default List<BpmFormVersionDO> selectListByIds(Collection<Long> ids) {
        return ids == null || ids.isEmpty() ? Collections.emptyList() : selectByIds(ids);
    }

    default List<BpmFormVersionDO> selectPublishedList() {
        return selectList(new LambdaQueryWrapperX<BpmFormVersionDO>()
                .eq(BpmFormVersionDO::getStatus, 1)
                .orderByAsc(BpmFormVersionDO::getFormId)
                .orderByDesc(BpmFormVersionDO::getVersionNo));
    }
}
