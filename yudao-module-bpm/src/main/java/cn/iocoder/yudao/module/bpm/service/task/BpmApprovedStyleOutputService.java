package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskApproveMethodEnum;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Service;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.APPROVED_STYLE_OUTPUT_INVALID;
import static cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput.*;

/** 不回退原始上传数据；输出仅存在于通过审核的任务本地变量中。 */
@Service
public class BpmApprovedStyleOutputService {
    @Resource private TaskService taskService;
    @Resource private HistoryService historyService;
    @Resource private RuntimeService runtimeService;
    @Resource private BpmFormService formService;
    @Resource private BpmAiImageReviewService aiImageReviewService;
    @Resource private org.flowable.engine.RepositoryService repositoryService;

    public record ApprovedRetouchHistory(String taskId, String nodeKey, String nodeName,
                                         Date completedAt, Object value) { }

    /** 仅返回当前租户、最新有效审核轮次的修图快照；不读取上传记录或批次完成状态。 */
    public List<ApprovedRetouchHistory> approvedRetouchHistory(String instanceId, Long tenantId) {
        if (instanceId == null || instanceId.isBlank()) return List.of();
        var instance = historyService.createHistoricProcessInstanceQuery().processInstanceId(instanceId)
                .processInstanceTenantId(String.valueOf(tenantId)).singleResult();
        if (instance == null) return List.of();
        BpmnModel model = repositoryService.getBpmnModel(instance.getProcessDefinitionId());
        List<ApprovedRetouchHistory> result = new ArrayList<>();
        for (UserTask node : BpmnModelUtils.getBpmnModelElements(model, UserTask.class)) {
            BpmApprovedStyleOutput config = configuration(model, node.getId());
            if (config == null || !isRetouchSource(model, node, config.getSourceField())) continue;
            BpmFormInputBinding binding = new BpmFormInputBinding();
            binding.setSourceNodeKey(node.getId());
            try {
                HistoricTaskInstance task = latestApprovedTask(instanceId, binding, model);
                Object raw = task.getTaskLocalVariables().get(SNAPSHOT_VARIABLE);
                if (!(raw instanceof String json)) continue;
                Map<?, ?> snapshot = JsonUtils.parseObject(json, Map.class);
                if (snapshot == null || !Objects.equals(task.getId(), snapshot.get("taskId"))
                        || !Objects.equals(node.getId(), snapshot.get("nodeKey"))
                        || !Objects.equals(node.getFormKey(), task.getFormKey())
                        || !Objects.equals(task.getFormKey(), snapshot.get("formKey"))
                        || !Objects.equals(config.getSourceField(), snapshot.get("sourceField"))) continue;
                Object value = snapshot.get("value");
                if (!(value instanceof Map<?, ?> data) || !data.containsKey("items") || data.containsKey("styles")) continue;
                validateOutput(value);
                result.add(new ApprovedRetouchHistory(task.getId(), node.getId(), node.getName(), task.getEndTime(), value));
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException | IllegalArgumentException ignored) {
                // 未完成、退回失效或旧版无可信快照的审核不展示，不回退原始成果。
            }
        }
        return result;
    }

    private boolean isRetouchSource(BpmnModel model, UserTask review, String field) {
        String json = review.getAttributeValue(
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE,
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_FORM_INPUT_BINDINGS);
        if (json == null || json.isBlank()) return false;
        for (BpmFormInputBinding binding : JsonUtils.parseArray(json, BpmFormInputBinding.class)) {
            if (!Objects.equals(field, binding.getTargetField())
                    || (binding.getSourceType() != null && !binding.getSourceType().isBlank()
                        && !BpmFormInputBinding.SOURCE_NODE_COMPONENT.equals(binding.getSourceType()))
                    || binding.getSourceFormVersionId() == null) continue;
            if (!(BpmnModelUtils.getFlowElementById(model, binding.getSourceNodeKey()) instanceof UserTask source)
                    || !Objects.equals(source.getFormKey(), String.valueOf(binding.getSourceFormVersionId()))) continue;
            BpmFormVersionDO form = formService.getFormVersion(binding.getSourceFormVersionId());
            if (form != null && form.getFields() != null && form.getFields().stream()
                    .anyMatch(rule -> containsRetouchField(JsonUtils.parseObject(rule, Object.class), binding.getSourceField()))) return true;
        }
        return false;
    }

