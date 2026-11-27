package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskOperationGuard;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState;
import jakarta.annotation.Resource;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

@Service
public class ClothingTaskClaimService implements BpmTaskOperationGuard {
    @Resource private TaskService taskService;
    @Resource private RepositoryService repositoryService;
    @Resource private ClothingTaskMapper businessMapper;
    @Resource private BpmStyleAssignmentService styleAssignmentService;
    @Resource private ClothingReturnClaimResolver returnClaimResolver;

    @Override public void validate(Long userId, String taskId, String operation) { }
    @Override public boolean requiresManualHandling(Task task) {
        var values = taskService.getVariablesLocal(task.getId());
        return values != null && required(values);
    }

    @Override public void taskCreated(Task task) {
        if (task.getProcessDefinitionId() == null
                || !task.getProcessDefinitionId().startsWith(ClothingTaskService.PROCESS_DEFINITION_KEY + ":")) return;
        boolean enabled = ClothingNodePageConfig.read(repositoryService.getBpmnModel(task.getProcessDefinitionId()))
                .stream().anyMatch(page -> page.nodeKey().equals(task.getTaskDefinitionKey())
                        && Boolean.TRUE.equals(page.config().getRequireClaim()));
        if (!enabled) return;
        Map<String, Object> values = new HashMap<>(taskService.getVariablesLocal(task.getId()));
        values.put(REQUIRED, true);
        values.put(ASSIGNED_AT, task.getCreateTime() == null ? System.currentTimeMillis() : task.getCreateTime().getTime());
        returnClaimResolver.prepareCreated(task, values);
        Map<String, Object> inherited = returnClaimResolver.inherited(task, values, true);
        values.putAll(inherited);
        taskService.setVariablesLocal(task.getId(), values);
        recordReturnClaim(task, inherited);
    }

    /** 必须在业务行锁内调用；AI 生成及表单动作共用此校验，读取真实本地变量。 */
    public void requireClaimed(Long userId, Task task) {
        checkClaimed(userId, task, true);
    }

    /** 评论等查询接口只计算是否允许编辑，不在 GET 中领取或写入审计记录。 */
    public void checkClaimedForRead(Long userId, Task task) {
        checkClaimed(userId, task, false);
    }

    private void checkClaimed(Long userId, Task task, boolean persist) {
        if (task == null) throw exception(TASK_ACCESS_DENIED);
        Map<String, Object> values = taskService.getVariablesLocal(task.getId());
        if (values == null || !required(values)) return; // 旧待办没有标记，维持原规则。
        if (userId == null || !Objects.equals(String.valueOf(userId), task.getAssignee()))
            ClothingNodePageConfig.invalid("请先领取任务，再开始处理");
        if (!claimed(values, task.getAssignee())) {
            Map<String, Object> inherited = returnClaimResolver.inherited(task, values, false);
            if (inherited.isEmpty()) ClothingNodePageConfig.invalid("请先领取任务，再开始处理");
            if (persist) {
                taskService.setVariablesLocal(task.getId(), inherited);
                recordReturnClaim(task, inherited);
            }
        }
    }

    private void recordReturnClaim(Task task, Map<String, Object> inherited) {
        if (!inherited.isEmpty()) taskService.addComment(task.getId(), task.getProcessInstanceId(),
                "TASK_CLAIM_RETURN_V1", JsonUtils.toJsonString(inherited));
    }

    /** 页面服务先校验办理权限；这里在同事务中重新核对身份、冻结和批次。 */
    @Transactional(rollbackFor = Exception.class)
    public void claim(Long userId, Long businessId, String instanceId, String nodeKey, String taskId) {
        var business = businessMapper.selectForUpdate(businessId);
        if (business == null || !Objects.equals(instanceId, business.getProcessInstanceId())) throw exception(TASK_ACCESS_DENIED);
        if (Boolean.TRUE.equals(business.getFrozen())) throw exception(TASK_FROZEN);
        if (!"RUNNING".equals(business.getBusinessStatus())) throw exception(TASK_ACCESS_DENIED);
        Task initial = taskService.createTaskQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
        if (initial == null || !Objects.equals(instanceId, initial.getProcessInstanceId())) throw exception(TASK_ACCESS_DENIED);
        styleAssignmentService.lockBatches(initial);
        Task task = taskService.createNativeTaskQuery()
                .sql("SELECT * FROM ACT_RU_TASK WHERE ID_ = #{id} AND TENANT_ID_ = #{tenant} FOR UPDATE")
                .parameter("id", taskId).parameter("tenant", FlowableUtils.getTenantId()).singleResult();
        if (task == null || task.isSuspended() || userId == null
                || !Objects.equals(String.valueOf(userId), task.getAssignee())
                || !Objects.equals(instanceId, task.getProcessInstanceId())
                || !Objects.equals(nodeKey, task.getTaskDefinitionKey())) throw exception(TASK_ACCESS_DENIED);
        Map<String, Object> values = taskService.getVariablesLocal(taskId);
        if (values == null || !required(values)) ClothingNodePageConfig.invalid("当前待办不需要领取，请按原方式办理");
        if (claimed(values, task.getAssignee())) return;
        Map<String, Object> inherited = returnClaimResolver.inherited(task, values, false);
        if (!inherited.isEmpty()) {
            taskService.setVariablesLocal(taskId, inherited);
            recordReturnClaim(task, inherited);
            return;
        }
        long now = System.currentTimeMillis();
        taskService.setVariablesLocal(taskId, Map.of(CLAIMED_BY, String.valueOf(userId), CLAIMED_AT, now));
        taskService.addComment(taskId, instanceId, "TASK_CLAIM_V1",
                JsonUtils.toJsonString(Map.of("userId", userId, "claimedAt", now)));
    }

    /** 转办可发生在领取前；旧处理区间归档，保留同一 taskId，接手人必须重新领取。 */
    public void resetForTransfer(Task task, Long targetUserId) {
        Map<String, Object> values = taskService.getVariablesLocal(task.getId());
        if (values == null || !required(values)) return;
        Map<String, Object> inherited = returnClaimResolver.inherited(task, values, false);
        if (!inherited.isEmpty()) {
            taskService.setVariablesLocal(task.getId(), inherited);
            values = new HashMap<>(values);
            values.putAll(inherited);
            recordReturnClaim(task, inherited);
        }
        long now = System.currentTimeMillis();
        var periods = periods(values);
        periods.add(Map.of("assignedAt", number(values.get(ASSIGNED_AT)),
                "claimedAt", number(values.get(CLAIMED_AT)), "endTime", now,
                "userId", Objects.toString(task.getAssignee(), "")));
        taskService.setVariablesLocal(task.getId(), Map.of(PERIODS, JsonUtils.toJsonString(periods),
                ASSIGNED_AT, now, CLAIMED_AT, 0L, CLAIMED_BY, ""));
        taskService.addComment(task.getId(), task.getProcessInstanceId(), "TASK_CLAIM_TRANSFER_V1",
                JsonUtils.toJsonString(Map.of("fromUserId", Objects.toString(task.getAssignee(), ""),
                        "toUserId", targetUserId, "resetAt", now)));
    }
}
