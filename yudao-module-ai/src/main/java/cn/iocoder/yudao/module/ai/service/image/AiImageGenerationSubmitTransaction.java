package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationItemDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationItemMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 独立代理 Bean：返回调用方时事务已提交；预占使用现有 REQUIRED 事务加入本事务。 */
@Service
public class AiImageGenerationSubmitTransaction {
    @Resource
    private AiImageMapper imageMapper;
    @Resource
    private AiImageGenerationTaskMapper taskMapper;
    @Resource
    private AiImageGenerationItemMapper itemMapper;
    @Resource
    private AiBillingService billingService;
    @Resource
    private cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerGate workerGate;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private java.util.List<AiImageWorkflowSubmissionGuard> workflowGuards = java.util.List.of();

    /** 幂等命中同样在真实事务中获取业务共享锁并验证当前人/状态，返回即释放锁。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
            rollbackFor = Exception.class)
    public void validateExisting(Long userId, AiImageGenerationRequest request) {
        validateContext(userId, request);
    }

    private Object validateContext(Long userId, AiImageGenerationRequest request) {
        Object context = JsonUtils.parseObject(request.snapshot(), java.util.Map.class).get("notificationContext");
        if (context != null && (!(context instanceof java.util.Map<?, ?> map)
                || workflowGuards.stream().noneMatch(guard -> guard.validate(userId, map)))) {
            throw new IllegalArgumentException("工作流生成上下文无法验证，请从当前办理页面重新提交");
        }
        return context;
    }

        @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
            rollbackFor = Exception.class)
    public AiImageGenerationTaskDO create(AiImageDO image, AiImageGenerationRequest request) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        Object context;
        try {
            context = validateContext(image.getUserId(), request);
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException rejected) {
            // 仅首次创建、尚未落资产/预占前的校验拒绝可确认未受理。
            // validateExisting 必须保留原异常，不能把已受理的同键批次误标为提交失败。
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.ai.enums.ErrorCodeConstants.IMAGE_WORKFLOW_SUBMISSION_REJECTED,
                    rejected.getMessage());
        }
        String route = workerGate.route(image.getModelId(), request.requestKey());
        imageMapper.insert(image);
        AiImageGenerationTaskDO task = new AiImageGenerationTaskDO().setUserId(image.getUserId())
                .setImageId(image.getId()).setModelId(image.getModelId()).setExecutorType("LEGACY")
                .setRequestKey(request.requestKey()).setRequestHash(request.hash()).setRequestSnapshot(request.snapshot())
                .setStatus("LEGACY_SUBMITTED").setPlannedCount(request.groups().size() * request.numImages()).setVersion(0);
        task.setTenantId(tenantId);
        task.setNotificationStatus(context == null ? "NONE" : "PENDING");
        if (context instanceof java.util.Map<?, ?> map && map.get("taskId") instanceof String taskId
                && !taskId.isBlank() && taskId.length() <= 128) task.setWorkflowTaskId(taskId);
        if (context != null) {
            java.util.Map<String, Object> trusted = new java.util.LinkedHashMap<>(JsonUtils.parseObject(request.snapshot(), java.util.Map.class));
            trusted.put("serverWorkflowValidated", 1);
            task.setRequestSnapshot(JsonUtils.toJsonString(trusted));
        }
        if (route != null) task.setExecutorType("WORKER").setStatus("WAITING").setRouteSnapshot(route);
        // 唯一身份先落库，竞争失败在预占前抛出；整个失败事务回滚，外层再读取胜出者。
        taskMapper.insert(task);
        for (int groupNo = 0; groupNo < request.groups().size(); groupNo++) {
            for (int generationNo = 0; generationNo < request.numImages(); generationNo++) {
                AiImageGenerationItemDO item = new AiImageGenerationItemDO().setTaskId(task.getId())
                        .setStyleNo(request.styleNo())
                        .setGroupNo(groupNo).setGenerationNo(generationNo)
                        .setItemNo(groupNo * request.numImages() + generationNo)
                        .setInputImages(JsonUtils.toJsonString(request.groups().get(groupNo)))
                        .setExecutionStatus("LEGACY_PLANNED").setBillingStatus("RESERVED")
                        .setAttemptNo(0).setVersion(0);
                item.setTenantId(tenantId);
                if (route != null) item.setExecutionStatus("WAITING");
                itemMapper.insert(item);
            }
        }
        Long orderId = billingService.reserve(image.getUserId(), image.getId(), image.getModelId(),
                request.aspectRatio(), request.imageSize(), task.getPlannedCount());
        task.setBillingOrderId(orderId);
        taskMapper.updateById(task);
        image.setBillingOrderId(orderId);
        imageMapper.updateById(new AiImageDO().setId(image.getId()).setBillingOrderId(orderId));
        return task;
    }
}