    private boolean containsRetouchField(Object raw, String field) {
        if (raw instanceof Map<?, ?> rule) {
            if (field != null && field.equals(rule.get("field"))
                    && "ClothingRetouchSubmission".equalsIgnoreCase(Objects.toString(rule.get("type"), ""))) return true;
            return rule.values().stream().anyMatch(value -> containsRetouchField(value, field));
        }
        return raw instanceof List<?> list && list.stream().anyMatch(value -> containsRetouchField(value, field));
    }

    public boolean hasOutput(Task task, BpmnModel model) {
        return configuration(model, task.getTaskDefinitionKey()) != null;
    }

    /** slots 必须由流程引擎解析，不能使用审批请求中提交的同名字段。 */
    public Map<String, Object> prepare(Task task, BpmnModel model, Map<String, Object> slots) {
        BpmApprovedStyleOutput config = configuration(model, task.getTaskDefinitionKey());
        if (config == null) return Collections.emptyMap();
        Object value = slots.get(config.getSourceField());
        validateOutput(value);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("taskId", task.getId());
        snapshot.put("nodeKey", task.getTaskDefinitionKey());
        snapshot.put("formKey", task.getFormKey());
        snapshot.put("sourceField", config.getSourceField());
        snapshot.put("value", JsonUtils.parseObject(JsonUtils.toJsonString(value), Object.class));
        return snapshot;
    }

    public void save(Task task, Map<String, Object> snapshot) {
        if (!snapshot.isEmpty()) {
            taskService.setVariableLocal(task.getId(), SNAPSHOT_VARIABLE, JsonUtils.toJsonString(snapshot));
        }
    }

    /** 按实际发布表单识别审核成果，不依赖可手填的组件类型或节点名称。 */
    public boolean isReviewComponent(BpmnModel model, String nodeKey, String field) {
        BpmFormVersionDO form = reviewForm(model, nodeKey);
        return form != null && (field == null ? aiImageReviewService.hasReview(form)
                : aiImageReviewService.isReviewField(form, field));
    }

    public Object resolveReviewComponent(Task consumer, BpmFormInputBinding binding, BpmnModel model) {
        require(isReviewComponent(model, binding.getSourceNodeKey(), binding.getSourceField()),
                "来源字段不是已发布的 AI 生图审核组件，请检查输入槽位映射");
        HistoricTaskInstance source = latestApprovedTask(consumer, binding, model);
        require(Objects.equals(String.valueOf(binding.getSourceFormVersionId()), source.getFormKey()),
                "来源审核表单版本不匹配，请重新配置映射");
        Object value = source.getTaskLocalVariables().get(binding.getSourceField());
        validateStyles(value);
        for (Object row : (List<?>) ((Map<?, ?>) value).get("styles")) {
            Map<?, ?> style = (Map<?, ?>) row;
            if ("SKIPPED".equals(style.get("status"))) {
                require(style.get("materials") instanceof Map<?, ?>, "来源图片审核成果不完整，请重新审核");
                continue;
            }
            require("CONFIRMED".equals(style.get("status")) && style.get("materials") instanceof Map<?, ?>
                    && style.get("selectedImageUrls") instanceof List<?> images && !images.isEmpty(),
                    "来源图片审核成果不完整，请重新审核");
        }
        return JsonUtils.parseObject(JsonUtils.toJsonString(value), Object.class);
    }

    private BpmFormVersionDO reviewForm(BpmnModel model, String nodeKey) {
        if (formService == null || aiImageReviewService == null
                || !(BpmnModelUtils.getFlowElementById(model, nodeKey) instanceof UserTask node)
                || node.getFormKey() == null || !node.getFormKey().matches("[0-9]+")) return null;
        return formService.getFormVersion(Long.valueOf(node.getFormKey()));
    }

    HistoricTaskInstance latestApprovedTask(org.flowable.task.api.TaskInfo consumer, BpmFormInputBinding binding, BpmnModel model) {
        return latestApprovedTask(consumer.getProcessInstanceId(), binding, model);
    }

