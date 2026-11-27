package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.Test;
import java.util.*;
import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingTaskClaimStateTest {
    private Task task(String user, Map<String, Object> values) {
        Task task = mock(Task.class);
        when(task.getAssignee()).thenReturn(user);
        when(task.getCreateTime()).thenReturn(new Date(1000));
        when(task.getTaskLocalVariables()).thenReturn(values);
        return task;
    }
    @Test void oldTasksAndNullRemainLegacy() {
        assertFalse(info(null, List.of(), 5000).required());
        assertEquals("LEGACY", info(task("7", Map.of()), List.of(), 5000).status());
    }
    @Test void waitingDoesNotCountAsProcessing() {
        var info = info(task("7", Map.of(REQUIRED, true, ASSIGNED_AT, 1000L)), List.of(), 5000);
        assertEquals("WAIT_CLAIM", info.status()); assertEquals(4000, info.waitingDuration());
        assertEquals(0, info.processingDuration()); assertNull(info.claimedAt());
    }
    @Test void individualClaimCannotUnlockAnotherAssignee() {
        var values = Map.<String, Object>of(REQUIRED, true, ASSIGNED_AT, 1000L, CLAIMED_BY, "7", CLAIMED_AT, 2000L);
        assertEquals("CLAIMED", info(task("7", values), List.of(), 5000).status());
        assertEquals("WAIT_CLAIM", info(task("8", values), List.of(), 5000).status());
    }
    @Test void processingDeductsFreezeAndKeepsWaitingSeparate() {
        var values = Map.<String, Object>of(REQUIRED, true, ASSIGNED_AT, 1000L, CLAIMED_BY, "7", CLAIMED_AT, 2000L);
        var pause = new ClothingTaskTiming.FreezePeriod().setStartTime(3000L).setEndTime(4000L);
        var info = info(task("7", values), List.of(pause), 6000);
        assertEquals(1000, info.waitingDuration()); assertEquals(3000, info.processingDuration());
    }
    @Test void transferredIntervalsArePreservedWithoutCountingWaitingAsWork() {
        var periods = List.of(Map.of("assignedAt", 1000L, "claimedAt", 2000L, "endTime", 4000L));
        var info = info(task("8", Map.of(REQUIRED, true, ASSIGNED_AT, 4000L, PERIODS, JsonUtils.toJsonString(periods))), List.of(), 6000);
        assertEquals("WAIT_CLAIM", info.status()); assertEquals(3000, info.waitingDuration());
        assertEquals(2000, info.processingDuration());
    }
    @Test void endedTaskStopsBothClocks() {
        var task = mock(HistoricTaskInstance.class);
        when(task.getAssignee()).thenReturn("7"); when(task.getEndTime()).thenReturn(new Date(5000));
        when(task.getTaskLocalVariables()).thenReturn(Map.of(REQUIRED, true, ASSIGNED_AT, 1000L, CLAIMED_BY, "7", CLAIMED_AT, 2000L));
        var info = info(task, List.of(), 9000);
        assertEquals("FINISHED", info.status()); assertEquals(1000, info.waitingDuration());
        assertEquals(3000, info.processingDuration());
    }

    @Test void inheritedReturnStartsNewClockAndStillDeductsFreezeWithoutMutatingOldVariables() {
        var values = Map.<String, Object>of(REQUIRED, true, ASSIGNED_AT, 1000L);
        var info = info(task("7", values),
                List.of(new ClothingTaskTiming.FreezePeriod().setStartTime(2000L).setEndTime(3000L)), 6000L,
                Map.of(CLAIMED_BY, "7", CLAIMED_AT, 1000L));
        assertEquals("CLAIMED", info.status()); assertEquals(0, info.waitingDuration());
        assertEquals(4000, info.processingDuration()); assertFalse(values.containsKey(CLAIMED_AT));
    }
}
