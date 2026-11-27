package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.impl.persistence.entity.ExecutionEntity;
import org.flowable.engine.impl.util.CommandContextUtil;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskInfo;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Component;

import java.util.*;

import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;

/** 只恢复本次退回、上一轮同一办理人的领取资格，不恢复成果或改变流程指派。 */
@Component
public class ClothingReturnClaimResolver {
    static final String RETURN_SOURCE = "notificationReturnSourceTaskId";
    static final String ROUND = "clothingClaimRoundId";
    static final String ROOT_SOURCE = "clothingClaimReturnSourceTaskId";
    static final String AUTO_FROM = "clothingClaimAutoFromTaskId";
    @Resource private HistoryService historyService;
    @Resource private RuntimeService runtimeService;
    @Resource private RepositoryService repositoryService;
    @Resource private BpmStyleAssignmentBatchMapper batchMapper;

    /** 多实例根随本轮结束而删除；顺序任务后续创建时仍能识别本轮退回，不能用流程级永久标记。 */
    public void prepareCreated(Task task, Map<String, Object> values) {
        ExecutionEntity execution = CommandContextUtil.getCommandContext() == null || task.getExecutionId() == null
                ? null : CommandContextUtil.getExecutionEntityManager().findById(task.getExecutionId());
        while (execution != null && !execution.isMultiInstanceRoot()) execution = execution.getParent();
        // 外层多实例子流程不代表这个用户节点的轮次，不能跨内部节点沿用来源。
        if (execution != null && !Objects.equals(execution.getActivityId(), task.getTaskDefinitionKey())) execution = null;
        values.put(ROUND, execution == null ? task.getId() : execution.getId());
        if (execution == null) return;
        Object source = values.get(RETURN_SOURCE);
        if (source instanceof String id && !id.isBlank()) execution.setVariableLocal(ROOT_SOURCE, id);
        else if (execution.getVariableLocal(ROOT_SOURCE) instanceof String id && !id.isBlank()) {
            values.put(RETURN_SOURCE, id);
        }
    }

    public Map<String, Object> inherited(TaskInfo task, Map<String, Object> values, boolean creating) {
        if (task == null || !required(values) || claimed(values, task.getAssignee())
                || task.getAssignee() == null || task.getAssignee().isBlank()
                || task.getCreateTime() == null || number(values.get(CLAIMED_AT)) > 0
                || !periods(values).isEmpty()
                || task instanceof HistoricTaskInstance historic && historic.getEndTime() != null) return Map.of();
        String sourceId = returnSource(task, values);
        if (sourceId == null) return Map.of();
        HistoricTaskInstance source = historyService.createHistoricTaskInstanceQuery().taskId(sourceId)
                .taskTenantId(task.getTenantId()).includeTaskLocalVariables().singleResult();
        if (source == null || !Objects.equals(source.getProcessInstanceId(), task.getProcessInstanceId())
                || !Objects.equals(source.getProcessDefinitionId(), task.getProcessDefinitionId())
                || !Objects.equals(variables(source).get("returnTargetNodeKey"), task.getTaskDefinitionKey())
                || source.getCreateTime() == null) return Map.of();
        HistoricTaskInstance previous = previousTask(task, source, creating);
        if (previous == null || previous.getDeleteReason() != null
                || !Objects.equals(previous.getAssignee(), task.getAssignee())
                || !Objects.equals(previous.getFormKey(), task.getFormKey())
                || !claimed(variables(previous), task.getAssignee())) return Map.of();
        long assigned = number(values.get(ASSIGNED_AT));
        if (assigned == 0) assigned = task.getCreateTime().getTime();
        // 本轮从创建时开始处理，不把上一轮完成到本轮退回之间的审核时间计入。
        return Map.of(CLAIMED_BY, task.getAssignee(), CLAIMED_AT, assigned,
                AUTO_FROM, previous.getId(), RETURN_SOURCE, sourceId);
    }