    private HistoricTaskInstance latestApprovedTask(String instanceId, BpmFormInputBinding binding, BpmnModel model) {
        require(taskService.createTaskQuery().processInstanceId(instanceId)
                .taskDefinitionKey(binding.getSourceNodeKey()).count() == 0, "来源节点尚未完成全部审核");
        // 保留真正取消/驳回的轮次，只忽略或签完成时引擎自动结束的其他待办。
        List<HistoricTaskInstance> attempts = historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(instanceId).taskDefinitionKey(binding.getSourceNodeKey())
                .includeTaskLocalVariables().orderByHistoricTaskInstanceStartTime().desc()
                .orderByHistoricTaskInstanceEndTime().desc().list();
        boolean orReview = isOrReview(model, binding.getSourceNodeKey());
        HistoricTaskInstance source = attempts.stream()
                .filter(task -> !orReview || !"MI_END".equals(task.getDeleteReason()))
                .findFirst().orElse(null);
        require(source != null && source.getEndTime() != null && source.getTaskLocalVariables() != null
                && Objects.equals(BpmTaskStatusEnum.APPROVE.getStatus(),
                    source.getTaskLocalVariables().get(BpmnVariableConstants.TASK_VARIABLE_STATUS)),
                "来源节点最近一轮尚未审核通过，不能引用原始上传数据");
        require(!invalidTasks(instanceId).contains(source.getId()),
                "来源审核成果已因退回失效，请重新审核");
        return source;
    }

    private boolean isOrReview(BpmnModel model, String nodeKey) {
        if (!(BpmnModelUtils.getFlowElementById(model, nodeKey) instanceof UserTask node)) return false;
        var loop = node.getLoopCharacteristics();
        return loop != null && !loop.isSequential()
                && BpmUserTaskApproveMethodEnum.ANY.getCompletionCondition().replaceAll("\\s+", "")
                .equals(Objects.toString(loop.getCompletionCondition(), "").replaceAll("\\s+", ""));
    }

    public Object resolve(org.flowable.task.api.TaskInfo consumer, BpmFormInputBinding binding, BpmnModel model) {
        BpmApprovedStyleOutput config = configuration(model, binding.getSourceNodeKey());
        require(config != null && OUTPUT_FIELD.equals(binding.getSourceField()), "来源审核节点未配置成果输出，请重新发布流程");
        HistoricTaskInstance source = latestApprovedTask(consumer, binding, model);
        Object raw = source.getTaskLocalVariables().get(SNAPSHOT_VARIABLE);
        require(raw instanceof String, "来源审核任务没有成果快照，请使用发布后的新任务重新审核");
        Map<?, ?> snapshot = JsonUtils.parseObject((String) raw, Map.class);
        require(snapshot != null && Objects.equals(source.getId(), snapshot.get("taskId"))
                && Objects.equals(binding.getSourceNodeKey(), snapshot.get("nodeKey"))
                && Objects.equals(String.valueOf(binding.getSourceFormVersionId()), snapshot.get("formKey"))
                && Objects.equals(config.getSourceField(), snapshot.get("sourceField")), "来源审核成果版本不匹配，请重新审核");
        Object value = snapshot.get("value");
        validateOutput(value);
        return JsonUtils.parseObject(JsonUtils.toJsonString(value), Object.class);
    }

    /** 退回到审核节点或它的上游时，作废受影响的旧快照，保留无关分支。 */
    public void invalidateFrom(String instanceId, String targetKey, BpmnModel model) {
        Set<String> affected = new HashSet<>();
        collectReachable(model, targetKey, affected);
        invalidate(instanceId, affected, model);
    }

    public void invalidateAll(String instanceId, BpmnModel model) {
        Set<String> keys = new HashSet<>();
        BpmnModelUtils.getBpmnModelElements(model, UserTask.class).forEach(task -> keys.add(task.getId()));
        invalidate(instanceId, keys, model);
    }

