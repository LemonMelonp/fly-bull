package cn.iocoder.yudao.module.clothing.dal.mysql.evaluation;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO;
import org.apache.ibatis.annotations.Mapper;
import java.util.Collection;
import java.util.List;

@Mapper
public interface ClothingImageEvaluationMapper extends BaseMapperX<ClothingImageEvaluationDO> {
    default List<ClothingImageEvaluationDO> forMainImageLabels(String instanceId, Collection<String> taskIds) {
        if (taskIds.isEmpty()) return List.of();
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getProcessInstanceId, instanceId)
                .eq(ClothingImageEvaluationDO::getStage, "REVIEW")
                .in(ClothingImageEvaluationDO::getTaskId, taskIds)
                .isNotNull(ClothingImageEvaluationDO::getMainImageNo));
    }
    default List<ClothingImageEvaluationDO> forRetouchSourceImages(String instanceId,
            Collection<String> styleIds, Collection<String> urls) {
        if (styleIds.isEmpty() || urls.isEmpty()) return List.of();
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getProcessInstanceId, instanceId)
                .eq(ClothingImageEvaluationDO::getStatus, "SUBMITTED")
                .in(ClothingImageEvaluationDO::getStage, List.of("GENERATION", "REVIEW"))
                .and(query -> query.in(ClothingImageEvaluationDO::getSourceStyleId, styleIds)
                        .or().in(ClothingImageEvaluationDO::getStyleId, styleIds))
                .in(ClothingImageEvaluationDO::getImageUrl, urls)
                .orderByDesc(ClothingImageEvaluationDO::getId));
    }
    default List<ClothingImageEvaluationDO> forRetouchStyles(String instanceId, Collection<String> styleIds) {
        if (styleIds.isEmpty()) return List.of();
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getProcessInstanceId, instanceId)
                .eq(ClothingImageEvaluationDO::getStage, "RETOUCH_REVIEW")
                .in(ClothingImageEvaluationDO::getStyleId, styleIds)
                .orderByDesc(ClothingImageEvaluationDO::getId));
    }
    default List<ClothingImageEvaluationDO> forImages(String instanceId, Collection<String> keys) {
        if (keys.isEmpty()) return List.of();
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getProcessInstanceId, instanceId)
                .in(ClothingImageEvaluationDO::getImageKey, keys)
                .orderByDesc(ClothingImageEvaluationDO::getId));
    }
    default List<ClothingImageEvaluationDO> forTask(String taskId, Long userId) {
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getTaskId, taskId)
                .eq(ClothingImageEvaluationDO::getUserId, userId));
    }
    /** 在业务行锁内读取最新评价版本，避免 MySQL RR 快照造成更新覆盖。 */
    default List<ClothingImageEvaluationDO> forTaskForUpdate(String taskId, Long userId) {
        return selectList(new LambdaQueryWrapperX<ClothingImageEvaluationDO>()
                .eq(ClothingImageEvaluationDO::getTaskId, taskId)
                .eq(ClothingImageEvaluationDO::getUserId, userId)
                .last("FOR UPDATE"));
    }
}