    private String returnSource(TaskInfo task, Map<String, Object> values) {
        if (values.get(RETURN_SOURCE) instanceof String id && !id.isBlank()) return id;
        // 兼容上线前已进入顺序返工的后续待办：仅使用同一个执行、同一节点的退回来源。
        if (!sequential(task) || task.getExecutionId() == null) return null;
        Object inherited = runtimeService.getVariable(task.getExecutionId(), ROOT_SOURCE);
        if (inherited instanceof String id && !id.isBlank()) return id;
        return historyService.createHistoricTaskInstanceQuery().processInstanceId(task.getProcessInstanceId())
                .taskTenantId(task.getTenantId()).taskDefinitionKey(task.getTaskDefinitionKey())
                .executionId(task.getExecutionId()).includeTaskLocalVariables().orderByHistoricTaskInstanceStartTime().desc()
                .list().stream().filter(row -> row.getCreateTime() != null
                        && !row.getCreateTime().after(task.getCreateTime()))
                .map(row -> variables(row).get(RETURN_SOURCE)).filter(String.class::isInstance)
                .map(String.class::cast).filter(id -> !id.isBlank()).findFirst().orElse(null);
    }

    private HistoricTaskInstance previousTask(TaskInfo task, HistoricTaskInstance source, boolean creating) {
        var batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), false);
        if (batch != null) {
            // 有分款批次时只接受精确的相邻返工轮次；重新分发绝不能回退查询旧领取历史。
            if (!"ACTIVE".equals(batch.getStatus()) || !source.getId().equals(batch.getReworkSourceTaskId())
                    || batch.getTaskIdsJson() == null || batch.getAssigneesJson() == null
                    || !creating && !Objects.equals(batch.getTaskIdsJson().get(task.getAssignee()), task.getId())) return null;
            var previous = batchMapper.previousRound(batch);
            if (previous == null || !"INVALID".equals(previous.getStatus())
                    || !Objects.equals(previous.getTargetFormVersionId(), batch.getTargetFormVersionId())
                    || !Objects.equals(previous.getAssigneesJson(), batch.getAssigneesJson())
                    || previous.getTaskIdsJson() == null) return null;
            String id = previous.getTaskIdsJson().get(task.getAssignee());
            if (id == null) return null;
            var old = historyService.createHistoricTaskInstanceQuery().taskId(id).taskTenantId(task.getTenantId())
                    .includeTaskLocalVariables().singleResult();
            return eligiblePrevious(old, task, source) ? old : null;
        }
        List<HistoricTaskInstance> history = historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(task.getProcessInstanceId()).taskTenantId(task.getTenantId())
                .taskDefinitionKey(task.getTaskDefinitionKey()).finished().includeTaskLocalVariables()
                .orderByHistoricTaskInstanceStartTime().desc().list().stream()
                .filter(old -> eligiblePrevious(old, task, source)).toList();
        if (history.isEmpty()) return null;
        HistoricTaskInstance latest = history.get(0);
        Object round = variables(latest).get(ROUND);
        boolean sequential = sequential(task);
        // 新任务有精确多实例轮次；旧顺序任务使用本轮执行 ID，旧并行任务使用与最新任务重叠的办理区间。
        return history.stream().filter(old -> round != null ? round.equals(variables(old).get(ROUND))
                        : sequential ? Objects.equals(latest.getExecutionId(), old.getExecutionId())
                        : !old.getEndTime().before(latest.getCreateTime()))
                .filter(old -> Objects.equals(old.getAssignee(), task.getAssignee()))
                .findFirst().orElse(null);
    }

    private boolean eligiblePrevious(HistoricTaskInstance old, TaskInfo task, HistoricTaskInstance source) {
        return old != null && old.getEndTime() != null && old.getCreateTime() != null
                && !old.getId().equals(task.getId())
                && Objects.equals(old.getProcessInstanceId(), task.getProcessInstanceId())
                && Objects.equals(old.getProcessDefinitionId(), task.getProcessDefinitionId())
                && Objects.equals(old.getTaskDefinitionKey(), task.getTaskDefinitionKey())
                && !old.getEndTime().after(source.getCreateTime());
    }

    private boolean sequential(TaskInfo task) {
        var model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        var element = model == null ? null : model.getFlowElement(task.getTaskDefinitionKey());
        return element instanceof UserTask userTask && userTask.getLoopCharacteristics() != null
                && userTask.getLoopCharacteristics().isSequential();
    }
}
