package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ClothingNodePlansTest {
    @Test
    void readsKeyedAndLegacyPlansWithoutUsingAnotherNode() {
        var old = Map.<String, Object>of("nodeName", "AI搭配方案输出", "endTime", "2026-09-28 12:30:00");
        assertEquals(LocalDateTime.of(2026, 9, 28, 12, 30), ClothingNodePlans.deadline(List.of(old), ClothingTaskNodeEnum.STYLING_OUTPUT));
        assertNull(ClothingNodePlans.deadline(List.of(old), ClothingTaskNodeEnum.STYLING_REVIEW));
        var renamed = Map.<String, Object>of("nodeKey", "styling_output", "nodeName", "新名称", "endTime", "2026-09-29T12:30");
        assertEquals(LocalDateTime.of(2026, 9, 29, 12, 30), ClothingNodePlans.deadline(List.of(old, renamed), ClothingTaskNodeEnum.STYLING_OUTPUT));
        var wrongKey = Map.<String, Object>of("nodeKey", "styling_review", "nodeName", "AI搭配方案输出", "endTime", "2026-09-29 12:30:00");
        assertNull(ClothingNodePlans.deadline(List.of(wrongKey), ClothingTaskNodeEnum.STYLING_OUTPUT));
    }

    @Test
    void measuresOnlyRequestedNodeAndAcceptsMinutePrecision() {
        var output = Map.<String, Object>of("nodeKey", "styling_output", "startTime", "2026-09-28 10:00", "endTime", "2026-09-28 12:00");
        var review = Map.<String, Object>of("nodeKey", "styling_review", "startTime", "2026-09-28 12:00:00", "endTime", "2026-09-28 13:00:00");
        assertEquals(7200000L, ClothingNodePlans.plannedDuration(List.of(output, review), ClothingTaskNodeEnum.STYLING_OUTPUT));
        assertEquals(10800000L, ClothingNodePlans.plannedDuration(List.of(output, review), null));
    }

    @Test
    void normalizesWithoutMutatingOrDiscardingLegacyData() {
        var saved = Map.<String, Object>of("nodeName", "样衣交付", "endTime", "2026-09-28T12:30", "custom", "kept");
        var normalized = ClothingNodePlans.normalize(List.of(saved)).get(0);
        assertEquals("sample_delivery", normalized.get("nodeKey"));
        assertEquals("2026-09-28 12:30:00", normalized.get("endTime"));
        assertEquals("kept", normalized.get("custom"));
        assertFalse(saved.containsKey("nodeKey"));
    }

    @Test
    void acceptsSameInstantPlansWithZeroDuration() {
        var plan = Map.<String, Object>of("nodeKey", "styling_output", "startTime", "2026-10-28 00:00:00", "endTime", "2026-10-28 00:00:00");
        var normalized = ClothingNodePlans.normalize(List.of(plan));
        assertEquals("2026-10-28 00:00:00", normalized.get(0).get("startTime"));
        assertEquals("2026-10-28 00:00:00", normalized.get(0).get("endTime"));
        assertEquals(0L, ClothingNodePlans.plannedDuration(normalized, null));
    }

    @Test
    void acceptsIdenticalOverlappingAndOutOfOrderNodeSchedules() {
        var plans = List.of(
                Map.<String, Object>of("nodeKey", "model_generation", "startTime", "2026-10-30 00:00:00", "endTime", "2026-11-04 00:00:00"),
                Map.<String, Object>of("nodeKey", "model_review", "startTime", "2026-10-30 00:00:00", "endTime", "2026-11-04 00:00:00"),
                Map.<String, Object>of("nodeKey", "action_generation", "startTime", "2026-10-31 00:00:00", "endTime", "2026-11-05 00:00:00"),
                Map.<String, Object>of("nodeKey", "action_review", "startTime", "2026-10-29 00:00:00", "endTime", "2026-11-02 00:00:00"));
        assertEquals(plans, ClothingNodePlans.normalize(plans));
    }
    @Test
    void rejectsDuplicateNodesAndInvalidTimeRanges() {
        var plan = Map.<String, Object>of("nodeKey", "styling_output");
        assertThrows(ServiceException.class, () -> ClothingNodePlans.normalize(List.of(plan, plan)));
        assertThrows(ServiceException.class, () -> ClothingNodePlans.normalize(List.of(Map.of("startTime", "wrong"))));
        assertThrows(ServiceException.class, () -> ClothingNodePlans.normalize(List.of(Map.of("startTime", "2026-09-28 12:00", "endTime", "2026-09-28 11:00"))));
    }
}
