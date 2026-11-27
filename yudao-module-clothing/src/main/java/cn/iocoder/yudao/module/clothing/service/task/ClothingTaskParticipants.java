package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskOperationGuard;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskInfo;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/** 展示元数据，不参与权限、选人或流转；以多实例根执行 ID 区分真实轮次。 */
@Component
public class ClothingTaskParticipants implements BpmTaskOperationGuard {
    static final String ROUND_VARIABLE = "clothingDisplayRoundId";
    @Resource private RuntimeService runtimeService;
    @Resource private TaskService taskService;

    @Override public void validate(Long userId, String taskId, String operation) {
        // 仅采集展示元数据，办理校验继续由已有 guard 负责。
    }

    @Override public void taskCreated(Task task) {
        if (task.getProcessDefinitionId() == null || !task.getProcessDefinitionId().startsWith("clothing_new_product:")) return;
        String roundId = null;
        if (task.getParentTaskId() != null) {
            Object parentRound = taskService.getVariableLocal(task.getParentTaskId(), ROUND_VARIABLE);
            if (parentRound instanceof String value) roundId = value;
        }
        if (roundId == null) roundId = runtimeRound(task);
        taskService.setVariableLocal(task.getId(), ROUND_VARIABLE, roundId != null ? roundId : task.getId());
    }

    private String runtimeRound(TaskInfo task) {
        String executionId = task.getExecutionId();
        Set<String> visited = new HashSet<>();
        while (executionId != null && visited.add(executionId)) {
            var execution = runtimeService.createExecutionQuery().executionId(executionId).singleResult();
            if (execution == null || !Objects.equals(task.getTaskDefinitionKey(), execution.getActivityId())) return null;
            if (runtimeService.getVariableLocal(executionId, "nrOfInstances") instanceof Number) return executionId;
            executionId = execution.getParentId();
        }
        return null;
    }

    public void populate(ClothingProcessDetailRespVO response, BpmnModel model, List<HistoricTaskInstance> tasks) {
        Map<String, String> modes = new LinkedHashMap<>();
        if (model != null) BpmnModelUtils.getBpmnModelElements(model, UserTask.class)
                .forEach(node -> modes.put(node.getId(), mode(node)));
        response.setNodeApprovalModes(modes);
        Map<String, ClothingProcessDetailRespVO.TaskParticipation> participants = new LinkedHashMap<>();
        for (HistoricTaskInstance task : tasks) {
            String mode = modes.get(task.getTaskDefinitionKey());
            String roundId = null;
            Object recorded = task.getTaskLocalVariables() == null ? null : task.getTaskLocalVariables().get(ROUND_VARIABLE);
            if (recorded instanceof String value && !value.isBlank()) roundId = value;
            else if ("SINGLE".equals(mode)) roundId = task.getId();
            // 兼容升级前尚未结束的待办，只读运行时真实根执行，不按时间猜测已结束历史。
            else if (mode != null && task.getEndTime() == null) roundId = runtimeRound(task);
            participants.put(task.getId(), new ClothingProcessDetailRespVO.TaskParticipation(roundId,
                    "ANY".equals(mode) && "MI_END".equals(task.getDeleteReason())));
        }
        // 加签子任务属于父任务所在轮次，不新增执行轮次。
        Map<String, HistoricTaskInstance> byId = tasks.stream().collect(Collectors.toMap(HistoricTaskInstance::getId, t -> t));
        for (HistoricTaskInstance task : tasks) {
            HistoricTaskInstance root = task;
            Set<String> visited = new HashSet<>();
            while (root.getParentTaskId() != null && visited.add(root.getId()) && byId.containsKey(root.getParentTaskId()))
                root = byId.get(root.getParentTaskId());
            if (root != task) {
                var parent = participants.get(root.getId());
                participants.put(task.getId(), new ClothingProcessDetailRespVO.TaskParticipation(parent.roundId(),
                        participants.get(task.getId()).orSignCanceled()));
            }
        }
        response.setTaskParticipation(participants);
    }

    private static String mode(UserTask node) {
        var loop = node.getLoopCharacteristics();
        if (loop == null) return "SINGLE";
        if (loop.isSequential()) return "SEQUENTIAL";
        String condition = Objects.toString(loop.getCompletionCondition(), "").replaceAll("\\s+", "");
        if ("${nrOfCompletedInstances>0}".equals(condition)) return "ANY";
        if (condition.isEmpty() || Set.of("${nrOfCompletedInstances>=nrOfInstances}", "${nrOfCompletedInstances==nrOfInstances}",
                "${nrOfCompletedInstances/nrOfInstances>=1}", "${nrOfCompletedInstances/nrOfInstances>=1.0}").contains(condition)) return "ALL";
        if (condition.matches("\\$\\{nrOfCompletedInstances/nrOfInstances>=(0(?:\\.\\d+)?|1(?:\\.0+)?)\\}")) return "RATIO";
        return "MULTI";
    }
}
