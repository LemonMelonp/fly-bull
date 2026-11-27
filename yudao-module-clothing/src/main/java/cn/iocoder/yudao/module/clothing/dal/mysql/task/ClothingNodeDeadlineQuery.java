package cn.iocoder.yudao.module.clothing.dal.mysql.task;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** MySQL JSON 计划按节点过滤，必须在分页/count 之前执行，且不回退到商品货期。 */
final class ClothingNodeDeadlineQuery {
    private ClothingNodeDeadlineQuery() { }

    static void apply(LambdaQueryWrapperX<ClothingTaskDO> wrapper, ClothingTaskNodeEnum node,
                      LocalDateTime[] range, String status, LocalDateTime now) {
        if (node != null) applyByKey(wrapper, node.getKey(), range, status, now);
    }

    static void applyByKey(LambdaQueryWrapperX<ClothingTaskDO> wrapper, String nodeKey,
                      LocalDateTime[] range, String status, LocalDateTime now) {
        if (nodeKey == null || (range == null && status == null)) return;
        ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromKey(nodeKey);
        List<Object> args = new ArrayList<>();
        String path = searchPath(args, nodeKey, "nodeKey");
        List<String> paths = new ArrayList<>();
        paths.add(path);
        for (String name : node == null ? List.<String>of() : node.getLegacyNames()) {
            String legacyPath = searchPath(args, name, "nodeName");
            // 已有 nodeKey 的记录不允许再用同名节点兜底，避免混淆不同阶段。
            String legacyKey = "JSON_UNQUOTE(JSON_EXTRACT(node_plans, REPLACE(" + legacyPath + ", '.nodeName', '.nodeKey')))";
            paths.add("CASE WHEN " + legacyKey + " IS NULL OR " + legacyKey + " IN ('', 'null') THEN " + legacyPath + " END");
        }
        String matchedPath = paths.size() == 1 ? paths.get(0) : "COALESCE(" + String.join(", ", paths) + ")";
        String endPath = "REPLACE(REPLACE(" + matchedPath + ", '.nodeKey', '.endTime'), '.nodeName', '.endTime')";
        String deadline = "CAST(NULLIF(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(node_plans, " + endPath + ")), 'null'), '') AS DATETIME)";
        if (range != null && range.length > 0 && range[0] != null) {
            applyValue(wrapper, deadline + " >= ", args, range[0]);
        }
        if (range != null && range.length > 1 && range[1] != null) {
            applyValue(wrapper, deadline + " <= ", args, range[1]);
        }
        if ("EXPIRED".equals(status)) applyValue(wrapper, deadline + " < ", args, now);
        else if ("NOT_EXPIRED".equals(status)) applyValue(wrapper, deadline + " >= ", args, now);
        else if ("UNKNOWN".equals(status)) wrapper.apply(deadline + " IS NULL", args.toArray());
    }

    private static String searchPath(List<Object> args, String value, String field) {
        int index = args.size();
        // JSON_SEARCH 的搜索串采用 LIKE 语义，节点编码中的下划线必须作为字面量。
        args.add(value.replace("\\", "\\\\").replace("_", "\\_").replace("%", "\\%"));
        return "JSON_UNQUOTE(JSON_SEARCH(node_plans, 'one', {" + index + "}, NULL, '$[*]." + field + "'))";
    }

    private static void applyValue(LambdaQueryWrapperX<ClothingTaskDO> wrapper, String sql,
                                   List<Object> args, LocalDateTime value) {
        List<Object> parameters = new ArrayList<>(args);
        parameters.add(value);
        wrapper.apply(sql + "{" + args.size() + "}", parameters.toArray());
    }
}
