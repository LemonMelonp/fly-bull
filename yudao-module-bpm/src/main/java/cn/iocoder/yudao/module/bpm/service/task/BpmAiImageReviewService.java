package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Consumer;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.AI_IMAGE_REVIEW_INVALID;

/** 仅校验包含 AI生图审核组件的表单，以服务端输入槽位校验素材和成果归属。 */
@Service
public class BpmAiImageReviewService {
    private static final String COMPONENT = "ClothingAiImageReview";
    private static final List<String> MATERIAL_FIELDS = List.of("aiPlanImages", "modelImages", "clothingImages",
            "backgroundImages", "propImages", "mainReferenceImages", "otherReferenceImages", "stillLifeImages");

    public boolean hasReview(BpmFormVersionDO form) {
        return !reviewRules(form).isEmpty();
    }

    public boolean isReviewField(BpmFormVersionDO form, String field) {
        return reviewRules(form).stream().anyMatch(rule -> Objects.equals(field, text(rule.get("field"))));
    }

    public void validate(BpmFormVersionDO form, BpmTaskApproveReqVO request, Map<String, Object> resolvedSlots) {
        List<Map<String, Object>> rules = reviewRules(form);
        if (rules.isEmpty()) return;
        Set<String> inputFields = BpmFormSchemaUtils.extractInputSlotFields(form.getFields());
        Map<String, Object> variables = new HashMap<>(request.getVariables() == null ? Map.of() : request.getVariables());
        Set<String> resultFields = new HashSet<>();
        for (Map<String, Object> rule : rules) {
            String field = text(rule.get("field"));
            Map<String, Object> props = object(rule.get("props"));
            String sourceField = text(props.get("resultSourceField")).trim();
            require(!field.isBlank() && !inputFields.contains(field) && resultFields.add(field), "审核组件字段 ID 不能为空、重复或与输入槽位重名");
            require(inputFields.contains(sourceField), "审核组件的成果来源字段必须指向本表单输入槽位");
            String scope = props.get("candidateScope") == null ? "FINAL" : text(props.get("candidateScope"));
            require("FINAL".equals(scope) || "ALL".equals(scope), "候选图片范围配置不正确");
            int min = imageLimit(props.get("minSelectedImages"), 1);
            int max = imageLimit(props.get("maxSelectedImages"), 10);
            require(min <= max, "每款最少通过图片数不能大于最多通过图片数");
            Object source = resolvedSlots == null ? null : resolvedSlots.get(sourceField);
            List<Map<String, Object>> sources = rows(object(source).get("styles"));
            require(!sources.isEmpty(), "上游暂无已提交的生图成果，请检查输入槽位映射");
            List<Map<String, Object>> submitted = rows(object(variables.get(field)).get("styles"));
            require(submitted.size() == sources.size(), "必须提交全部款式的审核结果，不能删除或遗漏");
            Map<String, Map<String, Object>> byId = new HashMap<>();
            for (Map<String, Object> row : submitted) {
                String id = text(row.get("id"));
                require(!id.isBlank() && byId.put(id, row) == null, "审核款式标识为空或重复");
            }
            Set<String> sourceIds = new HashSet<>();
            Set<String> originalIds = new HashSet<>();
            List<Map<String, Object>> verified = new ArrayList<>();
            for (int index = 0; index < sources.size(); index++) {
                Map<String, Object> sourceStyle = sources.get(index);
                String id = text(sourceStyle.get("id"));
                String originalId = originalId(sourceStyle);
                require(!id.isBlank() && sourceIds.add(id) && originalIds.add(originalId), "上游款式标识为空或重复");
                boolean sourceSkipped = "SKIPPED".equals(sourceStyle.get("status"))
                        || (!"SUBMITTED".equals(sourceStyle.get("status")) && list(sourceStyle.get("finalResultIds")).isEmpty());
                if (sourceSkipped) {
                    Map<String, Object> result = byId.get(id);
                    require(result == null || originalId.equals(text(result.get("sourceStyleId"))), "审核款式必须属于上游提交的成果");
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", id);
                    row.put("sourceStyleId", originalId);
                    row.put("styleName", text(sourceStyle.get("styleName")));
                    row.put("materials", materials(sourceStyle.get("materials")));
                    row.put("upstreamResultImages", list(sourceStyle.get("upstreamResultImages")).stream()
                            .filter(value -> value instanceof String && !((String) value).isEmpty()).distinct().toList());
                    row.put("candidates", List.of());
                    row.put("selectedResultIds", List.of());
                    row.put("selectedImageUrls", List.of());
                    row.put("status", "SKIPPED");
                    verified.add(row);
                    continue;
                }
                require("SUBMITTED".equals(sourceStyle.get("status")), "第" + (index + 1) + "款尚未提交图片结果");
                Map<String, Object> result = byId.get(id);
                require(result != null && originalId.equals(text(result.get("sourceStyleId"))), "审核款式必须属于上游提交的成果");
                LinkedHashMap<String, String> candidates = candidates(sourceStyle, scope);
                List<?> selected = list(result.get("selectedResultIds"));
                require(selected.size() >= min && selected.size() <= max, "第" + (index + 1) + "款请选择 " + min + " 至 " + max + " 张审核通过的图片");
                Set<String> distinct = new HashSet<>();
                for (Object key : selected) {
                    require(key instanceof String && distinct.add((String) key) && candidates.containsKey(key),
                            "审核图片必须来自本款的候选成果，不能重复或选择其他款式图片");
                }
                require("CONFIRMED".equals(result.get("status")), "第" + (index + 1) + "款请先提交审核结果");
                // 按服务端源数据恢复标题、素材、候选图和地址，不信任客户端副本。
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("sourceStyleId", originalId);
                row.put("styleName", text(sourceStyle.get("styleName")));
                row.put("materials", materials(sourceStyle.get("materials")));
                // 仅承接服务端工作台成果中的上游审核图，不能作为本次审核候选或信任客户端副本。
                row.put("upstreamResultImages", list(sourceStyle.get("upstreamResultImages")).stream()
                        .filter(value -> value instanceof String && !((String) value).isEmpty()).distinct().toList());
                row.put("candidates", candidates.entrySet().stream().map(entry -> {
                    Map<String, Object> image = new LinkedHashMap<>();
                    image.put("id", entry.getKey()); image.put("url", entry.getValue());
                    return image;
                }).toList());
                row.put("selectedResultIds", new ArrayList<>(selected));
                row.put("selectedImageUrls", selected.stream().map(candidates::get).toList());
                row.put("status", "CONFIRMED");
                verified.add(row);
            }
            variables.put(field, Map.of("schemaVersion", 1, "styles", verified));
        }
        request.setVariables(variables);
    }

