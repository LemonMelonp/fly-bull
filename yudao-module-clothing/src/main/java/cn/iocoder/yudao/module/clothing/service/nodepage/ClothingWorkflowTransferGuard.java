package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai.service.image.AiImageWorkflowSubmissionGuard;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskOperationGuard;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import jakarta.annotation.Resource;
import org.flowable.engine.TaskService;
import org.flowable.engine.RepositoryService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;

/** BPM 与 AI 的共同授权协议；业务行锁必须位于实际写事务内，禁止外层锁后进入 REQUIRES_NEW。 */
@Service
public class ClothingWorkflowTransferGuard implements BpmTaskOperationGuard, AiImageWorkflowSubmissionGuard {
    @Resource private ClothingTaskMapper businessMapper;
    @Resource private BpmStyleAssignmentBatchMapper batchMapper;
    @Resource private TaskService taskService;
    @Resource private RepositoryService repositoryService;
    @Resource private BpmFormService formService;
    @Resource @org.springframework.context.annotation.Lazy private ClothingNodePageService pageService;
    @Resource private AdminUserApi userApi;
    @Resource private PermissionApi permissionApi;
    @Resource private cn.iocoder.yudao.module.ai.service.image.AiImageWorkflowTransferService imageTransferService;
    @Resource private ClothingTaskClaimService claimService;

    @Override public void validate(Long userId, String taskId, String operation) { }

    private Task lock(String taskId) {
        require(TransactionSynchronizationManager.isActualTransactionActive(), "工作流写操作必须在事务中执行");
        Task initial = taskService.createTaskQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
        require(initial != null, "当前待办不存在");
        var business = businessMapper.selectInstanceForUpdate(initial.getProcessInstanceId());
        require(business != null && !Boolean.TRUE.equals(business.getFrozen())
                && "RUNNING".equals(business.getBusinessStatus()), "业务不存在、已冻结或非运行状态");
        batchMapper.latestPerNode(initial.getProcessInstanceId(), true);
        // 原生锁定查询是当前读，不依赖 RR 事务之前建立的普通查询快照。
        Task task = taskService.createNativeTaskQuery().sql("SELECT * FROM ACT_RU_TASK WHERE ID_ = #{id} AND TENANT_ID_ = #{tenant} FOR UPDATE")
                .parameter("id", taskId).parameter("tenant", FlowableUtils.getTenantId()).singleResult();
        require(task != null && Objects.equals(task.getProcessInstanceId(), business.getProcessInstanceId())
                && !task.isSuspended(), "待办已结束或挂起");
        require(task.getDelegationState() == null && (task.getParentTaskId() == null || task.getParentTaskId().isBlank())
            && (task.getScopeType() == null || task.getScopeType().isBlank()) && taskService.getSubTasks(taskId).isEmpty()
            && Objects.equals(taskService.getVariableLocal(taskId,
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS),
                cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum.RUNNING.getStatus()),
            "委派、加签或非运行中的任务不允许生成和转办");
        return task;
    }

    private void permission(Long userId, Task task) {
        var user = userApi.getUser(userId);
        require(user != null && Objects.equals(user.getStatus(), 0), "办理人不存在、跨租户或已停用");
        ClothingTaskNodeEnum fixed = ClothingTaskNodeEnum.fromKey(task.getTaskDefinitionKey());
        if (fixed != null) {
            String action = switch (fixed) {
                case STYLING_OUTPUT, MODEL_IMAGE_GENERATE, ACTION_IMAGE_GENERATE -> "generate";
                case STYLING_REVIEW, MODEL_IMAGE_REVIEW, ACTION_IMAGE_REVIEW, RETOUCH_REVIEW, PAGE_REVIEW -> "review";
                case IMAGE_DISPATCH, RETOUCH_DISPATCH, PAGE_DISPATCH, LISTING_DISPATCH -> "dispatch";
                case RETOUCH, PAGE_MAKE, LISTING -> "submit-review";
                case SAMPLE_DELIVERY, SAMPLE_CONFIRM -> "approve";
            };
            require(permissionApi.hasAnyPermissions(userId, fixed.getQueryPermission())
                    && permissionApi.hasAnyPermissions(userId, fixed.getQueryPermission().replace(":query", ":" + action)),
                    "目标办理人缺少业务页面查询或办理权限");
            return;
        }
        var definition = repositoryService.getProcessDefinition(task.getProcessDefinitionId());
        var model = repositoryService.createModelQuery().modelTenantId(FlowableUtils.getTenantId()).modelKey(definition.getKey()).singleResult();
        var page = ClothingNodePageConfig.read(repositoryService.getBpmnModel(task.getProcessDefinitionId())).stream()
                .filter(value -> value.nodeKey().equals(task.getTaskDefinitionKey())).findFirst().orElse(null);
        require(model != null && page != null, "当前节点无可验证的业务页面权限");
        var config = pageService.getConfig(userId, model.getId(), page.config().getPageCode());
        require(Boolean.TRUE.equals(config.getCanHandle()) && Objects.equals(config.getNodeKey(), task.getTaskDefinitionKey()),
                "目标办理人没有当前业务页面办理权限");
    }

    /** 图片评价与生成共用业务锁、真实办理人、领取及页面办理权限。调用者必须开启事务。 */
    public Task evaluationTask(Long userId, String taskId) {
        Task task = lock(taskId);
        require(Objects.equals(task.getAssignee(), String.valueOf(userId)), "当前用户不再是待办办理人");
        claimService.requireClaimed(userId, task);
        permission(userId, task);
        return task;
    }

