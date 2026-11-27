package cn.iocoder.yudao.module.clothing.service.task;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ClothingDispatchPlansTest {
    @Test
    void completesAllFourDispatchesIncludingCrossMonthLeapYearAndYearEnd() {
        String[][] pairs = {
                {"styling_review", "image_dispatch", "2026-10-28", "2026-10-29"},
                {"action_image_review", "retouch_dispatch", "2026-10-31", "2026-11-01"},
                {"retouch_review", "page_dispatch", "2028-02-28", "2028-02-29"},
                {"page_review", "listing_dispatch", "2026-12-31", "2027-01-01"}
        };
        for (var pair : pairs) {
            var review = plan(pair[0], null, pair[2] + " 12:30:00");
            var definitions = List.of(review, plan(pair[1], null, null));
            var result = ClothingDispatchPlans.complete(List.of(review), null, definitions, null);
            var dispatch = ClothingNodePlans.findByKey(result, pair[1]);
            assertEquals(pair[2] + " 00:00:00", dispatch.get("startTime"));
            assertEquals(pair[3] + " 23:59:59", dispatch.get("endTime"));
            assertEquals(pair[2] + " 12:30:00", result.get(0).get("endTime"));
            assertNull(review.get("startTime"));
        }
    }

    @Test
    void changedReviewMovesGeneratedDispatchButPreservesManualAndPartialSchedules() {
        var oldReview = plan("styling_review", null, "2026-10-28 23:59:59");
        var newReview = plan("styling_review", null, "2026-11-02 23:59:59");
        var generated = plan("image_dispatch", "2026-10-29 00:00:00", "2026-10-29 23:59:59");
        var definitions = List.of(newReview, generated);
        var moved = ClothingDispatchPlans.complete(definitions, List.of(oldReview, generated), definitions, "styling_review");
        assertEquals("2026-11-02 00:00:00", moved.get(1).get("startTime"));
        assertEquals("2026-11-03 23:59:59", moved.get(1).get("endTime"));
        for (var manual : List.of(
                plan("image_dispatch", "2026-11-05 09:00:00", "2026-11-06 17:00:00"),
                plan("image_dispatch", null, "2026-11-05 17:00:00"))) {
            var kept = ClothingDispatchPlans.complete(List.of(newReview, manual),
                    List.of(oldReview, manual), definitions, "styling_review");
            assertEquals(manual.get("startTime"), kept.get(1).get("startTime"));
            assertEquals(manual.get("endTime"), kept.get(1).get("endTime"));
        }
    }

    @Test
    void absentTargetAndEmptyReviewDoNotInventPlansOrEraseExistingDispatch() {
        var review = plan("styling_review", null, "2026-10-28 23:59:59");
        assertEquals(1, ClothingDispatchPlans.complete(List.of(review), null, List.of(review), null).size());
        var emptyReview = plan("styling_review", null, null);
        var dispatch = plan("image_dispatch", "2026-10-29 00:00:00", "2026-10-29 23:59:59");
        var plans = List.of(emptyReview, dispatch);
        assertEquals(dispatch, ClothingDispatchPlans.complete(plans, List.of(review, dispatch), plans, null).get(1));
    }

    @Test
    void editingDispatchDoesNotChangeItOrFillOtherReviewsTargets() {
        var review = plan("styling_review", null, "2026-10-28 23:59:59");
        var dispatch = plan("image_dispatch", null, null);
        var plans = List.of(review, dispatch);
        assertEquals(dispatch, ClothingDispatchPlans.complete(plans, null, plans, "image_dispatch").get(1));
    }

    @Test
    void supportsCustomModelIdsAndFullWidthReviewNamesWithoutUsingWrongKey() {
        var review = plan("Activity_review", null, "2026-10-31 23:59:59");
        review.put("nodeName", "AI图片审核任务（动作图）");
        var dispatch = plan("Activity_dispatch", null, null);
        dispatch.put("nodeName", "修图任务分发");
        var plans = List.of(review, dispatch);
        assertEquals("2026-10-31 00:00:00", ClothingDispatchPlans.complete(plans, null, plans, "Activity_review").get(1).get("startTime"));
        review.put("nodeKey", "model_image_review");
        assertNull(ClothingDispatchPlans.complete(plans, null, plans, null).get(1).get("startTime"));
    }

    @Test
    void newTwoDayGeneratedPlanFollowsReviewChangesAndRemainsStableOnSave() {
        var oldReview = plan("styling_review", null, "2026-10-28 23:59:59");
        var generated = plan("image_dispatch", "2026-10-28 00:00:00", "2026-10-29 23:59:59");
        var old = List.of(oldReview, generated);
        assertEquals(old, ClothingDispatchPlans.complete(old, old, old, null));
        var updated = plan("styling_review", null, "2026-11-02 23:59:59");
        var current = List.of(updated, generated);
        var moved = ClothingDispatchPlans.complete(current, old, current, "styling_review");
        assertEquals("2026-11-02 00:00:00", moved.get(1).get("startTime"));
        assertEquals("2026-11-03 23:59:59", moved.get(1).get("endTime"));
    }

    private Map<String, Object> plan(String key, String start, String end) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodeKey", key);
        result.put("nodeName", key);
        result.put("startTime", start);
        result.put("endTime", end);
        return result;
    }
}
