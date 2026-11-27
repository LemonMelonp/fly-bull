package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.service.task.BpmBusinessNotificationProvider;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;

/** 不注入服装服务，避免与 BPM 循环依赖；上下文与查询条件双重限定租户。 */
@Component
public class ClothingBusinessNotificationProvider implements BpmBusinessNotificationProvider {
    @Resource private ClothingTaskMapper taskMapper;

    @Override
    public Instant deadline(Long tenantId, String processInstanceId, String nodeKey) {
        if (tenantId == null || !Objects.equals(tenantId, TenantContextHolder.getTenantId())
                || processInstanceId == null || processInstanceId.isBlank() || nodeKey == null) return null;
        var rows = taskMapper.selectList(new LambdaQueryWrapperX<ClothingTaskDO>()
                .eq(ClothingTaskDO::getTenantId, tenantId)
                .eq(ClothingTaskDO::getProcessInstanceId, processInstanceId));
        // 关联不唯一时不任意选择其他业务的计划。
        if (rows.size() != 1) return null;
        var deadline = ClothingNodePlans.deadlineByKey(rows.get(0).getNodePlans(), nodeKey);
        // 服装计划是不带时区的中国本地时间，与通知显示时区保持一致。
        return deadline == null ? null : deadline.atZone(ZoneId.of("Asia/Shanghai")).toInstant();
    }
}