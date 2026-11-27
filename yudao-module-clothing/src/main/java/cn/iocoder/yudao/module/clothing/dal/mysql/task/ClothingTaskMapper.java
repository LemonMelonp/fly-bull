package cn.iocoder.yudao.module.clothing.dal.mysql.task;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Mapper
public interface ClothingTaskMapper extends BaseMapperX<ClothingTaskDO> {

    default ClothingTaskDO selectForUpdate(Long id) {
        return selectOne(new LambdaQueryWrapperX<ClothingTaskDO>().eq(ClothingTaskDO::getId, id).last("FOR UPDATE"));
    }
    default ClothingTaskDO selectInstanceForUpdate(String instanceId) {
        return selectOne(new LambdaQueryWrapperX<ClothingTaskDO>()
                .eq(ClothingTaskDO::getProcessInstanceId, instanceId).last("FOR UPDATE"));
    }
    @Update("UPDATE clothing_task SET freeze_reason = NULL WHERE id = #{id}")
    void clearFreezeReason(Long id);


    // 款号不唯一；更新导入只需区分零条、一条和多条，避免 selectOne 多行异常。
    default List<ClothingTaskDO> selectStyleNoMatches(String styleNo) {
        return selectList(new LambdaQueryWrapperX<ClothingTaskDO>()
                .eq(ClothingTaskDO::getStyleNo, styleNo).orderByAsc(ClothingTaskDO::getId).last("LIMIT 2"));
    }

    default PageResult<ClothingTaskDO> selectPage(ClothingTaskPageReqVO reqVO, String nodeKey, Long userId,
                                                 boolean all, Set<Long> deptIds) {
        return selectPage(reqVO, buildQueryWrapper(reqVO, nodeKey, userId, all, deptIds));
    }

    // 耗时/本节点状态筛选采用游标分批扫描，避免全量加载任务/用户/表单到内存。
    default List<ClothingTaskDO> selectDurationCandidates(ClothingTaskPageReqVO reqVO, String nodeKey, Long userId,
                                                         boolean all, Set<Long> deptIds, Long beforeId) {
        LambdaQueryWrapperX<ClothingTaskDO> wrapper = buildQueryWrapper(reqVO, nodeKey, userId, all, deptIds);
        wrapper.ltIfPresent(ClothingTaskDO::getId, beforeId).last("LIMIT 200");
        return selectList(wrapper);
    }

