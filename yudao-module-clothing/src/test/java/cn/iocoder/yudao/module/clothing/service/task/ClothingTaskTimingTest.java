package cn.iocoder.yudao.module.clothing.service.task;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ClothingTaskTimingTest {
    private ClothingTaskTiming.FreezePeriod freeze(long start, Long end) {
        return new ClothingTaskTiming.FreezePeriod().setStartTime(start).setEndTime(end);
    }
    @Test void noFreezeUsesUnionNotParallelSum() {
        assertEquals(150, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,100}, new long[]{50,150}), List.of(), 200));
    }
    @Test void multipleFreezesSubtractOnlyIntersectionAndDoNotDoubleSubtract() {
        assertEquals(60, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,100}),
                List.of(freeze(-10, 10L), freeze(20,40L), freeze(30,50L), freeze(120,180L)), 200));
    }
    @Test void activeFreezeStopsDurationUntilUnfreeze() {
        var period = freeze(40, null);
        assertEquals(40, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,100}), List.of(period), 100));
        assertEquals(40, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,200}), List.of(period), 200));
        period.setEndTime(100L);
        assertEquals(140, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,200}), List.of(period), 200));
    }
    @Test void noExecutionOrPauseAcrossExecutionGapsCannotProduceNegativeDuration() {
        assertEquals(0, ClothingTaskTiming.effectiveIntervals(List.of(), List.of(freeze(0, null)), 100));
        assertEquals(20, ClothingTaskTiming.effectiveIntervals(List.of(new long[]{0,20}, new long[]{80,100}), List.of(freeze(10,90L)), 100));
    }
}
