package cn.iocoder.yudao.module.clothing.service.task;

import lombok.Data;
import org.flowable.task.api.history.HistoricTaskInstance;
import java.util.*;

/** 执行区间取并集（并行处理不叠加），再扣除冻结区间的交集。截止日期不在此处调整。 */
public final class ClothingTaskTiming {
    private ClothingTaskTiming() { }
    @Data
    public static class FreezePeriod {
        private Long startTime;
        private Long endTime;
        private Long frozenBy;
        private Long unfrozenBy;
        private String reason;
    }
    public static long effective(List<HistoricTaskInstance> tasks, List<FreezePeriod> freezes, long now) {
        List<long[]> work = new ArrayList<>();
        for (HistoricTaskInstance task : tasks) {
            if (task.getCreateTime() != null) work.add(new long[]{task.getCreateTime().getTime(),
                    task.getEndTime() == null ? now : task.getEndTime().getTime()});
        }
        return effectiveIntervals(work, freezes, now);
    }
    public static long effectiveIntervals(List<long[]> work, List<FreezePeriod> freezes, long now) {
        List<long[]> intervals = union(work);
        List<long[]> paused = new ArrayList<>();
        if (freezes != null) for (FreezePeriod freeze : freezes) {
            if (freeze.getStartTime() != null) paused.add(new long[]{freeze.getStartTime(),
                    freeze.getEndTime() == null ? now : freeze.getEndTime()});
        }
        paused = union(paused);
        long total = 0;
        for (long[] interval : intervals) {
            long elapsed = interval[1] - interval[0];
            for (long[] freeze : paused) elapsed -= Math.max(0,
                    Math.min(interval[1], freeze[1]) - Math.max(interval[0], freeze[0]));
            total += Math.max(0, elapsed);
        }
        return total;
    }
    private static List<long[]> union(List<long[]> values) {
        List<long[]> result = new ArrayList<>();
        values.stream().filter(value -> value[1] > value[0]).sorted(Comparator.comparingLong(value -> value[0]))
                .forEach(value -> {
                    if (result.isEmpty() || result.get(result.size() - 1)[1] < value[0]) result.add(value.clone());
                    else result.get(result.size() - 1)[1] = Math.max(result.get(result.size() - 1)[1], value[1]);
                });
        return result;
    }
}
