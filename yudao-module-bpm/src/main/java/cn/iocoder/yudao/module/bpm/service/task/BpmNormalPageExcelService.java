package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelPublishExtension;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.*;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.Model;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.*;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.STYLE_ASSIGNMENT_INVALID;

/** 显式配置的新流程：常规款使用已审核文案 Excel，旧模型和 S/SA 保持原图片来源。 */
@Service
public class BpmNormalPageExcelService implements BpmModelPublishExtension {
    public static final String ATTRIBUTE = "normalPageExcel";
    public static final String FIELD = "__bpm_page_excel";
    private static final String SNAPSHOT = "pageExcelSnapshot";
    @Resource private RuntimeService runtimeService;
    @Resource private BpmFormService formService;
    @Resource private BpmApprovedStyleOutputService approvedOutputService;
    @Resource private BpmStyleAssignmentBatchMapper batchMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private List<BpmBusinessStyleProvider> businessStyleProviders = List.of();

    public record Config(String sourceNodeKey, Long sourceFormVersionId, String sourceField,
                         String reviewNodeKey, String reviewField, String dispatchNodeKey,
                         String makeNodeKey, String pageReviewNodeKey, String materialField) { }

    static Config config(BpmnModel model, String key) {
        FlowElement node = BpmnModelUtils.getFlowElementById(model, key);
        String json = node instanceof UserTask task ? task.getAttributeValue(NAMESPACE, ATTRIBUTE) : null;
        return json == null || json.isBlank() ? null : JsonUtils.parseObject(json, Config.class);
    }

    public boolean enabled(Task task, BpmnModel model) {
        return task.getProcessDefinitionId().startsWith("clothing_new_product:")
                && config(model, task.getTaskDefinitionKey()) != null
                && "NORMAL".equals(runtimeService.getVariable(task.getProcessInstanceId(), "visualLevel"));
    }

    public boolean replaces(Task task, BpmnModel model, String field) {
        Config c = config(model, task.getTaskDefinitionKey());
        return c != null && task.getTaskDefinitionKey().equals(c.dispatchNodeKey())
                && Objects.equals(field, c.materialField()) && enabled(task, model);
    }

    /** 从服务端已通过的制作/审核两份任务快照取文件，绝不读客户端 URL 或全局同名变量。 */
    Map<String, Object> approvedExcel(Task task, BpmnModel model, Config c) {
        var binding = new BpmFormInputBinding().setSourceNodeKey(c.sourceNodeKey());
        var source = approvedOutputService.latestApprovedTask(task, binding, model);
        var review = approvedOutputService.latestApprovedTask(task,
                new BpmFormInputBinding().setSourceNodeKey(c.reviewNodeKey()), model);
        require(Objects.equals(String.valueOf(c.sourceFormVersionId()), source.getFormKey())
                        && Objects.equals(node(model, c.reviewNodeKey()).getFormKey(), review.getFormKey())
                        && !source.getEndTime().after(review.getCreateTime())
                        && !review.getEndTime().after(task.getCreateTime()),
                "文案 Excel 与本轮审核不一致，请重新审核并分发");
        Object value = source.getTaskLocalVariables().get(c.sourceField());
        List<String> files = fileUrls(value);
        require(!files.isEmpty(), "常规款请先上传文案 Excel 并通过文案审核");
        return Map.of("sourceTaskId", source.getId(), "reviewTaskId", review.getId(), "files", files);
    }

    static List<String> fileUrls(Object value) {
        List<?> values = value instanceof String text ? Arrays.asList(text.split(","))
                : value instanceof List<?> list ? list : List.of();
        List<String> files = new ArrayList<>();
        for (Object raw : values) {
            require(raw instanceof String, "文案 Excel 文件格式不正确");
            String url = ((String) raw).trim();
            if (url.isEmpty()) continue;
            try {
                URI uri = URI.create(url);
                require(Set.of("http", "https").contains(Objects.toString(uri.getScheme(), "").toLowerCase(Locale.ROOT))
                                && uri.getHost() != null && uri.getPath() != null
                                && uri.getPath().toLowerCase(Locale.ROOT).matches(".*\\.xlsx?"),
                        "文案资料必须是可下载的 xls/xlsx 文件");
            } catch (IllegalArgumentException ex) {
                throw exception(STYLE_ASSIGNMENT_INVALID, "文案 Excel 下载地址不正确");
            }
            files.add(url);
        }
        return files;
    }

