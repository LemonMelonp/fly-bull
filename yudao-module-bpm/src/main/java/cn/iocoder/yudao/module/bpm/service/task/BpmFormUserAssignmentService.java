package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmFieldPermissionEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.TASK_FORM_USER_INVALID;

/** 校验当前独立表单显式提供给下一节点的用户字段，不干预审批人自选或按款式分发。 */
@Component
public class BpmFormUserAssignmentService {

    @Resource
    private AdminUserApi adminUserApi;

    public Map<String, Object> prepareVariables(Task task, BpmFormVersionDO form, BpmnModel model,
                                               Map<String, Object> existing, Map<String, Object> submitted) {
        if (form == null || !(model.getFlowElement(task.getTaskDefinitionKey()) instanceof UserTask current)
                || current.getFormKey() == null || current.getFormKey().isBlank()) {
            return submitted;
        }
        Map<String, Map<String, Object>> rules = BpmFormSchemaUtils.extractFieldRules(form.getFields());
        if (rules.values().stream().noneMatch(rule -> "UserSelect".equalsIgnoreCase(
                Objects.toString(rule.get("type"), "")))) {
            return submitted;
        }
        Map<String, String> permissions = BpmnModelUtils.parseFormFieldsPermission(model, task.getTaskDefinitionKey());
        Map<String, Object> variables = new HashMap<>();
        if (existing != null) {
            variables.putAll(existing);
        }
        if (submitted != null) {
            variables.putAll(submitted);
        }
        Map<String, Object> result = submitted == null ? new HashMap<>() : new HashMap<>(submitted);
        for (UserTask next : BpmnModelUtils.getNextUserTasks(
                model.getFlowElement(task.getTaskDefinitionKey()), model, variables)) {
            if (!Objects.equals(BpmTaskCandidateStrategyEnum.FORM_USER.getStrategy(),
                    BpmnModelUtils.parseCandidateStrategy(next))) {
                continue;
            }
            String field = BpmnModelUtils.parseCandidateParam(next);
            Map<String, Object> rule = rules.get(field);
            if (rule == null || !"UserSelect".equalsIgnoreCase(Objects.toString(rule.get("type"), ""))) {
                continue; // 主表单或更早上游字段仍由原有 FORM_USER 策略解析。
            }
            if (permissions != null && permissions.containsKey(field) && !String.valueOf(
                    BpmFieldPermissionEnum.WRITE.getPermission()).equals(permissions.get(field))) {
                continue; // 只读/隐藏字段不是当前节点要重新选择的处理人。
            }
            String title = Objects.toString(rule.get("title"), field);
            // 只用本次提交的值，退回重提时不能把历史处理人误当作本次已选择。
            Object value = submitted == null ? null : submitted.get(field);
            Collection<?> values = value instanceof Collection<?> collection
                    ? collection : value == null ? List.of() : List.of(value);
            if (values.isEmpty()) {
                throw exception(TASK_FORM_USER_INVALID, title, "请选择处理人");
            }
            Set<Long> userIds = new LinkedHashSet<>();
            for (Object item : values) {
                try {
                    if (!(item instanceof Number || item instanceof String)
                            || !item.toString().matches("[0-9]+")) {
                        throw new NumberFormatException();
                    }
                    long id = Long.parseLong(item.toString());
                    if (id <= 0) {
                        throw new NumberFormatException();
                    }
                    userIds.add(id);
                } catch (NumberFormatException ex) {
                    throw exception(TASK_FORM_USER_INVALID, title, "用户值必须是有效的用户 ID，请重新选择");
                }
            }
            Object props = rule.get("props");
            boolean multiple = props instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("multiple"));
            if (!multiple && userIds.size() > 1) {
                throw exception(TASK_FORM_USER_INVALID, title, "该字段只允许选择一位处理人");
            }
            adminUserApi.validateUserList(userIds);
            result.put(field, multiple ? new ArrayList<>(userIds) : userIds.iterator().next());
        }
        return result;
    }
}
