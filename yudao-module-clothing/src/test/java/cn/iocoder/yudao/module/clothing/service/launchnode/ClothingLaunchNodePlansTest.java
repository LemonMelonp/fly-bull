package cn.iocoder.yudao.module.clothing.service.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ClothingLaunchNodePlansTest {
    @Test
    void stylingStartUsesEarlierDayWithoutMovingDeadline() {
        String[][] cases = {
                {"2026-10-20", "2026-10-01", "2026-10-01"},
                {"2026-10-20", "2026-10-20", "2026-10-20"},
                {"2026-10-20", "2026-10-21", "2026-10-21"},
                {"2026-10-20", "2026-10-28", "2026-10-21"},
                {"2027-01-01", "2026-12-31", "2026-12-31"},
                {"2026-12-31", "2027-01-03", "2027-01-01"},
                {"2028-03-01", "2028-02-29", "2028-02-29"}
        };
        for (var item : cases) {
            var dates = Map.of("styling_review", LocalDate.parse(item[1]).atTime(13, 14, 15));
            var row = ClothingLaunchNodeImportExcelVO.builder().planDates(dates).build();
            ClothingLaunchNodePlans.apply(row, List.of(node("styling_output", "AI方案输出"),
                    node("styling_review", "AI方案审核")), LocalDate.parse(item[0]));
            for (var plan : row.getNodePlans()) {
                assertEquals(item[2] + " 00:00:00", plan.get("startTime"));
                assertEquals(item[1] + " 23:59:59", plan.get("endTime"));
            }
            assertEquals(dates, row.getPlanDates());
        }
    }

    @Test
    void missingStylingDeadlineKeepsNextDayStartAndWarning() {
        var row = ClothingLaunchNodeImportExcelVO.builder().build();
        ClothingLaunchNodePlans.apply(row, List.of(node("styling_output", "AI方案输出"),
                node("styling_review", "AI方案审核")), LocalDate.of(2026, 12, 31));
        for (var plan : row.getNodePlans()) {
            assertEquals("2027-01-01 00:00:00", plan.get("startTime"));
            assertNull(plan.get("endTime"));
        }
        assertFalse(row.getWarnings().isEmpty());
    }

    @Test
    void calculatesAllSixteenNodesFromBusinessDatesInsteadOfSequentialDurations() {
        var source = Map.of("styling_review", LocalDateTime.parse("2026-10-28T13:14:15"),
                "action_image_review", LocalDateTime.parse("2026-11-04T08:00:00"),
                "model_image_review", LocalDateTime.parse("2026-12-01T00:00:00"),
                "retouch_review", LocalDateTime.parse("2026-11-11T00:00:00"),
                "page_review", LocalDateTime.parse("2026-11-19T00:00:00"),
                "listing", LocalDateTime.parse("2026-11-23T12:00:00"));
        String[][] expected = {
            {"styling_dispatch", "2026-10-20", "2026-10-21"},
            {"styling_output", "2026-10-21", "2026-10-28"},
            {"styling_review", "2026-10-21", "2026-10-28"},
            {"image_dispatch", "2026-10-28", "2026-10-29"},
            {"model_image_generate", "2026-10-29", "2026-11-04"},
            {"model_image_review", "2026-10-29", "2026-11-04"},
            {"action_image_generate", "2026-10-29", "2026-11-04"},
            {"action_image_review", "2026-10-29", "2026-11-04"},
            {"retouch_dispatch", "2026-11-04", "2026-11-05"},
            {"retouch", "2026-11-05", "2026-11-11"},
            {"retouch_review", "2026-11-05", "2026-11-11"},
            {"page_dispatch", "2026-11-11", "2026-11-12"},
            {"page_make", "2026-11-12", "2026-11-19"},
            {"page_review", "2026-11-12", "2026-11-19"},
            {"listing_dispatch", "2026-11-19", "2026-11-20"},
            {"listing", "2026-11-20", "2026-11-23"}
        };
        var row = ClothingLaunchNodeImportExcelVO.builder().planDates(source).build();
        ClothingLaunchNodePlans.apply(row, Arrays.stream(expected).map(e -> node(e[0], e[0])).toList(), LocalDate.of(2026, 10, 20));
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i][1] + " 00:00:00", row.getNodePlans().get(i).get("startTime"), expected[i][0]);
            assertEquals(expected[i][2] + " 23:59:59", row.getNodePlans().get(i).get("endTime"), expected[i][0]);
        }
        assertTrue(row.getWarnings().isEmpty());
        assertEquals(source, row.getPlanDates());
    }

    @Test
    void matchesCustomModelKeysAndAliasesButDoesNotCreateMissingNodes() {
        var row = ClothingLaunchNodeImportExcelVO.builder().planDates(Map.of(
                "styling_review", LocalDateTime.parse("2026-10-28T00:00:00"),
                "action_image_review", LocalDateTime.parse("2026-11-04T00:00:00"))).build();
        ClothingLaunchNodePlans.apply(row, List.of(node("Activity_1", "AI搭配方案任务分配"),
                node("Activity_2", "AI图片审核任务（模特图）")), LocalDate.of(2026, 10, 20));
        assertEquals(2, row.getNodePlans().size());
        assertEquals("Activity_2", row.getNodePlans().get(1).get("nodeKey"));
        assertEquals("2026-10-29 00:00:00", row.getNodePlans().get(1).get("startTime"));
        assertEquals("2026-11-04 23:59:59", row.getNodePlans().get(1).get("endTime"));
    }

    @Test
    void missingSourcesStayEmptyAndListingNeverFallsBackToProductListingDate() {
        var row = ClothingLaunchNodeImportExcelVO.builder().listingTime(LocalDateTime.parse("2026-11-30T00:00:00")).build();
        ClothingLaunchNodePlans.apply(row, List.of(node("model_image_generate", "模特图"), node("listing", "上新")), LocalDate.of(2026, 10, 20));
        assertTrue(row.getNodePlans().stream().allMatch(p -> p.get("startTime") == null && p.get("endTime") == null));
        assertFalse(row.getWarnings().isEmpty());
    }

    @Test
    void handlesLeapDayAndYearBoundaryWithoutCarryingSourceTime() {
        var row = ClothingLaunchNodeImportExcelVO.builder().planDates(Map.of(
                "styling_review", LocalDateTime.parse("2028-02-28T23:12:00"),
                "page_review", LocalDateTime.parse("2028-12-30T12:00:00"),
                "listing", LocalDateTime.parse("2028-12-31T19:00:00"))).build();
        ClothingLaunchNodePlans.apply(row, List.of(node("image_dispatch", "分发"), node("listing", "上新")), LocalDate.of(2028, 2, 20));
        assertEquals("2028-02-29 23:59:59", row.getNodePlans().get(0).get("endTime"));
        assertEquals("2028-12-31 23:59:59", row.getNodePlans().get(1).get("endTime"));
    }

    private Map<String, Object> node(String key, String name) {
        return Map.of("nodeKey", key, "nodeName", name);
    }
}