    private void invalidate(String instanceId, Set<String> keys, BpmnModel model) {
        Set<String> invalid = invalidTasks(instanceId);
        int originalSize = invalid.size();
        for (String key : keys) {
            boolean excelSource = BpmnModelUtils.getBpmnModelElements(model, UserTask.class).stream()
                    .map(node -> BpmNormalPageExcelService.config(model, node.getId())).filter(Objects::nonNull)
                    .anyMatch(c -> key.equals(c.sourceNodeKey()) || key.equals(c.reviewNodeKey()));
            if (configuration(model, key) == null && !isReviewComponent(model, key, null) && !excelSource) continue;
            historyService.createHistoricTaskInstanceQuery().processInstanceId(instanceId)
                    .taskDefinitionKey(key).list().forEach(task -> invalid.add(task.getId()));
        }
        if (invalid.size() != originalSize) {
            runtimeService.setVariable(instanceId, INVALID_TASKS_VARIABLE, JsonUtils.toJsonString(invalid));
        }
    }

    private Set<String> invalidTasks(String instanceId) {
        Object value;
        try {
            value = runtimeService.getVariable(instanceId, INVALID_TASKS_VARIABLE);
        } catch (org.flowable.common.engine.api.FlowableObjectNotFoundException ignored) {
            // 流程结束后运行时变量已删除，必须继续检查历史失效标记。
            var variable = historyService.createHistoricVariableInstanceQuery().processInstanceId(instanceId)
                    .variableName(INVALID_TASKS_VARIABLE).singleResult();
            value = variable == null ? null : variable.getValue();
        }
        return value instanceof String ? new LinkedHashSet<>(JsonUtils.parseArray((String) value, String.class))
                : new LinkedHashSet<>();
    }

    private void collectReachable(BpmnModel model, String key, Set<String> visited) {
        if (!visited.add(key)) return;
        if (BpmnModelUtils.getFlowElementById(model, key) instanceof FlowNode node) {
            node.getOutgoingFlows().forEach(flow -> collectReachable(model, flow.getTargetRef(), visited));
        }
    }

    private BpmApprovedStyleOutput configuration(BpmnModel model, String key) {
        return BpmnModelUtils.getFlowElementById(model, key) instanceof UserTask task
                ? BpmApprovedStyleOutput.parse(task) : null;
    }

    /** 只读修图审核保存原始 items 成果，不转成旧 styles 格式或回退读取上传数据。 */
    private void validateOutput(Object value) {
        if (!(value instanceof Map<?, ?> result) || !result.containsKey("items") || result.containsKey("styles")) {
            validateStyles(value);
            return;
        }
        require(!Boolean.TRUE.equals(result.get("_uploading"))
                && Objects.toString(result.get("_validationError"), "").isBlank(), "修图成果尚未完成，不能输出审核成果");
        require(result.get("items") instanceof List<?> rows && !rows.isEmpty(), "审核修图款式不能为空");
        Set<String> ids = new HashSet<>();
        for (Object row : (List<?>) result.get("items")) {
            require(row instanceof Map<?, ?>, "审核修图款式数据格式不正确");
            Map<?, ?> item = (Map<?, ?>) row;
            String id = Objects.toString(item.get("styleId"), "").trim();
            require(!id.isEmpty() && ids.add(id), "审核修图款式标识不能为空或重复");
            require(item.get("styleName") instanceof String name && !name.isBlank(), "审核修图款式名称不能为空");
            require(item.get("retouchedImages") instanceof List<?> images && !images.isEmpty(), "每款必须有已上传的修图成果图片");
            List<?> images = (List<?>) item.get("retouchedImages");
            require(new HashSet<>(images).size() == images.size(), "审核修图成果图片不能重复");
            for (Object image : images) {
                require(image instanceof String url && (url.startsWith("https://") || url.startsWith("http://")),
                        "审核修图成果图片地址不合法");
            }
        }
    }

    private void validateStyles(Object value) {
        require(value instanceof Map<?, ?>, "款式来源必须是对象，请检查审核节点的输入槽位映射");
        Object raw = ((Map<?, ?>) value).get("styles");
        require(raw instanceof List<?> && !((List<?>) raw).isEmpty(), "审核款式不能为空，不能直接回退读取上传节点");
        Set<String> ids = new HashSet<>();
        for (Object row : (List<?>) raw) {
            require(row instanceof Map<?, ?>, "审核款式数据格式不正确");
            String id = Objects.toString(((Map<?, ?>) row).get("id"), "").trim();
            require(!id.isEmpty() && ids.add(id), "审核款式标识不能为空或重复");
        }
    }

    private void require(boolean condition, String message) {
        if (!condition) throw exception(APPROVED_STYLE_OUTPUT_INVALID, message);
    }
}