    private static LinkedHashMap<String, String> candidates(Map<String, Object> style, String scope) {
        LinkedHashMap<String, String> images = new LinkedHashMap<>();
        for (Map<String, Object> batch : rows(style.get("batches"))) {
            for (Map<String, Object> image : rows(batch.get("results"))) {
                String id = text(image.get("id"));
                String url = text(image.get("url"));
                require(!id.isBlank() && (url.startsWith("https://") || url.startsWith("http://"))
                        && images.putIfAbsent(id, url) == null, "上游成果图片标识或地址不正确");
            }
        }
        List<?> finalIds = list(style.get("finalResultIds"));
        require(!finalIds.isEmpty(), "上游款式没有已确认的最终图片");
        Set<String> distinct = new HashSet<>();
        LinkedHashMap<String, String> finals = new LinkedHashMap<>();
        for (Object key : finalIds) {
            require(key instanceof String && distinct.add((String) key) && images.containsKey(key), "上游最终图片标识不正确");
            finals.put((String) key, images.get(key));
        }
        return "ALL".equals(scope) ? images : finals;
    }

    private static Map<String, Object> materials(Object raw) {
        Map<String, Object> values = object(raw);
        Map<String, Object> result = new LinkedHashMap<>();
        MATERIAL_FIELDS.forEach(field -> result.put(field, list(values.get(field)).stream()
                .filter(value -> value instanceof String && !((String) value).isEmpty()).distinct().toList()));
        return result;
    }
    private static int imageLimit(Object raw, int defaultValue) {
        if (raw == null) return defaultValue;
        require(text(raw).matches("[1-9][0-9]{0,2}"), "审核图片数量配置必须是 1 至 100 的整数");
        int value = Integer.parseInt(text(raw));
        require(value <= 100, "审核图片数量配置必须是 1 至 100 的整数");
        return value;
    }
    private static String originalId(Map<String, Object> row) {
        String value = text(row.get("sourceStyleId"));
        return value.isBlank() ? text(row.get("id")) : value;
    }
    private static List<Map<String, Object>> reviewRules(BpmFormVersionDO form) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(field ->
                walk(JsonUtils.parseObject(field, Object.class), rule -> {
                    if (COMPONENT.equalsIgnoreCase(text(rule.get("type")))) result.add(rule);
                }));
        return result;
    }
    @SuppressWarnings("unchecked")
    private static void walk(Object node, Consumer<Map<String, Object>> visitor) {
        if (node instanceof List<?> list) list.forEach(child -> walk(child, visitor));
        else if (node instanceof Map<?, ?> map) {
            visitor.accept((Map<String, Object>) map);
            walk(map.get("children"), visitor);
        }
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Collections.emptyMap();
    }
    private static List<?> list(Object value) { return value instanceof List<?> values ? values : List.of(); }
    private static List<Map<String, Object>> rows(Object value) { return list(value).stream().map(BpmAiImageReviewService::object).toList(); }
    private static String text(Object value) { return Objects.toString(value, ""); }
    private static void require(boolean valid, String message) { if (!valid) throw exception(AI_IMAGE_REVIEW_INVALID, message); }
}