    public Map<String, Object> dispatchSource(Task task, BpmnModel model) {
        Config c = config(model, task.getTaskDefinitionKey());
        require(c != null && replaces(task, model, c.materialField()), "当前节点未启用常规款 Excel 分发");
        Map<String, Object> snapshot = approvedExcel(task, model, c);
        Set<String> numbers = new TreeSet<>();
        businessStyleProviders.forEach(provider -> provider.styleNumbers(task.getProcessInstanceId()).stream()
                .filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).forEach(numbers::add));
        require(!numbers.isEmpty(), "当前任务没有关联款号，无法分配页面制作人员");
        List<Map<String, Object>> styles = numbers.stream().map(number -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "excel-page:" + number);
            row.put("styleName", number);
            row.put("mainStyleNo", number);
            row.put(SNAPSHOT, snapshot);
            return row;
        }).toList();
        return Map.of("schemaVersion", 1, "styles", styles);
    }

    /** 制作/审核复核批次冻结的文案版本；不能悄悄换成返工后另一份文件。 */
    public Map<String, Object> currentExcel(Task task, BpmnModel model) {
        Config c = config(model, task.getTaskDefinitionKey());
        Map<String, Object> current = approvedExcel(task, model, c);
        if (!task.getTaskDefinitionKey().equals(c.dispatchNodeKey())) {
            var batch = batchMapper.latest(task.getProcessInstanceId(), c.makeNodeKey(), false);
            require(batch != null && Set.of("ACTIVE", "COMPLETED").contains(batch.getStatus())
                            && batch.getStylesJson() != null && !batch.getStylesJson().isEmpty()
                            && batch.getStylesJson().stream().allMatch(row -> current.equals(row.get(SNAPSHOT))),
                    "页面分发使用的文案 Excel 已失效，请退回页面分发重新分配");
        }
        return current;
    }

    public void decorate(Task task, BpmnModel model, BpmFormVersionDO form,
                         Map<String, Object> variables, Map<String, Object> slots) {
        if (!enabled(task, model)) return;
        Map<String, Object> snapshot = currentExcel(task, model);
        List<String> fields = new ArrayList<>(form.getFields());
        fields.removeIf(json -> FIELD.equals(JsonUtils.parseObject(json, Map.class).get("field")));
        fields.add(0, JsonUtils.toJsonString(Map.of("type", "UploadFile", "field", FIELD,
                "title", "已审核文案 Excel", "props", Map.of("disabled", true, "fileType", List.of("xls", "xlsx")))));
        form.setFields(fields);
        slots.put(FIELD, snapshot.get("files"));
        variables.put(FIELD, snapshot.get("files"));
    }

    @Override public void validate(Long userId, Model model, BpmnModel bpmn) {
        for (UserTask task : BpmnModelUtils.getBpmnModelElements(bpmn, UserTask.class)) {
            Config c = config(bpmn, task.getId());
            if (c == null) continue;
            require("clothing_new_product".equals(model.getKey()), "文案 Excel 页面来源仅用于服装上新流程");
            require(c.sourceFormVersionId() != null && c.materialField() != null
                            && c.sourceNodeKey() != null && c.reviewNodeKey() != null
                            && c.dispatchNodeKey() != null && c.makeNodeKey() != null && c.pageReviewNodeKey() != null,
                    "文案 Excel 页面来源配置不完整");
            require(Set.of(c.dispatchNodeKey(), c.makeNodeKey(), c.pageReviewNodeKey()).contains(task.getId()),
                    "文案 Excel 配置只能用于同组页面分发、制作、审核节点");
            UserTask source = node(bpmn, c.sourceNodeKey()), review = node(bpmn, c.reviewNodeKey());
            require(String.valueOf(c.sourceFormVersionId()).equals(source.getFormKey()), "文案来源表单版本不匹配");
            var rule = rules(source).get(c.sourceField());
            require(rule != null && "UploadFile".equalsIgnoreCase(Objects.toString(rule.get("type"))),
                    "文案 Excel 来源必须是上传文件组件");
            require(bindings(review).stream().anyMatch(b -> Objects.equals(c.reviewField(), b.getTargetField())
                            && Objects.equals(c.sourceNodeKey(), b.getSourceNodeKey())
                            && Objects.equals(c.sourceFormVersionId(), b.getSourceFormVersionId())
                            && Objects.equals(c.sourceField(), b.getSourceField())), "文案审核未绑定指定 Excel");
            UserTask dispatch = node(bpmn, c.dispatchNodeKey()), make = node(bpmn, c.makeNodeKey());
            UserTask pageReview = node(bpmn, c.pageReviewNodeKey());
            require(reachable(source, review.getId(), new HashSet<>())
                            && reachable(review, dispatch.getId(), new HashSet<>()), "文案审核必须在页面分发上游");
            require(BpmnModelUtils.getNextUserTasks(dispatch).equals(List.of(make))
                            && BpmnModelUtils.getNextUserTasks(make).equals(List.of(pageReview)),
                    "Excel 页面模式必须保持分发、制作、审核串行衔接");
            for (UserTask page : List.of(dispatch, make, pageReview)) {
                require(c.equals(config(bpmn, page.getId())), "同组页面节点的 Excel 配置必须一致");
            }
            require(rules(dispatch).values().stream().anyMatch(r -> "ClothingTaskAssignment".equals(r.get("type"))
                            && r.get("props") instanceof Map<?, ?> props && c.materialField().equals(props.get("styleSourceField")))
                            && rules(make).values().stream().anyMatch(r -> "ClothingRetouchSubmission".equals(r.get("type"))),
                    "Excel 页面模式需保留任务分配及成果提交组件");
        }
    }

    private Map<String, Map<String, Object>> rules(UserTask node) {
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(node.getFormKey()));
        require(form != null, "Excel 页面模式引用的表单不存在");
        return BpmFormSchemaUtils.extractFieldRules(form.getFields());
    }
    private static List<BpmFormInputBinding> bindings(UserTask node) {
        String json = node.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        return json == null ? List.of() : JsonUtils.parseArray(json, BpmFormInputBinding.class);
    }
    private static UserTask node(BpmnModel model, String id) {
        require(id != null && BpmnModelUtils.getFlowElementById(model, id) instanceof UserTask, "Excel 页面模式节点不存在");
        return (UserTask) BpmnModelUtils.getFlowElementById(model, id);
    }
    private static boolean reachable(FlowNode node, String target, Set<String> visited) {
        if (node.getId().equals(target)) return true;
        return visited.add(node.getId()) && node.getOutgoingFlows().stream()
                .anyMatch(f -> f.getTargetFlowElement() instanceof FlowNode next && reachable(next, target, visited));
    }
    private static void require(boolean valid, String message) {
        if (!valid) throw exception(STYLE_ASSIGNMENT_INVALID, message);
    }
    @Override public void published(Long userId, Model model, BpmnModel bpmn, String definitionId) { }
}
