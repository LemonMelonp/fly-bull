package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskInfo;
import org.flowable.task.api.history.HistoricTaskInstance;

import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS;

/** 本节点的最新办理状态，不改变整单状态或引擎待办。 */
public final class ClothingTaskNodeStatus {
    public static final Set<String> VALUES = Set.of("WAIT", "REWORK", "REPROCESSING", "APPROVE", "RETURN",
            "REJECT", "CANCEL", "SKIP", "NOT_STARTED", "UNKNOWN");

    private ClothingTaskNodeStatus() { }

    public static String calculate(String node, List<Task> active, List<HistoricTaskInstance> history) {
        List<Task> pending = active.stream().filter(task -> node.equals(task.getTaskDefinitionKey())).toList();
        List<HistoricTaskInstance> ended = history.stream()
                .filter(task -> node.equals(task.getTaskDefinitionKey()) && task.getEndTime() != null).toList();
        HistoricTaskInstance returned = ended.stream().filter(task -> is(task, BpmTaskStatusEnum.RETURN))
                .max(Comparator.comparing(ClothingTaskNodeStatus::end)).orElse(null);
        if (!pending.isEmpty()) {
            long start = pending.stream().map(Task::getCreateTime).filter(Objects::nonNull)
                    .mapToLong(Date::getTime).min().orElse(Long.MAX_VALUE);
            // 当前轮已提交的会签成员不能覆盖仍在办理的成员；只比较本轮开始前的完成记录。
            long completed = ended.stream().filter(task -> is(task, BpmTaskStatusEnum.APPROVE)
                            || is(task, BpmTaskStatusEnum.SKIP))
                    .filter(task -> end(task) <= start).mapToLong(ClothingTaskNodeStatus::end).max().orElse(Long.MIN_VALUE);
            long incoming = history.stream().filter(task -> task.getEndTime() != null
                            && is(task, BpmTaskStatusEnum.RETURN)
                            && node.equals(variables(task).get("returnTargetNodeKey")))
                    .mapToLong(ClothingTaskNodeStatus::end).max().orElse(Long.MIN_VALUE);
            if (incoming > completed) return "REWORK";
            if (returned != null && end(returned) >= completed) return "REPROCESSING";
            return "WAIT";
        }
        if (ended.isEmpty()) return "NOT_STARTED";

        HistoricTaskInstance failed = ended.stream()
                .filter(task -> is(task, BpmTaskStatusEnum.RETURN) || is(task, BpmTaskStatusEnum.REJECT))
                .max(Comparator.comparing(ClothingTaskNodeStatus::end)).orElse(null);
        // 退回后的新任务才属于新轮次，不能让旧的通过/取消记录覆盖最新退回结果。
        List<HistoricTaskInstance> round = failed == null ? ended : ended.stream()
                .filter(task -> start(task) > end(failed)).toList();
        if (round.isEmpty()) return is(failed, BpmTaskStatusEnum.RETURN) ? "RETURN" : "REJECT";

        HistoricTaskInstance latest = round.stream().max(Comparator.comparingLong((HistoricTaskInstance task) -> start(task))
                .thenComparingLong(ClothingTaskNodeStatus::end)).orElseThrow();
        long roundStart = start(latest);
        // 合并时间重叠的会签成员，排除更早的办理轮次。
        long previous;
        do {
            previous = roundStart;
            long boundary = roundStart;
            roundStart = round.stream().filter(task -> end(task) >= boundary)
                    .mapToLong(ClothingTaskNodeStatus::start).min().orElse(boundary);
        } while (roundStart < previous);
        long boundary = roundStart;
        List<HistoricTaskInstance> latestRound = round.stream().filter(task -> end(task) >= boundary).toList();
        if (latestRound.stream().anyMatch(task -> is(task, BpmTaskStatusEnum.APPROVE))) return "APPROVE";
        if (latestRound.stream().anyMatch(task -> is(task, BpmTaskStatusEnum.SKIP))) return "SKIP";
        if (latestRound.stream().anyMatch(task -> is(task, BpmTaskStatusEnum.CANCEL))) return "CANCEL";
        return "UNKNOWN";
    }

    private static boolean is(HistoricTaskInstance task, BpmTaskStatusEnum status) {
        Object value = variables(task).get(TASK_VARIABLE_STATUS);
        return value instanceof Number number && number.intValue() == status.getStatus();
    }

    private static Map<String, Object> variables(HistoricTaskInstance task) {
        return task.getTaskLocalVariables() == null ? Map.of() : task.getTaskLocalVariables();
    }

    private static long start(TaskInfo task) {
        return task.getCreateTime() == null ? Long.MIN_VALUE : task.getCreateTime().getTime();
    }

    private static long end(HistoricTaskInstance task) {
        return task.getEndTime() == null ? Long.MAX_VALUE : task.getEndTime().getTime();
    }
}
