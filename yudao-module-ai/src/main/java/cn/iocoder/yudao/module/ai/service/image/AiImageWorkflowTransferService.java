package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import java.util.*;

/** 仅供已持有业务锁并完成任务数据授权的业务服务调用，不接受 HTTP taskId 直接授权。 */
@Service
public class AiImageWorkflowTransferService {
    @Resource private AiImageGenerationTaskMapper taskMapper;
    @Resource private AiImageMapper imageMapper;

    public List<AiImageDO> trustedResults(String taskId, String instanceId, Long businessId, Set<String> fields, Set<String> styles) {
        List<AiImageDO> result = new ArrayList<>();
        for (AiImageGenerationTaskDO job : taskMapper.lockWorkflowTasks(TenantContextHolder.getRequiredTenantId(), taskId)) {
            if ("WORKER".equals(job.getExecutorType()) && !"FINISHED".equals(job.getStatus())) {
                throw new IllegalArgumentException("存在排队、运行中或待人工确认的 Worker 批次，不能转办");
            }
            Map<?, ?> snapshot = JsonUtils.parseObject(job.getRequestSnapshot(), Map.class);
            Object value = snapshot.get("notificationContext");
            if (!Objects.equals(snapshot.get("serverWorkflowValidated"), 1) || !(value instanceof Map<?, ?> context)
                    || !Objects.equals(taskId, context.get("taskId")) || !Objects.equals(instanceId, context.get("processInstanceId"))
                    || !Objects.equals(String.valueOf(businessId), String.valueOf(context.get("businessId")))
                    || !fields.contains(context.get("field")) || !styles.contains(
                        context.get("sourceStyleId") instanceof String source && !source.isBlank()
                                ? source : context.get("styleId"))) {
                throw new IllegalArgumentException("历史生成批次缺少可信业务关联，不能转办或授权接管；请先退回重新分发");
            }
            var image = imageMapper.selectOne(new LambdaQueryWrapperX<AiImageDO>().eq(AiImageDO::getId, job.getImageId()).last("FOR UPDATE"));
            if (image == null || !Objects.equals(image.getUserId(), job.getUserId())
                    || image.getStatus() == null || !Set.of(20, 30).contains(image.getStatus())) {
                throw new IllegalArgumentException("存在排队、运行中或未确认的生成批次，不能转办");
            }
            result.add(image);
        }
        return result;
    }
}
