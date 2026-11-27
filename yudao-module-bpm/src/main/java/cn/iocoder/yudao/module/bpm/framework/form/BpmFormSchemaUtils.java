package cn.iocoder.yudao.module.bpm.framework.form;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionDefinition;

import java.util.*;

/** 动态表单版本结构解析工具。 */
public final class BpmFormSchemaUtils {

    public static final String TYPE_INPUT_SLOT = "forminputslot";
    public static final String TYPE_ACTION_BUTTON = "formactionbutton";

    private BpmFormSchemaUtils() {
    }

    public static Map<String, BpmFormActionDefinition> extractActions(List<String> fields) {
        Map<String, BpmFormActionDefinition> result = new LinkedHashMap<>();
        extractActionDefinitions(fields).stream()
                .filter(action -> StrUtil.isNotBlank(action.getActionKey()))
                .forEach(action -> result.put(action.getActionKey(), action));
        return result;
    }

    public static List<BpmFormActionDefinition> extractActionDefinitions(List<String> fields) {
        List<BpmFormActionDefinition> result = new ArrayList<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            if (!TYPE_ACTION_BUTTON.equalsIgnoreCase(Objects.toString(rule.get("type"), ""))) {
                return;
            }
            Object propsObject = rule.get("props");
            if (!(propsObject instanceof Map<?, ?> props)) {
                return;
            }
            BpmFormActionDefinition action = JsonUtils.parseObject(JsonUtils.toJsonString(props),
                    BpmFormActionDefinition.class);
            if (StrUtil.isBlank(action.getButtonText())) {
                action.setButtonText(Objects.toString(rule.get("title"), action.getActionKey()));
            }
            result.add(action);
        }));
        return result;
    }

    public static Set<String> extractInputSlotFields(List<String> fields) {
        Set<String> result = new HashSet<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            if (TYPE_INPUT_SLOT.equalsIgnoreCase(Objects.toString(rule.get("type"), ""))
                    && rule.get("field") != null) {
                result.add(String.valueOf(rule.get("field")));
            }
        }));
        return result;
    }

    public static Set<String> extractActionFields(List<String> fields) {
        Set<String> result = new HashSet<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            if (TYPE_ACTION_BUTTON.equalsIgnoreCase(Objects.toString(rule.get("type"), ""))
                    && rule.get("field") != null) {
                result.add(String.valueOf(rule.get("field")));
            }
        }));
        return result;
    }

    /**
     * 提取当前表单真正承载用户数据的字段。布局、动作按钮和输入槽位不属于动作 API 的直接输入。
     */
    public static Set<String> extractDataFields(List<String> fields) {
        Set<String> result = new LinkedHashSet<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            String type = Objects.toString(rule.get("type"), "");
            if (rule.get("field") != null
                    && !TYPE_ACTION_BUTTON.equalsIgnoreCase(type)
                    && !TYPE_INPUT_SLOT.equalsIgnoreCase(type)) {
                result.add(String.valueOf(rule.get("field")));
            }
        }));
        return result;
    }

    /** 按稳定 field 提取表单组件规则，供发布校验使用。 */
    public static Map<String, Map<String, Object>> extractFieldRules(List<String> fields) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            if (rule.get("field") != null && rule.get("type") != null) {
                result.put(String.valueOf(rule.get("field")), rule);
            }
        }));
        return result;
    }

    @SuppressWarnings("unchecked")
    private static void walk(Object node, java.util.function.Consumer<Map<String, Object>> visitor) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> rule = (Map<String, Object>) map;
            visitor.accept(rule);
            rule.values().forEach(value -> walk(value, visitor));
        } else if (node instanceof List<?> list) {
            list.forEach(item -> walk(item, visitor));
        }
    }

}
