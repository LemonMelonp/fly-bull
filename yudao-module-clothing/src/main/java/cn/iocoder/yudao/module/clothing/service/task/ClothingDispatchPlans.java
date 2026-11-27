package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import java.time.LocalDateTime;
import java.util.*;

/** 分发从审核截止日当天开始，到次日结束。 */
public final class ClothingDispatchPlans {
    private ClothingDispatchPlans() { }

    private static final Map<ClothingTaskNodeEnum, ClothingTaskNodeEnum> PAIRS = Map.of(
            ClothingTaskNodeEnum.STYLING_REVIEW, ClothingTaskNodeEnum.IMAGE_DISPATCH,
            ClothingTaskNodeEnum.ACTION_IMAGE_REVIEW, ClothingTaskNodeEnum.RETOUCH_DISPATCH,
            ClothingTaskNodeEnum.RETOUCH_REVIEW, ClothingTaskNodeEnum.PAGE_DISPATCH,
            ClothingTaskNodeEnum.PAGE_REVIEW, ClothingTaskNodeEnum.LISTING_DISPATCH);

    public static List<Map<String, Object>> complete(List<Map<String, Object>> plans,
            List<Map<String, Object>> previous, List<Map<String, Object>> definitions, String changedNodeKey) {
        List<Map<String, Object>> result = ClothingNodePlans.normalize(plans);
        if (result == null || definitions == null) return result;
        for (var pair : PAIRS.entrySet()) {
            var reviewNode = resolve(definitions, pair.getKey());
            var dispatchNode = resolve(definitions, pair.getValue());
            if (reviewNode == null || dispatchNode == null) continue;
            String reviewKey = Objects.toString(reviewNode.get("nodeKey"), pair.getKey().getKey());
            if (changedNodeKey != null && !changedNodeKey.equals(reviewKey)) continue;
            var review = find(result, reviewNode, pair.getKey());
            LocalDateTime end = review == null ? null : ClothingNodePlans.parseTime(review.get("endTime"));
            if (end == null) continue;
            var dispatch = find(result, dispatchNode, pair.getValue());
            var oldReview = find(previous, reviewNode, pair.getKey());
            LocalDateTime oldEnd = oldReview == null ? null : ClothingNodePlans.parseTime(oldReview.get("endTime"));
            LocalDateTime start = dispatch == null ? null : ClothingNodePlans.parseTime(dispatch.get("startTime"));
            LocalDateTime finish = dispatch == null ? null : ClothingNodePlans.parseTime(dispatch.get("endTime"));
            boolean empty = start == null && finish == null;
            boolean generated = oldEnd != null
                    && (oldEnd.toLocalDate().atStartOfDay().equals(start)
                        || oldEnd.toLocalDate().plusDays(1).atStartOfDay().equals(start))
                    && oldEnd.toLocalDate().plusDays(1).atTime(23, 59, 59).equals(finish);
            // 只补空计划或更新上次自动生成的计划，保留手动安排（含只填写了一端的计划）。
            if (!empty && !generated) continue;
            if (dispatch == null) {
                dispatch = new LinkedHashMap<>(dispatchNode);
                result.add(dispatch);
            }
            dispatch.put("startTime", end.toLocalDate().atStartOfDay());
            dispatch.put("endTime", end.toLocalDate().plusDays(1).atTime(23, 59, 59));
        }
        return ClothingNodePlans.normalize(result);
    }

    private static Map<String, Object> find(List<Map<String, Object>> plans,
            Map<String, Object> definition, ClothingTaskNodeEnum node) {
        if (plans == null) return null;
        String key = Objects.toString(definition.get("nodeKey"), "");
        var exact = plans.stream().filter(plan -> !key.isBlank() && key.equals(plan.get("nodeKey"))).findFirst();
        return exact.orElseGet(() -> resolve(plans, node));
    }

    private static Map<String, Object> resolve(List<Map<String, Object>> nodes, ClothingTaskNodeEnum node) {
        var keyed = nodes.stream().filter(item -> node.getKey().equals(item.get("nodeKey"))).findFirst();
        return keyed.orElseGet(() -> nodes.stream().filter(item -> {
            String key = Objects.toString(item.get("nodeKey"), "");
            if (ClothingTaskNodeEnum.fromKey(key) != null) return false;
            String name = normalize(Objects.toString(item.get("nodeName"), ""));
            return node.getLegacyNames().stream().map(ClothingDispatchPlans::normalize).anyMatch(name::equals);
        }).findFirst().orElse(null));
    }

    private static String normalize(String value) {
        return value.replace("（", "(").replace("）", ")").replace(" ", "");
    }
}
