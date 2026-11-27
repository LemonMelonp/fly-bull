package cn.iocoder.yudao.module.bpm.dal.mysql.task;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BpmTaskNodeSnapshotMapper extends BaseMapperX<BpmTaskNodeSnapshotDO> {

    default BpmTaskNodeSnapshotDO selectByTaskId(String taskId) {
        return selectOne(BpmTaskNodeSnapshotDO::getTaskId, taskId);
    }

    default BpmTaskNodeSnapshotDO selectLatestByNode(String processInstanceId, String nodeKey) {
        return selectOne(new LambdaQueryWrapperX<BpmTaskNodeSnapshotDO>()
                .eq(BpmTaskNodeSnapshotDO::getProcessInstanceId, processInstanceId)
                .eq(BpmTaskNodeSnapshotDO::getNodeKey, nodeKey)
                .orderByDesc(BpmTaskNodeSnapshotDO::getCompletedTime)
                .last("LIMIT 1"));
    }

}
