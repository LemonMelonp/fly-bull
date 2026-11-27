package cn.iocoder.yudao.module.clothing.service.task;

import java.util.*;

/** 重新发起只复用商品资料，未知字段默认丢弃，避免运行变量进入新流程。 */
final class ClothingTaskRestartData {
    private ClothingTaskRestartData() {}

    // 与任务新建页 extensionFields 对齐；新增可复用商品字段时同步维护。
    private static final Set<String> PRODUCT_FIELDS = Set.of(
            "draftDesigner", "followDesigner", "deliveryDateRecognition", "seasonCode", "genderCode",
            "skc", "season", "gender", "ageGroup", "sizeRange",
            "bottomFit", "vipBaseAgeGroup", "vipThirdCategory", "vipMainStyle", "specialFabric",
            "redNewYearSeries", "redNewYearSeriesSkc", "productLevel", "style", "productSeries",
            "seriesImages", "attribute", "downType", "weather", "vipTagPriceLimit",
            "tagPriceAdjustDate", "tagPriceDiscount", "tagPrice", "productPrice", "productSizeDate",
            "designOrderTime", "firstOrderQuantity", "linkCompletedTime", "productionPriority", "algorithmOnTime",
            "sampleProductionCycle", "brandProcessingDays", "sampleLayoutException", "shootingSceneFeel", "needCreativeImage",
            "matchingReference", "strongMatching", "tmallMainImageColor", "detailMainColor", "stillSampleColor",
            "stillSampleSize", "modelMainColor", "modelShootingColor", "modelSize", "model",
            "modelShootingType", "sampleAdjustment", "sampleAdjustmentTime", "stillSampleRequiredTime", "modelSampleRequiredTime",
            "referenceLink1", "referenceLink2", "listingAdjustmentRemark", "detailPageNote", "tmallLinkRemark",
            "vipLinkRemark", "stillTagWashingLabelRemark", "realVideoMainColorRemark", "modelShootingRemark", "modelSampleRemark");

    static Map<String, Object> productExtension(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (source == null) return result;
        source.forEach((key, value) -> {
            if (!PRODUCT_FIELDS.contains(key)) return;
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                result.put(key, value);
            } else if (value instanceof List<?> values && values.stream().allMatch(String.class::isInstance)) {
                result.put(key, new ArrayList<>(values));
            }
        });
        return result;
    }

    static List<Map<String, Object>> plannedTimes(List<Map<String, Object>> source) {
        if (source == null) return new ArrayList<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> old : source) {
            if (old == null) continue;
            Map<String, Object> plan = new LinkedHashMap<>();
            for (String field : List.of("nodeKey", "nodeName", "startTime", "endTime")) {
                if (old.get(field) instanceof String) plan.put(field, old.get(field));
            }
            result.add(plan);
        }
        return result;
    }
}
