package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai.service.image.*;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import jakarta.annotation.Resource;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.stream.Collectors;

/** 在页面权限和列表数据范围校验之后，按当前节点的实际待办批量补充生成状态。 */
@Service
public class ClothingNodePageGenerationStatusService {
    @Resource private TaskService flowableTaskService;
    @Resource private BpmFormService formService;
    @Resource private AiImageWorkflowStatusService statusService;

    public void enrich(ClothingNodePageRespVO page, List<ClothingTaskRespVO> rows) {
        if (page.getConfig() == null || !page.getConfig().getColumns().contains("aiGenerationStatus")
                || rows == null || rows.isEmpty()) return;
        var processes = rows.stream().map(ClothingTaskRespVO::getProcessInstanceId)
                .filter(Objects::nonNull).distinct().toList();
        List<Task> tasks = new ArrayList<>();
        for (int start = 0; start < processes.size(); start += 200) {
            tasks.addAll(flowableTaskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId())
                    .processInstanceIdIn(processes.subList(start, Math.min(start + 200, processes.size())))
                    .taskDefinitionKey(page.getNodeKey()).list());
        }
        var versionIds = tasks.stream().map(task -> number(task.getFormKey())).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var versions = versionIds.isEmpty() ? Map.<Long, cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO>of()
                : formService.getFormVersionMap(versionIds);
        Map<String, Set<String>> fieldsByTask = new HashMap<>();
        Set<String> unknownTasks = new HashSet<>();
        for (var task : tasks) {
            var versionId = number(task.getFormKey());
            var version = versionId == null ? null : versions.get(versionId);
            if (version == null || version.getFields() == null) { unknownTasks.add(task.getId()); continue; }
            try {
                Set<String> fields = new HashSet<>();
                for (String rule : version.getFields()) collectFields(JsonUtils.parseObject(rule, Object.class), fields);
                fieldsByTask.put(task.getId(), fields);
            } catch (RuntimeException ignored) { unknownTasks.add(task.getId()); }
        }
        Map<String, ClothingTaskRespVO> rowByProcess = rows.stream().filter(row -> row.getProcessInstanceId() != null)
                .collect(Collectors.toMap(ClothingTaskRespVO::getProcessInstanceId, row -> row, (a, b) -> a));
        List<AiImageWorkflowStatusService.Scope> scopes = new ArrayList<>();
        for (var task : tasks) {
            var row = rowByProcess.get(task.getProcessInstanceId());
            if (row == null || !Objects.equals(page.getNodeKey(), task.getTaskDefinitionKey())) continue;
            var fields = fieldsByTask.get(task.getId());
            if (fields == null || fields.isEmpty()) continue;
            Long userId = number(task.getAssignee());
            if (userId == null) { unknownTasks.add(task.getId()); continue; }
            scopes.add(new AiImageWorkflowStatusService.Scope(task.getId(), userId,
                    task.getProcessInstanceId(), row.getId(), fields));
        }
        var statuses = statusService.summarize(scopes);
        for (var row : rows) {
            List<AiImageWorkflowStatus> values = new ArrayList<>();
            boolean hasTask = false;
            for (var task : tasks) {
                if (!Objects.equals(row.getProcessInstanceId(), task.getProcessInstanceId())
                        || !Objects.equals(page.getNodeKey(), task.getTaskDefinitionKey())) continue;
                hasTask = true;
                if (unknownTasks.contains(task.getId())) values.add(AiImageWorkflowStatus.of("UNKNOWN"));
                else if (statuses.containsKey(task.getId())) values.add(statuses.get(task.getId()));
            }
            row.setAiGenerationStatus(hasTask ? AiImageWorkflowStatusService.combine(values)
                    : AiImageWorkflowStatus.of("NO_ACTIVE_TASK"));
        }
    }

    private static Long number(String value) {
        try { return value == null ? null : Long.valueOf(value); }
        catch (NumberFormatException ignored) { return null; }
    }
    private static void collectFields(Object rule, Set<String> fields) {
        if (rule instanceof List<?> list) list.forEach(value -> collectFields(value, fields));
        else if (rule instanceof Map<?, ?> map) {
            if ("ClothingAiImageGenerator".equals(map.get("type")) && map.get("field") instanceof String field
                    && !field.isBlank()) fields.add(field);
            // 仅遍历规则容器，不把组件 props 中的任意对象误识别为表单字段。
            collectFields(map.get("children"), fields);
            if (map.get("control") instanceof List<?> controls) for (Object value : controls)
                if (value instanceof Map<?, ?> control) collectFields(control.get("rule"), fields);
        }
    }
}
