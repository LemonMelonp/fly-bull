package cn.iocoder.yudao.module.bpm.dal.mysql.task;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskActionStateDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BpmTaskActionStateMapper extends BaseMapperX<BpmTaskActionStateDO> {

    default BpmTaskActionStateDO selectByActionOutput(String taskId, String actionKey, String outputKey) {
        return selectOne(new LambdaQueryWrapperX<BpmTaskActionStateDO>()
                .eq(BpmTaskActionStateDO::getTaskId, taskId)
                .eq(BpmTaskActionStateDO::getActionKey, actionKey)
                .eq(BpmTaskActionStateDO::getOutputKey, outputKey));
    }

    default List<BpmTaskActionStateDO> selectListByTaskId(String taskId) {
        return selectList(BpmTaskActionStateDO::getTaskId, taskId);
    }

}
