package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import org.flowable.task.api.TaskInfo;
import org.flowable.task.api.history.HistoricTaskInstance;
import java.util.*;

/** 领取属于真实待办的当前指派；不替代 TASK_STATUS，也不扩张款式授权。 */
public final class ClothingTaskClaimState {
    private ClothingTaskClaimState() { }
    public static final String REQUIRED = "clothingClaimRequired";
    public static final String ASSIGNED_AT = "clothingClaimAssignedAt";
    public static final String CLAIMED_BY = "clothingClaimedBy";
    public static final String CLAIMED_AT = "clothingClaimedAt";
    public static final String PERIODS = "clothingClaimPeriods";
    public record Info(boolean required, String status, String claimedBy, Long claimedAt,
                       long waitingDuration, long processingDuration) { }

    public static Map<String, Object> variables(TaskInfo task) {
        return task == null || task.getTaskLocalVariables() == null ? Map.of() : task.getTaskLocalVariables();
    }
    public static boolean required(Map<String, Object> values) { return Boolean.TRUE.equals(values.get(REQUIRED)); }
    public static boolean claimed(Map<String, Object> values, String assignee) {
        return assignee != null && !assignee.isBlank() && assignee.equals(values.get(CLAIMED_BY))
                && number(values.get(CLAIMED_AT)) > 0;
    }
    public static List<Map<String, Object>> periods(Map<String, Object> values) {
        Object json = values.get(PERIODS);
        return json instanceof String text ? new ArrayList<>(JsonUtils.parseObject(text,
                new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() { })) : new ArrayList<>();
    }
    public static long number(Object value) { return value instanceof Number n ? n.longValue() : 0; }

    public static Info info(TaskInfo task, List<ClothingTaskTiming.FreezePeriod> freezes, long now) {
        return info(task, freezes, now, Map.of());
    }

    /** 查询仅计算经核验的存量返工状态；实际办理在原有锁内持久化，GET 不修改工作流。 */
    public static Info info(TaskInfo task, List<ClothingTaskTiming.FreezePeriod> freezes, long now,
                            Map<String, Object> inherited) {
        Map<String, Object> values = new HashMap<>(variables(task));
        values.putAll(inherited);
        if (!required(values)) return new Info(false, "LEGACY", null, null, 0, 0);
        long end = task instanceof HistoricTaskInstance historic && historic.getEndTime() != null
                ? historic.getEndTime().getTime() : now;
        long assigned = number(values.get(ASSIGNED_AT));
        if (assigned == 0 && task.getCreateTime() != null) assigned = task.getCreateTime().getTime();
        boolean claimed = claimed(values, task.getAssignee());
        long claimTime = claimed ? number(values.get(CLAIMED_AT)) : 0;
        List<Map<String, Object>> periods = periods(values);
        periods.add(Map.of("assignedAt", assigned, "claimedAt", claimTime, "endTime", end));
        long waiting = 0;
        List<long[]> work = new ArrayList<>();
        for (Map<String, Object> period : periods) {
            long start = number(period.get("assignedAt"));
            long accepted = number(period.get("claimedAt"));
            long finish = number(period.get("endTime"));
            waiting += Math.max(0, (accepted > 0 ? Math.min(accepted, finish) : finish) - start);
            if (accepted > 0) work.add(new long[]{accepted, finish});
        }
        String status = task instanceof HistoricTaskInstance historic && historic.getEndTime() != null
                ? "FINISHED" : claimed ? "CLAIMED" : "WAIT_CLAIM";
        return new Info(true, status, claimed ? task.getAssignee() : null, claimTime > 0 ? claimTime : null,
                waiting, ClothingTaskTiming.effectiveIntervals(work, freezes, now));
    }
}
