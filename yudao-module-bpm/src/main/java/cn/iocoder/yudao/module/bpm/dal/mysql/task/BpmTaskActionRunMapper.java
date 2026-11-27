package cn.iocoder.yudao.module.bpm.dal.mysql.task;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskActionRunDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BpmTaskActionRunMapper extends BaseMapperX<BpmTaskActionRunDO> {

    default BpmTaskActionRunDO selectByIdempotencyKey(String taskId, String actionKey, String idempotencyKey) {
        return selectOne(new LambdaQueryWrapperX<BpmTaskActionRunDO>()
                .eq(BpmTaskActionRunDO::getTaskId, taskId)
                .eq(BpmTaskActionRunDO::getActionKey, actionKey)
                .eq(BpmTaskActionRunDO::getIdempotencyKey, idempotencyKey));
    }

}