    default LambdaQueryWrapperX<ClothingTaskDO> buildQueryWrapper(ClothingTaskPageReqVO reqVO,
              String nodeKey, Long userId, boolean all, Set<Long> deptIds) {
        LambdaQueryWrapperX<ClothingTaskDO> wrapper = new LambdaQueryWrapperX<ClothingTaskDO>()
                .eqIfPresent(ClothingTaskDO::getDevelopmentSeason, reqVO.getDevelopmentSeason())
                .likeIfPresent(ClothingTaskDO::getCategoryName, reqVO.getCategoryName())
                .eqIfPresent(ClothingTaskDO::getVisualLevel, reqVO.getVisualLevel())
                .likeIfPresent(ClothingTaskDO::getStyleNo, reqVO.getStyleNo())
                .eqIfPresent(ClothingTaskDO::getMainPlatform, reqVO.getMainPlatform())
                .eqIfPresent(ClothingTaskDO::getCreator,
                        reqVO.getCreatorId() == null ? null : String.valueOf(reqVO.getCreatorId()))
                .betweenIfPresent(ClothingTaskDO::getListingTime, reqVO.getListingTime())
                .betweenIfPresent(ClothingTaskDO::getProcessStartTime, reqVO.getProcessStartTime())
                .betweenIfPresent(ClothingTaskDO::getProductDeadline, reqVO.getProductDeadline())
                .orderByDesc(ClothingTaskDO::getId);
        if ("FROZEN".equals(reqVO.getProcessStatus())) wrapper.eq(ClothingTaskDO::getFrozen, true);
        else wrapper.eqIfPresent(ClothingTaskDO::getBusinessStatus, reqVO.getProcessStatus());
        String tenant = FlowableUtils.getTenantId();
        // 当前待办与已结束节点都保留；使用 EXISTS，避免重办/会签历史导致分页重复。
        ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromKey(nodeKey);
        if (nodeKey != null) {
            boolean onlyMine = Boolean.TRUE.equals(reqVO.getOnlyMine());
            String assignee = onlyMine ? " AND nt.ASSIGNEE_ = {2}" : "";
            Object[] parameters = onlyMine ? new Object[]{tenant, nodeKey, String.valueOf(userId)}
                    : new Object[]{tenant, nodeKey};
            wrapper.and(nodes -> nodes.exists("SELECT 1 FROM ACT_RU_TASK nt WHERE nt.PROC_INST_ID_ = clothing_task.process_instance_id "
                            + "AND nt.TENANT_ID_ = {0} AND nt.TASK_DEF_KEY_ = {1}" + assignee, parameters)
                    .or().exists("SELECT 1 FROM ACT_HI_TASKINST nt WHERE nt.PROC_INST_ID_ = clothing_task.process_instance_id "
                            + "AND nt.TENANT_ID_ = {0} AND nt.TASK_DEF_KEY_ = {1} AND nt.END_TIME_ IS NOT NULL" + assignee, parameters));
            LocalDateTime[] range = reqVO.getNodeDeadline();
            if (range == null && node == ClothingTaskNodeEnum.SAMPLE_DELIVERY) range = reqVO.getSampleDeliveryDeadline();
            if (range == null && node == ClothingTaskNodeEnum.SAMPLE_CONFIRM) range = reqVO.getConfirmSampleDeadline();
            ClothingNodeDeadlineQuery.applyByKey(wrapper, nodeKey, range,
                    node != null && node.isLegacySample() ? null : reqVO.getDeadlineStatus(), LocalDateTime.now());
        }
        // 隐藏的旧样衣页面仍展示整体逾期字段，保留其筛选口径。
        if (nodeKey == null || (node != null && node.isLegacySample())) {
            if ("EXPIRED".equals(reqVO.getDeadlineStatus())) {
                wrapper.lt(ClothingTaskDO::getProductDeadline, LocalDateTime.now());
            } else if ("NOT_EXPIRED".equals(reqVO.getDeadlineStatus())) {
                wrapper.ge(ClothingTaskDO::getProductDeadline, LocalDateTime.now());
            } else if ("UNKNOWN".equals(reqVO.getDeadlineStatus())) {
                wrapper.isNull(ClothingTaskDO::getProductDeadline);
            }
        }
        if (!all) {
            wrapper.and(scope -> {
                scope.eq(ClothingTaskDO::getCreator, String.valueOf(userId));
                if (!deptIds.isEmpty()) scope.or().in(ClothingTaskDO::getDeptId, deptIds);
                // 租户 + 实例 + 办理人，防止跨租户参与记录授予权限。
                scope.or().exists("SELECT 1 FROM ACT_RU_TASK at WHERE at.PROC_INST_ID_ = clothing_task.process_instance_id "
                        + "AND at.TENANT_ID_ = {0} AND at.ASSIGNEE_ = {1}", tenant, String.valueOf(userId));
                scope.or().exists("SELECT 1 FROM ACT_HI_TASKINST ht WHERE ht.PROC_INST_ID_ = clothing_task.process_instance_id "
                        + "AND ht.TENANT_ID_ = {0} AND ht.ASSIGNEE_ = {1} AND ht.END_TIME_ IS NOT NULL", tenant, String.valueOf(userId));
            });
        }
        return wrapper;
    }

    @Update("UPDATE clothing_task SET current_node_key = NULL, current_node_name = NULL " +
            "WHERE id = #{id} AND deleted = 0")
    int clearCurrentNode(Long id);
}
