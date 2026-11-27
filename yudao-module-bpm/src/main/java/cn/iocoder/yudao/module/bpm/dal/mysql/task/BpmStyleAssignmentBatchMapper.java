package cn.iocoder.yudao.module.bpm.dal.mysql.task;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BpmStyleAssignmentBatchMapper extends BaseMapperX<BpmStyleAssignmentBatchDO> {
    /** 不同动态生图节点各自保留最新批次，失效批次也必须返回，禁止回退到旧轮次。 */
    default java.util.List<BpmStyleAssignmentBatchDO> latestPerNode(String instanceId, boolean lock) {
        java.util.Map<String, BpmStyleAssignmentBatchDO> latest = new java.util.LinkedHashMap<>();
        selectList(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
                .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, instanceId)
                .orderByDesc(BpmStyleAssignmentBatchDO::getId)
                .last(lock ? "FOR UPDATE" : "")).forEach(batch -> latest.putIfAbsent(batch.getTargetNodeKey(), batch));
        return new java.util.ArrayList<>(latest.values());
    }

    default BpmStyleAssignmentBatchDO findBySourceTask(String instanceId, String sourceTaskId, boolean lock) {
        return selectOne(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
                .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, instanceId)
                .eq(BpmStyleAssignmentBatchDO::getSourceTaskId, sourceTaskId)
                .orderByDesc(BpmStyleAssignmentBatchDO::getId)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
    }

    default BpmStyleAssignmentBatchDO latest(String instanceId, String nodeKey, boolean lock) {
        return selectOne(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
                .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, instanceId)
                .eqIfPresent(BpmStyleAssignmentBatchDO::getTargetNodeKey, nodeKey)
                .orderByDesc(BpmStyleAssignmentBatchDO::getId)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
    }

    /** 同一次分发、同一执行节点紧邻的上一轮；仅供返工回填，不恢复其有效成果。 */
    default BpmStyleAssignmentBatchDO previousRound(BpmStyleAssignmentBatchDO current) {
        return selectOne(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
                .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, current.getProcessInstanceId())
                .eq(BpmStyleAssignmentBatchDO::getSourceTaskId, current.getSourceTaskId())
                .eq(BpmStyleAssignmentBatchDO::getTargetNodeKey, current.getTargetNodeKey())
                .lt(BpmStyleAssignmentBatchDO::getId, current.getId())
                .orderByDesc(BpmStyleAssignmentBatchDO::getId)
                .last("LIMIT 1"));
    }
}
