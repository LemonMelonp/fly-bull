package cn.iocoder.yudao.module.clothing.service.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 先按自然日推算，再统一使用日初/日末；只填充已发布模型中的真实节点。 */
final class ClothingLaunchNodePlans {
    private static final Map<String, List<String>> NAMES = names();
    private static final DateTimeFormatter OUTPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private ClothingLaunchNodePlans() { }

    private static Map<String, List<String>> names() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (var node : ClothingTaskNodeEnum.values()) result.put(node.getKey(), node.getLegacyNames());
        result.put("styling_dispatch", List.of("AI搭配方案任务分配", "AI搭配方案任务分发"));
        result.put("still_photography", List.of("静物拍摄"));
        result.put("copywriting_output", List.of("文案输出"));
        result.put("main_video", List.of("主图视频", "主图视频制作"));
        return result;
    }

    static void apply(ClothingLaunchNodeImportExcelVO row, List<Map<String, Object>> nodes, LocalDate importDate) {
        if (row.getWarnings() == null) row.setWarnings(new ArrayList<>());
        Map<String, LocalDateTime> dates = row.getPlanDates() == null ? Map.of() : row.getPlanDates();
        LocalDate a = day(dates.get("styling_review"));
        // 允许补录已到期方案：只提前自动开始日，不顺延 Excel 截止日及后续阶段。
        LocalDate stylingStart = a != null && a.isBefore(next(importDate)) ? a : next(importDate);
        LocalDate m = day(dates.get("action_image_review"));
        LocalDate r = day(dates.get("retouch_review"));
        LocalDate p = day(dates.get("page_review"));
        LocalDate l = day(dates.get("listing"));
        List<Map<String, Object>> plans = new ArrayList<>();
        Set<String> matched = new HashSet<>();
        for (var node : nodes) {
            String key = Objects.toString(node.get("nodeKey"), "");
            String name = Objects.toString(node.get("nodeName"), key);
            String type = NAMES.containsKey(key) ? key : NAMES.entrySet().stream()
                    .filter(entry -> entry.getValue().stream().anyMatch(alias -> normalize(alias).equals(normalize(name))))
                    .map(Map.Entry::getKey).findFirst().orElse("");
            LocalDate start = switch (type) {
                case "styling_dispatch" -> importDate;
                case "styling_output", "styling_review" -> stylingStart;
                case "image_dispatch" -> a;
                case "model_image_generate", "model_image_review", "action_image_generate", "action_image_review" -> next(a);
                case "retouch_dispatch" -> m;
                case "retouch", "retouch_review" -> next(m);
                case "page_dispatch" -> r;
                case "page_make", "page_review" -> next(r);
                case "listing_dispatch" -> p;
                case "listing" -> next(p);
                default -> null;
            };
            LocalDate end = switch (type) {
                case "styling_dispatch" -> next(importDate);
                case "styling_output", "styling_review" -> a;
                case "image_dispatch" -> next(a);
                case "model_image_generate", "model_image_review", "action_image_generate", "action_image_review" -> m;
                case "retouch_dispatch" -> next(m);
                case "retouch", "retouch_review" -> r;
                case "page_dispatch" -> next(r);
                case "page_make", "page_review" -> p;
                case "listing_dispatch" -> next(p);
                case "listing" -> l;
                default -> day(dates.get(type));
            };
            Map<String, Object> plan = new LinkedHashMap<>(node);
            plan.put("startTime", start == null ? null : start.atStartOfDay().format(OUTPUT));
            LocalDateTime finish = switch (type) {
                case "sample_delivery", "still_photography", "copywriting_output", "main_video" -> dates.get(type);
                default -> end == null ? null : end.atTime(23, 59, 59);
            };
            plan.put("endTime", finish == null ? null : finish.format(OUTPUT));
            plans.add(plan);
            matched.add(type);
            if (start == null || end == null) row.getWarnings().add("节点“" + name + "”计划时间未完整生成，请补齐对应日期或手动设置");
        }
        // 先展示推算值；合并草稿手动计划后逐行校验，错误行不影响其他行。
        row.setNodePlans(plans);
        if (!matched.contains("styling_dispatch")) row.getWarnings().add("当前流程未匹配到“AI搭配方案任务分配”，未新增流程节点");
    }

    private static LocalDate day(LocalDateTime value) { return value == null ? null : value.toLocalDate(); }
    private static LocalDate next(LocalDate value) { return value == null ? null : value.plusDays(1); }
    private static String normalize(String value) {
        return value.replace("（", "(").replace("）", ")").replace(" ", "");
    }
}
