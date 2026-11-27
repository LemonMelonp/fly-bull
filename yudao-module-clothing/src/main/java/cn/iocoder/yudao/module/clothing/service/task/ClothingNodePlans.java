package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.TASK_NODE_PLAN_INVALID;

/** 新计划使用节点编码；旧的仅含中文名的计划仍可读取。 */
public final class ClothingNodePlans {
    private ClothingNodePlans() { }

    public static Map<String, Object> find(List<Map<String, Object>> plans, ClothingTaskNodeEnum node) {
        if (plans == null || node == null) return null;
        Map<String, Object> keyed = plans.stream().filter(Objects::nonNull)
                .filter(plan -> node.getKey().equals(plan.get("nodeKey"))).findFirst().orElse(null);
        if (keyed != null) return keyed;
        return plans.stream().filter(Objects::nonNull)
                .filter(plan -> plan.get("nodeKey") == null || String.valueOf(plan.get("nodeKey")).isBlank())
                .filter(plan -> node.getLegacyNames().contains(plan.get("nodeName"))).findFirst().orElse(null);
    }

    public static Map<String, Object> findByKey(List<Map<String, Object>> plans, String nodeKey) {
        if (plans == null || nodeKey == null) return null;
        ClothingTaskNodeEnum legacy = ClothingTaskNodeEnum.fromKey(nodeKey);
        if (legacy != null) return find(plans, legacy);
        return plans.stream().filter(Objects::nonNull)
                .filter(plan -> nodeKey.equals(plan.get("nodeKey"))).findFirst().orElse(null);
    }

    public static LocalDateTime deadlineByKey(List<Map<String, Object>> plans, String nodeKey) {
        Map<String, Object> plan = findByKey(plans, nodeKey);
        return plan == null ? null : parseTime(plan.get("endTime"));
    }

    public static long plannedDurationByKey(List<Map<String, Object>> plans, String nodeKey) {
        if (nodeKey == null) return plannedDuration(plans, null);
        Map<String, Object> plan = findByKey(plans, nodeKey);
        return plannedDuration(plan == null ? List.of() : List.of(plan), null);
    }

    public static LocalDateTime parseTime(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            String text = String.valueOf(value).trim().replace(' ', 'T');
            return text.length() == 10 ? java.time.LocalDate.parse(text).atStartOfDay() : LocalDateTime.parse(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static LocalDateTime deadline(List<Map<String, Object>> plans, ClothingTaskNodeEnum node) {
        Map<String, Object> plan = find(plans, node);
        return plan == null ? null : parseTime(plan.get("endTime"));
    }

    public static long plannedDuration(List<Map<String, Object>> plans, ClothingTaskNodeEnum node) {
        if (plans == null) return 0;
        List<Map<String, Object>> selected = plans;
        if (node != null) {
            Map<String, Object> plan = find(plans, node);
            selected = plan == null ? List.of() : List.of(plan);
        }
        return selected.stream().filter(Objects::nonNull).mapToLong(plan -> {
            LocalDateTime start = parseTime(plan.get("startTime"));
            LocalDateTime end = parseTime(plan.get("endTime"));
            return start != null && end != null && end.isAfter(start) ? Duration.between(start, end).toMillis() : 0;
        }).sum();
    }

    public static List<Map<String, Object>> normalize(List<Map<String, Object>> plans) {
        if (plans == null) return null;
        Set<String> keys = new HashSet<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> source : plans) {
            if (source == null) throw exception(TASK_NODE_PLAN_INVALID);
            Map<String, Object> plan = new LinkedHashMap<>(source);
            String key = Objects.toString(plan.get("nodeKey"), "");
            if (key.isBlank()) {
                ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromName(Objects.toString(plan.get("nodeName"), ""));
                if (node != null) { key = node.getKey(); plan.put("nodeKey", key); }
            }
            if (!key.isBlank() && !keys.add(key)) throw exception(TASK_NODE_PLAN_INVALID);
            for (String field : List.of("startTime", "endTime")) {
                Object raw = plan.get(field);
                LocalDateTime time = parseTime(raw);
                if (raw != null && !String.valueOf(raw).isBlank() && time == null) throw exception(TASK_NODE_PLAN_INVALID);
                plan.put(field, time == null ? null : time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            }
            LocalDateTime start = parseTime(plan.get("startTime"));
            LocalDateTime end = parseTime(plan.get("endTime"));
            // 节点计划独立设置，允许跨节点时间重叠，也允许同一节点起止时间相同。
            if (start != null && end != null && end.isBefore(start)) throw exception(TASK_NODE_PLAN_INVALID);
            result.add(plan);
        }
        return result;
    }
}