    @Override public void beforeTransfer(Long userId, Long targetUserId, String taskId) {
        Task initial = taskService.createTaskQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
        if (initial == null || !initial.getProcessDefinitionId().startsWith("clothing_new_product:")) return;
        Task task = lock(taskId);
        require(Objects.equals(task.getAssignee(), String.valueOf(userId)), "只有当前办理人可以转办");
        permission(userId, task);
        permission(targetUserId, task);
        ClothingNodePageTaskGuard.validateButton(repositoryService, task, "transfer");
        // 视频及无发布表单的旧工作台没有可信持久资产关联，不能仅凭客户端 taskId 授权新人。
        var fields = rules(task);
        require(fields.stream().noneMatch(rule -> "ClothingAiVideoWorkbench".equals(rule.get("type"))),
                "旧视频工作台缺少可验证的持久成果关联，暂不支持转办，请先完成或退回分发");
        trustedImages(task, fields);
        claimService.resetForTransfer(task, targetUserId);
    }

    private List<cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO> trustedImages(Task task, List<Map<?, ?>> rules) {
        Set<String> fields = new HashSet<>();
        rules.stream().filter(rule -> "ClothingAiImageGenerator".equals(rule.get("type")))
                .forEach(rule -> fields.add(String.valueOf(rule.get("field"))));
        var batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), true);
        Set<String> styles = batch == null || batch.getAssigneesJson() == null ? Set.of() : batch.getAssigneesJson().keySet();
        if (!fields.isEmpty()) require(batch != null && "ACTIVE".equals(batch.getStatus()), "旧未分发工作台无法证明款式范围，暂不支持转办");
        var business = businessMapper.selectInstanceForUpdate(task.getProcessInstanceId());
        return imageTransferService.trustedResults(task.getId(), task.getProcessInstanceId(), business.getId(), fields, styles);
    }

    /** 独立工作流资产读取，不改变个人历史资产 userId 或计费归属。 */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> images(Long userId, String taskId) {
        Task task = lock(taskId);
        require(Objects.equals(task.getAssignee(), String.valueOf(userId)), "只有当前办理人可读取接管成果");
        permission(userId, task);
        return trustedImages(task, rules(task)).stream().map(image -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("id", image.getId()); value.put("userId", image.getUserId()); value.put("status", image.getStatus());
            value.put("picUrl", image.getPicUrl()); value.put("picUrls", image.getPicUrls());
            return value;
        }).toList();
    }

    @Override public boolean validate(Long userId, Map<?, ?> context) {
        Object id = context.get("taskId");
        require(id instanceof String && !((String) id).isBlank(), "缺少工作流待办标识");
        Task task = lock((String) id);
        require(Objects.equals(task.getAssignee(), String.valueOf(userId)), "当前用户不再是待办办理人");
        claimService.requireClaimed(userId, task);
        permission(userId, task);
        var business = businessMapper.selectInstanceForUpdate(task.getProcessInstanceId());
        require(Objects.equals(task.getProcessInstanceId(), context.get("processInstanceId"))
                && Objects.equals(String.valueOf(business.getId()), String.valueOf(context.get("businessId"))), "生成上下文与业务不匹配");
        require(rules(task).stream().anyMatch(rule -> "ClothingAiImageGenerator".equals(rule.get("type"))
                && Objects.equals(rule.get("field"), context.get("field"))), "生成字段不属于当前发布表单");
        var batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), true);
        require(batch != null && "ACTIVE".equals(batch.getStatus()) && batch.getAssigneesJson() != null,
                "当前节点没有有效分发批次，请从分发节点重新分发");
        require(batch.getTaskIdsJson() != null
                && Objects.equals(batch.getTaskIdsJson().get(String.valueOf(userId)), task.getId()),
                "当前待办不属于本轮分发，请刷新后从任务列表进入");
        // 工作台内部 styleId 用于批次恢复和评分，分发授权使用上游 sourceStyleId。
        // 旧请求仅当 styleId 本身就是已分发的来源 ID 时兼容，不能放宽到任意款式。
        Object source = context.get("sourceStyleId");
        String sourceId = source instanceof String value && !value.isBlank()
                ? value : String.valueOf(context.get("styleId"));
        require(Objects.equals(batch.getAssigneesJson().get(sourceId), userId),
                "当前款式未分配给本办理人，请刷新分发结果后重试");
        return true;
    }

    private List<Map<?, ?>> rules(Task task) {
        require(task.getFormKey() != null && task.getFormKey().matches("[0-9]+"), "旧任务无发布表单，无法证明成果范围，禁止转办或生成");
        var version = formService.getFormVersion(Long.valueOf(task.getFormKey()));
        require(version != null && version.getFields() != null, "发布表单不存在");
        List<Map<?, ?>> result = new ArrayList<>();
        version.getFields().forEach(field -> collect(JsonUtils.parseObject(field, Object.class), result));
        return result;
    }

    private static void collect(Object value, List<Map<?, ?>> result) {
        if (value instanceof List<?> list) list.forEach(item -> collect(item, result));
        else if (value instanceof Map<?, ?> map) {
            result.add(map); collect(map.get("children"), result);
            if (map.get("control") instanceof List<?> controls) controls.forEach(control -> {
                if (control instanceof Map<?, ?> item) collect(item.get("rule"), result);
            });
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.STYLE_ASSIGNMENT_INVALID, message);
    }
}
