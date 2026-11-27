package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskApproveMethodEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelPublishExtension;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.*;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Model;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskInfo;
import org.flowable.task.api.history.HistoricTaskInstance;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.STYLE_ASSIGNMENT_INVALID;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_FORM_INPUT_BINDINGS;

/**
 * 服装上新：按发布表单中的任务分配 -> AI生图工作台/成果提交识别款式级分发，不依赖节点 ID。
 * 不接管 Flowable 创建待办，只衔接人员、冻结授权和汇总成果。
 * 所有写方法在 BpmTaskService 的审批/退回事务内执行，批次行锁串行化同批提交。
 */
@Service
public class BpmStyleAssignmentService implements BpmModelPublishExtension {
    public static final String DISPATCH = "image_dispatch";
    public static final String GENERATE = "model_image_generate";
    private static final String ASSIGNMENT = "ClothingTaskAssignment";
    private static final String GENERATOR = "ClothingAiImageGenerator";
    private static final String RETOUCH = "ClothingRetouchSubmission";
    private static final String VIDEO = "ClothingAiVideoWorkbench";
    @Resource private BpmStyleAssignmentBatchMapper batchMapper;
    @Resource private BpmFormService formService;
    @Resource private BpmApprovedStyleOutputService approvedOutputService;
    @Resource private BpmNormalPageExcelService normalPageExcelService;
    @Resource private AdminUserApi adminUserApi;
    @Resource private TaskService taskService;
    @Resource private RuntimeService runtimeService;
    @Resource private HistoryService historyService;
    @Resource private RepositoryService repositoryService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private List<BpmBusinessStyleProvider> businessStyleProviders = List.of();
    @Resource private cn.iocoder.yudao.module.system.api.permission.PermissionApi permissionApi;

    /** 发布前检查款式分发及沿用处理人的审核方式。 */
    @Override
    public void validate(Long userId, Model model, BpmnModel bpmnModel) {
        if (!"clothing_new_product".equals(model.getKey())) return;
        for (UserTask target : BpmnModelUtils.getBpmnModelElements(bpmnModel, UserTask.class)) {
            if (hasComponent(target.getFormKey(), ASSIGNMENT) && hasManagedDispatchTarget(target)) {
                validateDispatchLoop(target.getLoopCharacteristics());
            }
            if (!hasComponent(target.getFormKey(), GENERATOR)) continue;
            BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(target.getFormKey()));
            boolean inherited = BpmFormSchemaUtils.extractFieldRules(form.getFields()).values().stream()
                    .anyMatch(rule -> GENERATOR.equalsIgnoreCase(text(rule.get("type")))
                            && Boolean.TRUE.equals(object(rule.get("props")).get("inheritStyleAssignees")));
            if (!inherited) continue;
            Map<String, Object> generator = singleRule(form, GENERATOR);
            Map<String, Object> props = object(generator.get("props"));
            if (!Boolean.TRUE.equals(props.get("inheritStyleAssignees"))) continue;
            validateTarget(target);
            BpmFormInputBinding binding = componentBinding(target, text(props.get("materialSourceField")));
            FlowElement source = BpmnModelUtils.getFlowElementById(bpmnModel, binding.getSourceNodeKey());
            require(source instanceof UserTask, "节点【" + target.getName() + "】沿用处理人的来源必须是用户审核节点");
            validateInheritedReviewLoop((UserTask) source);
        }
    }

    @Override
    public void published(Long userId, Model model, BpmnModel bpmnModel, String definitionId) {
        // 只校验模型，不在发布阶段创建运行时批次或改动已有实例。
    }

    /** 返回该用户已获分配的款式；无分发记录或未分配时返回空集合，由调用方回退为下载全部款式。 */
    public Set<String> assignedStyleIds(String instanceId, Long userId) {
        return assignedStyleIds(batchMapper.latest(instanceId, null, false), userId);
    }

    /** 下载仅使用来源审核上游对应的最新分发，不混入其他动态生图节点的人员清单。 */
    public Set<String> assignedStyleIds(String instanceId, Long userId, Set<String> sourceNodes) {
        BpmStyleAssignmentBatchDO batch = batchMapper.latestPerNode(instanceId, false).stream()
                .filter(value -> sourceNodes.contains(value.getTargetNodeKey())).findFirst().orElse(null);
        return assignedStyleIds(batch, userId);
    }

    private Set<String> assignedStyleIds(BpmStyleAssignmentBatchDO batch, Long userId) {
        if (batch == null || "INVALID".equals(batch.getStatus()) || batch.getAssigneesJson() == null) return Set.of();
        return batch.getAssigneesJson().entrySet().stream()
                .filter(entry -> Objects.equals(String.valueOf(entry.getValue()), String.valueOf(userId)))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    /** null=有完整查看权限，空集合=仅能看业务元信息。不能凭猜测实例ID查看其他人的素材。 */
    public Set<String> viewerStyleIds(String instanceId, Long userId) {
        if (instanceId == null) return null;
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(instanceId, null, false);
        if (batch == null) return null;
        if (permissionApi.hasAnyPermissions(userId, "clothing:task:manage")) return null;
        List<Task> ownTasks = taskService.createTaskQuery().processInstanceId(instanceId)
                .taskAssignee(String.valueOf(userId)).list();
        if (ownTasks.stream().anyMatch(task -> !isScoped(task))) return null;
        if (ownTasks.isEmpty()) return assignedStyleIds(batch, userId);
        Set<String> ids = new HashSet<>();
        ownTasks.forEach(task -> ids.addAll(assignedStyleIds(batchMapper.latest(instanceId, task.getTaskDefinitionKey(), false), userId)));
        return ids;
    }

    public static Map<String, Object> maskVariables(Map<String, Object> variables, Set<String> ids) {
        if (variables == null || ids == null) return variables;
        Map<String, Object> result = new LinkedHashMap<>();
        variables.forEach((key, value) -> {
            if (value instanceof Map<?, ?> map && map.get("styles") instanceof List<?>) {
                Map<String, Object> copy = new LinkedHashMap<>();
                copy.put("schemaVersion", map.getOrDefault("schemaVersion", null));
                copy.put("styles", styles(value).stream().filter(style -> ids.contains(text(
                        style.get("sourceStyleId") != null ? style.get("sourceStyleId") : style.get("id")))).toList());
                result.put(key, copy);
            } else if (value instanceof Map<?, ?> map && map.get("items") instanceof List<?>) {
                Map<String, Object> copy = new LinkedHashMap<>();
                copy.put("schemaVersion", map.getOrDefault("schemaVersion", null));
                copy.put("items", resultRows(value, true).stream()
                        .filter(item -> ids.contains(text(item.get("styleId")))).toList());
                result.put(key, copy);
            } else if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
                result.put(key, value);
            }
            // 其他复杂值（历史分配明细、动作输出图片数组等）没有款式归属，不能下发。
        });
        return result;
    }


    private boolean clothing(String definitionId) {
        return definitionId != null && definitionId.startsWith("clothing_new_product:");
    }

    public boolean isDispatch(Task task) {
        return task != null && clothing(task.getProcessDefinitionId())
                && (DISPATCH.equals(task.getTaskDefinitionKey()) || hasComponent(task, ASSIGNMENT));
    }

    public boolean isScoped(Task task) {
        return task != null && clothing(task.getProcessDefinitionId())
                && batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), false) != null;
    }

    private boolean hasComponent(Task task, String type) {
        return hasComponent(task.getFormKey(), type);
    }

    /** 与运行时接管范围一致：其他历史任务分配表单不要求款式批次。 */
    private boolean hasManagedDispatchTarget(UserTask source) {
        return DISPATCH.equals(source.getId()) || BpmnModelUtils.getNextUserTasks(source).stream()
                .anyMatch(next -> hasComponent(next.getFormKey(), GENERATOR)
                        || hasComponent(next.getFormKey(), RETOUCH) || hasComponent(next.getFormKey(), VIDEO));
    }

    private boolean hasComponent(String formKey, String type) {
        if (formKey == null || !formKey.matches("[0-9]+")) return false;
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(formKey));
        if (form == null || form.getFields() == null) return false;
        List<Map<String, Object>> found = new ArrayList<>();
        form.getFields().forEach(field -> walk(JsonUtils.parseObject(field, Object.class), rule -> {
            if (type.equalsIgnoreCase(text(rule.get("type")))) found.add(rule);
        }));
        return !found.isEmpty();
    }

    private String sourceNodeKey(BpmStyleAssignmentBatchDO batch) {
        var source = historyService.createHistoricTaskInstanceQuery().taskId(batch.getSourceTaskId()).singleResult();
        require(source != null && batch.getProcessInstanceId().equals(source.getProcessInstanceId()),
                "分发节点历史不存在，不能复用或退回旧批次");
        return source.getTaskDefinitionKey();
    }

    /** 在通用审批入口调用，不能通过通用 BPM 接口绕开业务授权。 */
    public void beforeApprove(Task task, BpmTaskApproveReqVO request, BpmnModel model,
                              Map<String, Object> resolvedSlots) {
        if (!clothing(task.getProcessDefinitionId())) return;
        if (isDispatch(task)) {
            prepareDispatch(task, request, model, resolvedSlots);
        } else if (isScoped(task)) {
            BpmStyleAssignmentBatchDO batch = requireBatch(task, true);
            BpmFormVersionDO form = formService.getFormVersion(batch.getTargetFormVersionId());
            keepFormFields(request, form);
            Map<String, Object> value = object(request.getVariables().get(batch.getResultField()));
            Map<String, Object> rule = resultRule(form);
            validateSubmission(batch, task, value, rule, true);
            // 成果先写本待办，最后一人的 complete 才会推进审核；同事务回滚。
            Map<String, Object> results = new LinkedHashMap<>(batch.getResultsJson());
            require(!results.containsKey(task.getId()), "当前待办已提交，请刷新页面");
            results.put(task.getId(), value);
            batch.setResultsJson(results);
            if (results.size() == batch.getTaskIdsJson().size()) batch.setStatus("COMPLETED");
            batchMapper.updateById(batch);
        }
    }

    private void prepareDispatch(Task task, BpmTaskApproveReqVO request, BpmnModel model,
                                 Map<String, Object> slots) {
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(task.getFormKey()));
        Map<String, Object> rule = singleRule(form, ASSIGNMENT);
        Map<String, Object> variables = new HashMap<>(runtimeService.getVariables(task.getProcessInstanceId()));
        Map<String, Object> submitted = new HashMap<>(request.getVariables() == null ? Map.of() : request.getVariables());
        submitted.keySet().retainAll(BpmFormSchemaUtils.extractDataFields(form.getFields()));
        variables.putAll(submitted);
        FlowElement current = BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey());
        List<UserTask> next = BpmnModelUtils.getNextUserTasks(current, model, variables);
        // 仅接管已支持的按款式执行组件，其他业务分发保持原有办理逻辑。
        boolean supportedTarget = next.stream().anyMatch(node -> hasComponent(node.getFormKey(), GENERATOR)
                || hasComponent(node.getFormKey(), RETOUCH) || hasComponent(node.getFormKey(), VIDEO));
        if (!supportedTarget && !DISPATCH.equals(task.getTaskDefinitionKey())) return;
        validateDispatchLoop(((UserTask) current).getLoopCharacteristics());
        if (isOrReview((UserTask) current)) {
            // 调用方已持有业务行锁；锁后复核真实待办，旧页面和重复请求不能覆盖胜出者。
            Task active = taskService.createTaskQuery().taskId(task.getId())
                    .taskTenantId(FlowableUtils.getTenantId()).singleResult();
            require(active != null && !active.isSuspended()
                            && Objects.equals(task.getAssignee(), active.getAssignee())
                            && Objects.equals(task.getProcessInstanceId(), active.getProcessInstanceId()),
                    "任务已被其他人处理或已失效，请刷新页面");
        }
        require(next.size() == 1, "款式分发必须连接唯一的生图、修图或视频制作节点，请勿连接多个分支");
        UserTask target = next.get(0);
        keepFormFields(request, form);
        Map<String, Object> props = object(rule.get("props"));
        String sourceField = text(props.get("styleSourceField"));
        require(!sourceField.isBlank() && slots.containsKey(sourceField),
                "任务分配的款式来源必须是当前节点已映射的输入槽位，不能只填写字段名");
        // 后续制作只使用显式审核成果，不回退原始上传或信任客户端传入的同名字段。
        BpmFormInputBinding approvedBinding = inputBinding((UserTask) current, sourceField);
        boolean excelPage = normalPageExcelService != null && normalPageExcelService.replaces(task, model, sourceField);
        boolean approvedSubmission = !excelPage && (hasComponent(target.getFormKey(), RETOUCH) || hasComponent(target.getFormKey(), VIDEO))
                && approvedBinding != null && BpmApprovedStyleOutput.OUTPUT_FIELD.equals(approvedBinding.getSourceField());
        Object sourceValue = excelPage ? normalPageExcelService.dispatchSource(task, model)
                : approvedSubmission ? approvedOutputService.resolve(task, approvedBinding, model)
                : slots.get(sourceField);
        List<Map<String, Object>> styles = approvedSubmission ? approvedSubmissionSources(sourceValue)
                : canonicalSources(styles(sourceValue));
        if (!approvedSubmission && (hasComponent(target.getFormKey(), RETOUCH) || hasComponent(target.getFormKey(), VIDEO))) {
            styles = styles.stream().filter(style -> !"SKIPPED".equals(style.get("status"))).toList();
        }
        Map<String, Object> assignment = object(request.getVariables().get(text(rule.get("field"))));
        Map<String, Long> assignees = resolveAssignees(styles, assignment);
        Set<Long> users = new LinkedHashSet<>(assignees.values());
        adminUserApi.validateUserList(users);
        String candidateField = text(props.get("candidateSourceField"));
        if (!candidateField.isBlank()) {
            require(slots.get(candidateField) instanceof List<?>, "候选人来源必须是已映射的列表输入槽位");
            Set<Long> candidates = new HashSet<>();
            for (Object entry : (List<?>) slots.get(candidateField)) {
                Map<String, Object> user = object(entry);
                if (user.get("status") == null || "0".equals(text(user.get("status")))) {
                    candidates.add(userId(user.get("id")));
                }
            }
            require(candidates.containsAll(users), "处理人不在配置的候选人范围内");
        }
        validateTarget(target);
        require(target.getFormKey() != null && target.getFormKey().matches("[0-9]+"), "执行节点必须绑定已发布表单");
        BpmFormVersionDO targetForm = formService.getFormVersion(Long.valueOf(target.getFormKey()));
        Map<String, Object> component = resultRule(targetForm);
        boolean retouch = RETOUCH.equalsIgnoreCase(text(component.get("type")));
        boolean video = VIDEO.equalsIgnoreCase(text(component.get("type")));
        String materialField = text(object(component.get("props")).get(retouch ? "styleSourceField" : "materialSourceField"));
        require(BpmFormSchemaUtils.extractInputSlotFields(targetForm.getFields()).contains(materialField),
                "执行组件的款式来源必须指向本表单输入槽位");
        if (retouch) {
            if (!approvedSubmission && !excelPage) {
                BpmFormInputBinding source = reviewSourceBinding((UserTask) current, sourceField, model);
                require(source != null, "款式分发来源须为 AI生图审核完整成果或显式输出的审核通过成果");
                for (Map<String, Object> style : styles) {
                    require("CONFIRMED".equals(style.get("status")) && !list(style.get("selectedImageUrls")).isEmpty(),
                            "修图分发只能使用已确认的审核通过图片");
                }
            }
        }
        if (retouch || video) {
            BpmFormInputBinding targetBinding = inputBinding(target, materialField);
            require(targetBinding != null && task.getTaskDefinitionKey().equals(targetBinding.getSourceNodeKey())
                    && text(rule.get("field")).equals(targetBinding.getSourceField())
                    && Objects.equals(form.getId(), targetBinding.getSourceFormVersionId()),
                    "执行组件的款式输入槽位须映射当前分发节点的任务分配组件");
        }
        // 顺序审批期间只校验和保存分配；最后一位通过时才冻结批次并绑定下游待办。
        if (isLastDispatchApproval(task, (UserTask) current)) {
            createBatch(task, target, targetForm, component, materialField, styles, assignees);
        }
        selectAssignees(request, variables, target.getId(), users);
    }

    /** 一次分配同款同人；入参须先经图片审核校验重建。只在审核通过事务内建立下游批次，不提前冻结图片。 */
    public void prepareInheritedAssignments(Task task, BpmTaskApproveReqVO request, BpmnModel model) {
        if (!clothing(task.getProcessDefinitionId())) return;
        Map<String, Object> variables = new HashMap<>(runtimeService.getVariables(task.getProcessInstanceId()));
        variables.putAll(request.getVariables() == null ? Map.of() : request.getVariables());
        List<UserTask> next = BpmnModelUtils.getNextUserTasks(
                BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey()), model, variables);
        for (UserTask target : next) {
            if (!hasComponent(target.getFormKey(), GENERATOR)) continue;
            BpmFormVersionDO targetForm = formService.getFormVersion(Long.valueOf(target.getFormKey()));
            Map<String, Object> generator = singleRule(targetForm, GENERATOR);
            if (!Boolean.TRUE.equals(object(generator.get("props")).get("inheritStyleAssignees"))) continue;
            require(next.size() == 1, "沿用处理人的审核节点须衔接唯一的后续生图节点，请保持串行流程");
            validateTarget(target);
            String materialField = text(object(generator.get("props")).get("materialSourceField"));
            require(BpmFormSchemaUtils.extractInputSlotFields(targetForm.getFields()).contains(materialField),
                    "沿用处理人的工作台素材来源必须指向本表单输入槽位");
            BpmFormInputBinding materialBinding = componentBinding(target, materialField);
            require(task.getTaskDefinitionKey().equals(materialBinding.getSourceNodeKey())
                    && Objects.equals(task.getFormKey(), String.valueOf(materialBinding.getSourceFormVersionId())),
                    "沿用款式处理人的生图节点须直接衔接槽位来源审核节点，且映射表单版本必须一致");
            require(task.getFormKey() != null && task.getFormKey().matches("[0-9]+"), "来源审核节点必须绑定已发布表单");
            BpmFormVersionDO reviewForm = formService.getFormVersion(Long.valueOf(task.getFormKey()));
            Map<String, Object> reviewRule = ruleByField(reviewForm, "ClothingAiImageReview", materialBinding.getSourceField());
            require(BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey()) instanceof UserTask,
                    "来源必须是用户审核节点");
            UserTask reviewNode = (UserTask) BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey());
            validateInheritedReviewLoop(reviewNode);
            BpmFormInputBinding generationBinding = componentBinding(reviewNode,
                    text(object(reviewRule.get("props")).get("resultSourceField")));
            BpmStyleAssignmentBatchDO source = batchMapper.latest(task.getProcessInstanceId(), generationBinding.getSourceNodeKey(), true);
            require(source != null && "COMPLETED".equals(source.getStatus()), "来源生图任务没有已完成的款式分发记录，不能沿用处理人");
            // 源批次行锁串行化审核提交；等待锁期间，或签同伴可能已经通过并取消了本待办。
            require(taskService.createTaskQuery().taskId(task.getId()).count() == 1,
                    "当前审核待办已处理或取消，请刷新页面");
            require(Objects.equals(source.getTargetFormVersionId(), generationBinding.getSourceFormVersionId())
                    && Objects.equals(source.getResultField(), generationBinding.getSourceField()),
                    "审核输入必须映射来源生图批次的完整成果，不能沿用其他组件的分配");
            Object reviewed = request.getVariables().get(materialBinding.getSourceField());
            List<Map<String, Object>> styles = canonicalSources(styles(reviewed));
            Map<String, Long> assignees = inheritedAssignees(source, styles);
            Set<Long> users = new LinkedHashSet<>(assignees.values());
            adminUserApi.validateUserList(users);
            selectAssignees(request, variables, target.getId(), users);
            // 或签本次通过即结束整轮；全员会签仍等最后一人，不能统一按剩余待办数判断。
            if (!isOrReview(reviewNode) && taskService.createTaskQuery().processInstanceId(task.getProcessInstanceId())
                    .taskDefinitionKey(task.getTaskDefinitionKey()).count() > 1) continue;
            createBatch(task, target, targetForm, generator, materialField, styles, assignees);
        }
    }

    static Map<String, Long> inheritedAssignees(BpmStyleAssignmentBatchDO source, List<Map<String, Object>> styles) {
        require(source.getAssigneesJson() != null && !source.getAssigneesJson().isEmpty(), "上游款式分配记录为空");
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map<String, Object> style : styles) {
            String id = text(style.get("id"));
            require(!id.isBlank() && !result.containsKey(id) && source.getAssigneesJson().containsKey(id),
                    "审核款式与上游分配不一致，不能添加或重复款式");
            boolean skipped = "SKIPPED".equals(style.get("status"));
            require(style.get("materials") instanceof Map<?, ?> && (skipped || ("CONFIRMED".equals(style.get("status"))
                    && !list(style.get("selectedImageUrls")).isEmpty())), "请先确认全部款式的图片审核结果");
            result.put(id, userId(source.getAssigneesJson().get(id)));
        }
        require(result.keySet().equals(source.getAssigneesJson().keySet()), "审核成果不能遗漏上游已分配的款式");
        return result;
    }

    private static BpmFormInputBinding componentBinding(UserTask node, String field) {
        String json = node.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        List<BpmFormInputBinding> bindings = json == null || json.isBlank() ? List.of()
                : JsonUtils.parseArray(json, BpmFormInputBinding.class);
        List<BpmFormInputBinding> matched = bindings.stream().filter(binding -> field.equals(binding.getTargetField()))
                .filter(binding -> binding.getSourceType() == null || binding.getSourceType().isBlank()
                        || BpmFormInputBinding.SOURCE_NODE_COMPONENT.equals(binding.getSourceType())).toList();
        require(!field.isBlank() && matched.size() == 1 && !text(matched.get(0).getSourceNodeKey()).isBlank(),
                "沿用处理人须配置唯一的节点组件输入槽位映射");
        return matched.get(0);
    }

    private void createBatch(Task task, UserTask target, BpmFormVersionDO targetForm,
                             Map<String, Object> generator, String materialField,
                             List<Map<String, Object>> styles, Map<String, Long> assignees) {
        BpmStyleAssignmentBatchDO old = batchMapper.latest(task.getProcessInstanceId(), target.getId(), true);
        require(taskService.createTaskQuery().processInstanceId(task.getProcessInstanceId())
                .taskDefinitionKey(target.getId()).count() == 0, "仍有执行待办未撤回，不能再次分发");
        if (old != null) {
            old.setStatus("INVALID");
            batchMapper.updateById(old);
        }
        Set<String> businessStyles = new LinkedHashSet<>();
        businessStyleProviders.forEach(provider -> businessStyles.addAll(provider.styleNumbers(task.getProcessInstanceId())));
        styles = styles.stream().map(source -> {
            Map<String, Object> frozen = new LinkedHashMap<>(source);
            String main = pageMainStyleNo(source, businessStyles);
            if (!main.isEmpty()) frozen.put("mainStyleNo", main);
            return frozen;
        }).toList();
        BpmStyleAssignmentBatchDO batch = new BpmStyleAssignmentBatchDO()
                .setProcessInstanceId(task.getProcessInstanceId()).setSourceTaskId(task.getId())
                .setTargetNodeKey(target.getId()).setTargetFormVersionId(targetForm.getId())
                .setResultField(text(generator.get("field"))).setMaterialField(materialField)
                .setStatus("ACTIVE").setStylesJson(styles).setAssigneesJson(assignees)
                .setTaskIdsJson(new LinkedHashMap<>()).setResultsJson(new LinkedHashMap<>());
        batchMapper.insert(batch);
    }

    private static void selectAssignees(BpmTaskApproveReqVO request, Map<String, Object> variables,
                                        String nodeKey, Set<Long> users) {
        // 不信任客户端手填的下游处理人，也不复用上一轮流程变量中的人员。
        Map<String, List<Long>> selected = FlowableUtils.getApproveUserSelectAssignees(variables);
        selected = selected == null ? new HashMap<>() : new HashMap<>(selected);
        selected.put(nodeKey, new ArrayList<>(users));
        Map<String, Object> submitted = new HashMap<>(request.getVariables() == null ? Map.of() : request.getVariables());
        submitted.put(PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES, selected);
        request.setVariables(submitted);
        Map<String, List<Long>> nextAssignees = request.getNextAssignees() == null
                ? new HashMap<>() : new HashMap<>(request.getNextAssignees());
        nextAssignees.put(nodeKey, new ArrayList<>(users));
        request.setNextAssignees(nextAssignees);
    }

    public static void validateTarget(UserTask target) {
        require(Objects.equals(BpmnModelUtils.parseCandidateStrategy(target),
                BpmTaskCandidateStrategyEnum.APPROVE_USER_SELECT.getStrategy()),
                "款式执行节点的用户任务须配置为“审批人自选”，不能同时指定固定成员");
        Integer sameUserHandler = BpmnModelUtils.parseAssignStartUserHandlerType(target);
        require(sameUserHandler == null || sameUserHandler == 1,
                "款式执行节点的‘审批人与提交人为同一人时’须选择‘由发起人对自己审批’，不能跳过或转交");
        Integer approveType = BpmnModelUtils.parseApproveType(target);
        require(approveType == null || approveType == 1, "款式执行节点必须人工办理，不能自动通过或自动拒绝");
        require(target.getSkipExpression() == null || target.getSkipExpression().isBlank(), "款式执行节点不能配置跳过表达式");
        MultiInstanceLoopCharacteristics loop = target.getLoopCharacteristics();
        require(loop != null && !loop.isSequential(), "款式执行节点须配置并行多实例（会签）");
        validateAllCompleted(loop);
    }

    /** 或签仅接受设计器的标准条件；执行节点的全员完成校验保持独立。 */
    public static void validateDispatchLoop(MultiInstanceLoopCharacteristics loop) {
        if (isOrLoop(loop)) return;
        require(loop == null || loop.isSequential(), "款式分发支持单人、按顺序依次审批或或签，不支持并行会签及比例完成");
        validateAllCompleted(loop);
    }

    private boolean isLastDispatchApproval(Task task, UserTask node) {
        MultiInstanceLoopCharacteristics loop = node.getLoopCharacteristics();
        validateDispatchLoop(loop);
        if (loop == null || isOrLoop(loop)) return true;
        Object count = runtimeService.getVariable(task.getExecutionId(), "nrOfInstances");
        Object counter = runtimeService.getVariable(task.getExecutionId(), "loopCounter");
        require(count instanceof Number && counter instanceof Number, "无法确认款式分发的顺序审批轮次，请重新办理");
        int total = ((Number) count).intValue();
        int index = ((Number) counter).intValue();
        require(total > 0 && index >= 0 && index < total, "款式分发的顺序审批轮次无效");
        return index == total - 1;
    }

    private static boolean isOrReview(UserTask node) {
        return isOrLoop(node.getLoopCharacteristics());
    }

    private static boolean isOrLoop(MultiInstanceLoopCharacteristics loop) {
        return loop != null && !loop.isSequential()
                && BpmUserTaskApproveMethodEnum.ANY.getCompletionCondition().replaceAll("\\s+", "")
                .equals(text(loop.getCompletionCondition()).replaceAll("\\s+", ""));
    }

    /** 仅或签分发使用批次确定胜出待办，其他来源保持原有快照读取规则。 */
    public HistoricTaskInstance getOrSignDispatchSource(TaskInfo consumer, String sourceNodeKey, BpmnModel model) {
        if (!clothing(consumer.getProcessDefinitionId())) return null;
        if (!(BpmnModelUtils.getFlowElementById(model, sourceNodeKey) instanceof UserTask source)
                || !isOrReview(source) || !hasComponent(source.getFormKey(), ASSIGNMENT)
                || !hasManagedDispatchTarget(source)) return null;
        String instanceId = consumer.getProcessInstanceId();
        require(taskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId())
                .processInstanceId(instanceId).taskDefinitionKey(sourceNodeKey).count() == 0,
                "本轮分发尚未完成，不能读取旧分发成果");
        List<BpmStyleAssignmentBatchDO> matches = batchMapper.latestPerNode(instanceId, false).stream()
                .filter(batch -> sourceNodeKey.equals(sourceNodeKey(batch))).toList();
        require(matches.size() == 1, "找不到唯一的本轮分发批次，请刷新页面");
        BpmStyleAssignmentBatchDO batch = matches.get(0);
        require(Set.of("ACTIVE", "COMPLETED").contains(text(batch.getStatus())), "本轮分发成果已失效，请重新分发");
        if (Objects.equals(batch.getTargetNodeKey(), consumer.getTaskDefinitionKey())) {
            require(batch.getTaskIdsJson() != null && batch.getTaskIdsJson().containsValue(consumer.getId()),
                    "当前待办不属于本轮分发，不能读取其他轮次成果");
        }
        HistoricTaskInstance winner = historyService.createHistoricTaskInstanceQuery()
                .taskTenantId(FlowableUtils.getTenantId()).taskId(batch.getSourceTaskId())
                .includeTaskLocalVariables().singleResult();
        require(winner != null && Objects.equals(instanceId, winner.getProcessInstanceId())
                        && sourceNodeKey.equals(winner.getTaskDefinitionKey())
                        && Objects.equals(source.getFormKey(), winner.getFormKey())
                        && winner.getEndTime() != null && winner.getTaskLocalVariables() != null
                        && Objects.equals(FlowableUtils.getTaskStatus(winner), BpmTaskStatusEnum.APPROVE.getStatus())
                        && (consumer.getCreateTime() == null || !winner.getEndTime().after(consumer.getCreateTime())),
                "本轮分发没有匹配的通过成果，不能使用其他人的草稿或旧轮次");
        return winner;
    }

    private static void validateInheritedReviewLoop(UserTask node) {
        MultiInstanceLoopCharacteristics loop = node.getLoopCharacteristics();
        String name = node.getName() == null ? node.getId() : node.getName();
        require(loop == null || !loop.isSequential(), "审核节点【" + name
                + "】沿用款式处理人仅支持单人审核、并行全员会签或或签，不支持顺序多实例");
        require(isOrReview(node) || isAllCompleted(loop), "审核节点【" + name
                + "】沿用款式处理人仅支持全员完成或或签一人通过，不支持比例提前完成条件");
    }

    private static boolean isAllCompleted(MultiInstanceLoopCharacteristics loop) {
        if (loop == null) return true;
        String condition = text(loop.getCompletionCondition()).replaceAll("\\s+", "");
        return condition.isBlank() || Set.of("${nrOfCompletedInstances>=nrOfInstances}",
                "${nrOfCompletedInstances==nrOfInstances}", "${nrOfCompletedInstances/nrOfInstances>=1}",
                "${nrOfCompletedInstances/nrOfInstances>=1.0}").contains(condition);
    }

    private static void validateAllCompleted(MultiInstanceLoopCharacteristics loop) {
        require(isAllCompleted(loop),
                "沿用款式分配的节点必须全员完成（会签100%），不能配置或签或提前完成条件");
    }

    /** 在 dispatch complete 后绑定真实待办；缺人、多待办、自动跳过都使整次分发回滚。 */
    public void afterComplete(Task completed) {
        if (!clothing(completed.getProcessDefinitionId())) return;
        BpmStyleAssignmentBatchDO batch = batchMapper.findBySourceTask(completed.getProcessInstanceId(), completed.getId(), true);
        if (batch == null || !"ACTIVE".equals(batch.getStatus()) || !completed.getId().equals(batch.getSourceTaskId())) return;
        bindBatchTasks(batch);
    }

    /** 退回创建新一轮执行待办后，同样校验真实待办与冻结的款式授权一致。 */
    public void afterReturn(BpmStyleAssignmentBatchDO batch) {
        if (batch != null) bindBatchTasks(batch);
    }

    private void bindBatchTasks(BpmStyleAssignmentBatchDO batch) {
        Map<String, String> ids = new LinkedHashMap<>();
        for (Task task : taskService.createTaskQuery().processInstanceId(batch.getProcessInstanceId())
                .taskDefinitionKey(batch.getTargetNodeKey()).list()) {
            require(task.getAssignee() != null && ids.put(task.getAssignee(), task.getId()) == null,
                    "每位处理人必须且只能生成一个执行待办");
        }
        Set<String> expected = batch.getAssigneesJson().values().stream().map(String::valueOf).collect(Collectors.toSet());
        require(expected.equals(ids.keySet()), "实际执行待办与分发人员不一致，请关闭自动审批并检查模型");
        batch.setTaskIdsJson(ids);
        batchMapper.updateById(batch);
    }

    private BpmStyleAssignmentBatchDO requireBatch(Task task, boolean lock) {
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), lock);
        require(batch != null && "ACTIVE".equals(batch.getStatus())
                && Objects.equals(batch.getTaskIdsJson().get(task.getAssignee()), task.getId()),
                "分发批次已失效或当前待办不属于此处理人，请退回分发节点重新分发");
        require(Objects.equals(String.valueOf(batch.getTargetFormVersionId()), task.getFormKey()), "待办表单版本与分发批次不一致");
        return batch;
    }

    /** 只返回当前表单字段，并用冻结素材覆盖所有输入槽位，禁止过程变量泄露其他款式。 */
    public void scopeForm(Task task, BpmFormVersionDO form, Map<String, Object> variables, Map<String, Object> slots) {
        if (!isScoped(task)) {
            decoratePageProduction(task, form, slots, null);
            return;
        }
        BpmStyleAssignmentBatchDO batch = requireBatch(task, false);
        scopeForm(task, form, variables, slots, batch, false);
    }

    public void scopeHistoricForm(HistoricTaskInstance task, BpmFormVersionDO form,
            Map<String, Object> variables, Map<String, Object> slots) {
        BpmStyleAssignmentBatchDO batch = historicBatch(task);
        if (batch != null) scopeForm(task, form, variables, slots, batch, true);
    }

    private void scopeForm(TaskInfo task, BpmFormVersionDO form, Map<String, Object> variables,
            Map<String, Object> slots, BpmStyleAssignmentBatchDO batch, boolean historical) {
        Set<String> dataFields = BpmFormSchemaUtils.extractDataFields(form.getFields());
        variables.keySet().removeIf(key -> !dataFields.contains(key));
        // 全局同名组件可能来自其他办理人或旧批次，不作为本待办的成果默认值。
        if (!historical) {
            variables.remove(batch.getResultField());
            boolean retouch = hasComponent(String.valueOf(batch.getTargetFormVersionId()), RETOUCH);
            if (retouch || hasComponent(String.valueOf(batch.getTargetFormVersionId()), GENERATOR)) {
                Map<String, Object> initial = reworkValue(task, batch, retouch);
                if (!initial.isEmpty()) variables.put(batch.getResultField(), initial);
            }
        }
        // 槽位可能已物化成来源组件，不能仅靠 FormInputSlot 类型排除。
        variables.keySet().removeAll(slots.keySet());
        // 视频脚本单独映射时也必须按本人款式过滤；不向执行人下发无款式归属的复杂值。
        Map<String, Object> videoSlots = hasComponent(String.valueOf(batch.getTargetFormVersionId()), VIDEO)
                ? maskVariables(slots, ownStyles(batch, task).stream().map(row -> text(row.get("id"))).collect(Collectors.toSet()))
                : Map.of();
        slots.clear();
        slots.putAll(videoSlots);
        slots.put(batch.getMaterialField(), Map.of("schemaVersion", 1, "styles", ownStyles(batch, task)));
        variables.putAll(slots);
        // 只修改本次响应，不改发布快照；仅本人待办的冻结款式参与分组。
        List<String> fields = new ArrayList<>();
        for (String field : form.getFields()) {
            Object root = JsonUtils.parseObject(field, Object.class);
            walk(root, rule -> {
                if (GENERATOR.equalsIgnoreCase(text(rule.get("type")))) {
                    Map<String, Object> props = new LinkedHashMap<>(object(rule.get("props")));
                    props.put("allowAddStyle", false);
                    props.put("assignmentScoped", true);
                    props.put("reworkSourceTaskId", historical ? "" : text(batch.getReworkSourceTaskId()));
                    rule.put("props", props);
                }
            });
            fields.add(JsonUtils.toJsonString(root));
        }
        form.setFields(fields);
        decoratePageProduction(task, form, slots, batch.getResultField());
    }

    /** 旧成果只作为本人本轮的可编辑初始值，绝不写入新批次 resultsJson。 */
    private Map<String, Object> reworkValue(TaskInfo task, BpmStyleAssignmentBatchDO batch, boolean retouch) {
        if (text(batch.getReworkSourceTaskId()).isBlank() || batch.getId() == null) return Map.of();
        BpmStyleAssignmentBatchDO previous = batchMapper.previousRound(batch);
        if (previous == null || !"INVALID".equals(previous.getStatus())
                || !Objects.equals(previous.getTargetFormVersionId(), batch.getTargetFormVersionId())
                || !Objects.equals(previous.getResultField(), batch.getResultField())
                || previous.getTaskIdsJson() == null || previous.getResultsJson() == null
                || previous.getAssigneesJson() == null) return Map.of();
        String previousTaskId = previous.getTaskIdsJson().get(task.getAssignee());
        if (previousTaskId == null) return Map.of();
        Map<String, Map<String, Object>> sources = ownStyles(batch, task).stream()
                .collect(Collectors.toMap(style -> text(style.get("id")), style -> style));
        List<Map<String, Object>> restored = new ArrayList<>();
        for (Map<String, Object> old : resultRows(previous.getResultsJson().get(previousTaskId), retouch)) {
            String sourceId = text(old.get(retouch ? "styleId" : "sourceStyleId"));
            if (!sources.containsKey(sourceId) || !Objects.equals(task.getAssignee(),
                    String.valueOf(previous.getAssigneesJson().get(sourceId)))) continue;
            Map<String, Object> style;
            if (retouch) {
                style = new LinkedHashMap<>();
                style.put("styleId", sourceId);
                style.put("styleName", sources.get(sourceId).get("styleName"));
                if (sources.get(sourceId).get("mainStyleNo") instanceof String main && !main.isBlank()) {
                    style.put("mainStyleNo", main);
                }
                style.put("retouchedImages", new ArrayList<>(list(old.get("retouchedImages"))));
            } else {
                style = JsonUtils.parseObject(JsonUtils.toJsonString(old),
                        new TypeReference<Map<String, Object>>() {});
                style.put("status", "READY");
                restoreGenerationSource(style, sources.get(sourceId));
            }
            restored.add(style);
        }
        return restored.isEmpty() ? Map.of() : Map.of("schemaVersion", 1, retouch ? "items" : "styles", restored);
    }

    /** 节点身份取实际部署模型，绝不使用客户端标志或表单标题启用聚合。 */
    private void decoratePageProduction(TaskInfo task, BpmFormVersionDO form, Map<String, Object> slots,
                                        String resultField) {
        if (task == null || !clothing(task.getProcessDefinitionId())) return;
        BpmnModel model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        FlowElement node = model == null ? null : BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey());
        boolean page = node instanceof UserTask && ("page_make".equals(node.getId()) || "页面制作".equals(node.getName()));
        Set<String> businessStyles = new LinkedHashSet<>();
        if (page) businessStyleProviders.forEach(provider -> businessStyles.addAll(provider.styleNumbers(task.getProcessInstanceId())));
        List<String> fields = new ArrayList<>();
        for (String field : form.getFields()) {
            Object root = JsonUtils.parseObject(field, Object.class);
            walk(root, rule -> {
                if (!RETOUCH.equalsIgnoreCase(text(rule.get("type")))) return;
                Map<String, Object> props = new LinkedHashMap<>(object(rule.get("props")));
                props.remove("pageProductionGroups");
                props.put("pageProduction", page);
                if (page) {
                    rule.put("title", "页面制作成果");
                    // 已分发时仅装饰本人结果字段；无批次也只接受服务端已解析来源，不回退全局变量。
                    if (resultField == null || resultField.equals(text(rule.get("field")))) {
                        Object source = slots.get(text(props.get("styleSourceField")));
                        Object rows = object(source).get("items");
                        List<Map<String, Object>> sources = rows instanceof List<?>
                                ? list(rows).stream().map(BpmStyleAssignmentService::object).toList() : styles(source);
                        Map<String, String> groups = new LinkedHashMap<>();
                        for (Map<String, Object> style : sources) {
                            String id = text(style.get("styleId") != null ? style.get("styleId") : style.get("id")).trim();
                            String main = pageMainStyleNo(style, businessStyles);
                            if (!id.isEmpty() && !main.isEmpty()) groups.put(id, main);
                        }
                        props.put("pageProductionGroups", groups);
                    }
                }
                rule.put("props", props);
            });
            fields.add(JsonUtils.toJsonString(root));
        }
        form.setFields(fields);
    }

    /** 只有业务关联款号的精确名称或明确主拍标记才补全旧数据；无匹配绝不整任务兜底。 */
    static String pageMainStyleNo(Map<String, Object> style, Set<String> businessStyles) {
        String explicit = style.get("mainStyleNo") instanceof String value ? value.trim() : "";
        if (!explicit.isEmpty()) return explicit;
        String name = text(style.get("styleName")).trim();
        List<String> matches = businessStyles.stream().filter(Objects::nonNull).map(String::trim)
                .filter(code -> !code.isEmpty() && (name.equals(code) || name.matches("^"
                        + java.util.regex.Pattern.quote(code)
                        + "[\\p{IsHan}]*主拍（主）(?:[+＋][^+＋\\r\\n（）]+搭配)*$")))
                .distinct().toList();
        if (matches.size() == 1) return matches.get(0);
        return matches.isEmpty() ? pageMainStyleNo(style) : "";
    }

        /**
         * 独立主款字段优先。现有页面制作冻结记录只保留 ID、名称、成果图，名称来自手填而非构造器。
         * 兼容截图的三字母五数字编码 + 中文描述 + 主拍（主）格式；不把普通 styleNo/source 猜作主款。
         * 中文开头款号、其他编码格式、多主标记均不推断，未知方案继续按 ID 隔离。
         */
    static String pageMainStyleNo(Map<String, Object> style) {
        String explicit = style.get("mainStyleNo") instanceof String value ? value.trim() : "";
        if (!explicit.isEmpty()) return explicit;
        String name = text(style.get("styleName")).trim();
        // 不接受第二个主标记，也不把搭配段中的主款误认为首段主款。
        var photographed = java.util.regex.Pattern.compile(
            "^([A-Z]{3}[0-9]{5})[\\p{IsHan}]*主拍（主）(?:[+＋][^+＋\\r\\n（）]+搭配)*$")
            .matcher(name);
        if (photographed.matches()) return photographed.group(1);
        var matcher = java.util.regex.Pattern.compile("^([A-Za-z0-9_-]+)主款(?:[+＋][^\\r\\n]+)?$")
            .matcher(name);
        return matcher.matches() ? matcher.group(1) : "";
    }

    public void scopeProcessVariables(Task task, Map<String, Object> variables) {
        if (isScoped(task)) {
            // 成果只进 task-local 和独立批次，不写共享流程字段，避免并发覆盖。
            BpmStyleAssignmentBatchDO batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), false);
            variables.remove(batch.getResultField());
            variables.remove(batch.getMaterialField());
        }
    }

    /** 非 null 表示该节点已接入分发，未全员完成时也不能回退为“最后一人的快照”。 */
    public Map<String, Object> aggregate(String instanceId, String nodeKey) {
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(instanceId, nodeKey, false);
        if (batch == null) return null;
        if (!"COMPLETED".equals(batch.getStatus())) return Collections.emptyMap();
        return aggregateResults(batch);
    }

    /** Historical viewing uses the batch containing the original task, including archived rework rounds. */
    public Map<String, Object> aggregateHistoric(HistoricTaskInstance source,
            List<HistoricTaskInstance> history, Date completedBefore) {
        BpmStyleAssignmentBatchDO batch = historicBatch(source);
        if (batch == null) return null;
        Set<String> completed = history.stream().filter(item -> item.getEndTime() != null
                        && !item.getEndTime().after(completedBefore)
                        && Objects.equals(source.getProcessInstanceId(), item.getProcessInstanceId())
                        && Objects.equals(BpmTaskStatusEnum.APPROVE.getStatus(), FlowableUtils.getTaskStatus(item)))
                .map(HistoricTaskInstance::getId).collect(Collectors.toSet());
        if (!completed.containsAll(batch.getTaskIdsJson().values()) || batch.getResultsJson() == null) {
            return Collections.emptyMap();
        }
        return aggregateResults(batch);
    }

    public record RetouchSourceSnapshot(List<Map<String, Object>> styles, Date startedAt) { }

    /** 调用方先校验审核字段可见性；按该槽位的真实来源批次及可见款式读取原图，历史不追最新批次。 */
    public RetouchSourceSnapshot retouchReviewSource(TaskInfo consumer, String field, Set<String> styleIds,
                                                     BpmnModel model) {
        if (styleIds.isEmpty() || consumer.getCreateTime() == null || model == null) return null;
        FlowElement element = BpmnModelUtils.getFlowElementById(model, consumer.getTaskDefinitionKey());
        if (!(element instanceof UserTask node)) return null;
        BpmFormInputBinding binding = inputBinding(node, field);
        if (binding == null || text(binding.getSourceNodeKey()).isBlank()) return null;
        List<HistoricTaskInstance> history = historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(consumer.getProcessInstanceId()).includeTaskLocalVariables().finished().list();
        List<HistoricTaskInstance> completed = history.stream()
                .filter(task -> Objects.equals(consumer.getProcessInstanceId(), task.getProcessInstanceId())
                        && task.getEndTime() != null && !task.getEndTime().after(consumer.getCreateTime())
                        && Objects.equals(BpmTaskStatusEnum.APPROVE.getStatus(), FlowableUtils.getTaskStatus(task)))
                .toList();
        HistoricTaskInstance source = completed.stream()
                .filter(task -> binding.getSourceNodeKey().equals(task.getTaskDefinitionKey()))
                .max(Comparator.comparing(HistoricTaskInstance::getEndTime)).orElse(null);
        if (source == null || binding.getSourceFormVersionId() != null
                && !Objects.equals(String.valueOf(binding.getSourceFormVersionId()), source.getFormKey())) return null;
        BpmStyleAssignmentBatchDO batch = historicBatch(source);
        if (batch == null || !Objects.equals(batch.getResultField(), binding.getSourceField())
                || !Objects.equals(String.valueOf(batch.getTargetFormVersionId()), source.getFormKey())) return null;
        BpmFormVersionDO form = formService.getFormVersion(batch.getTargetFormVersionId());
        Map<String, Object> rule = form == null ? null : BpmFormSchemaUtils.extractFieldRules(form.getFields()).get(batch.getResultField());
        if (rule == null || !RETOUCH.equalsIgnoreCase(text(rule.get("type")))
                || Boolean.TRUE.equals(object(rule.get("props")).get("pageProduction"))) return null;
        Set<String> completedIds = completed.stream().map(HistoricTaskInstance::getId).collect(Collectors.toSet());
        if (!completedIds.containsAll(batch.getTaskIdsJson().values())) return null;
        Date startedAt = completed.stream().filter(task -> batch.getTaskIdsJson().containsValue(task.getId()))
                .map(HistoricTaskInstance::getCreateTime).filter(Objects::nonNull).min(Date::compareTo).orElse(null);
        return new RetouchSourceSnapshot(batch.getStylesJson().stream()
                .filter(style -> styleIds.contains(text(style.get("id")))).toList(), startedAt);
    }

    private BpmStyleAssignmentBatchDO historicBatch(TaskInfo task) {
        if (!clothing(task.getProcessDefinitionId())) return null;
        return batchMapper.selectList(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
                .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, task.getProcessInstanceId())
                .eq(BpmStyleAssignmentBatchDO::getTargetNodeKey, task.getTaskDefinitionKey())
                .orderByDesc(BpmStyleAssignmentBatchDO::getId)).stream()
                .filter(item -> item.getTaskIdsJson() != null && item.getTaskIdsJson().containsValue(task.getId()))
                .findFirst().orElse(null);
    }

    private Map<String, Object> aggregateResults(BpmStyleAssignmentBatchDO batch) {
        boolean retouch = RETOUCH.equalsIgnoreCase(text(resultRule(
                formService.getFormVersion(batch.getTargetFormVersionId())).get("type")));
        Map<String, Map<String, Object>> bySource = new HashMap<>();
        batch.getResultsJson().values().forEach(value -> resultRows(value, retouch).forEach(style ->
                bySource.put(text(style.get(retouch ? "styleId" : "sourceStyleId")), style)));
        List<Map<String, Object>> merged = batch.getStylesJson().stream().map(style -> bySource.get(text(style.get("id"))))
                .filter(Objects::nonNull).toList();
        require(merged.size() == batch.getStylesJson().size(), "全员成果不完整，不能进入审核");
        return Map.of(batch.getResultField(), Map.of("schemaVersion", 1, retouch ? "items" : "styles", merged));
    }

    /** 禁止局部转办/委派/加签改变已冻结授权；需改派时仍退回分发。 */
    public void checkReassignment(Task task) {
        require(!isScoped(task), "按款式分发的待办不支持转办、委派或加签，请退回分发节点重新分发");
    }

    /** 业务锁之后锁本轮批次；只迁移唯一处理人，成果和任务身份均不变。 */
    public void transferWholeTask(Task task, Long targetUserId) {
        if (!clothing(task.getProcessDefinitionId())) return;
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), true);
        if (batch == null) return;
        validateWholeTaskTransfer(batch, task.getId(), task.getAssignee());
        Map<String, Long> assignees = new LinkedHashMap<>();
        batch.getAssigneesJson().keySet().forEach(style -> assignees.put(style, targetUserId));
        batch.setAssigneesJson(assignees);
        batch.setTaskIdsJson(new LinkedHashMap<>(Map.of(String.valueOf(targetUserId), task.getId())));
        batchMapper.updateById(batch);
    }

    /** 已持有业务行锁的写入口，统一先锁本实例批次再触碰引擎任务。 */
    public void lockBatches(Task task) {
        if (clothing(task.getProcessDefinitionId())) batchMapper.latestPerNode(task.getProcessInstanceId(), true);
    }

    static void validateWholeTaskTransfer(BpmStyleAssignmentBatchDO batch, String taskId, String assignee) {
        require("ACTIVE".equals(batch.getStatus()) && batch.getStylesJson() != null
                && !batch.getStylesJson().isEmpty() && batch.getAssigneesJson() != null
                && batch.getTaskIdsJson() != null && batch.getResultsJson() != null,
                "当前分发批次不完整或已失效，不能整任务转办");
        Set<String> styles = batch.getStylesJson().stream().map(style -> text(style.get("id"))).collect(Collectors.toSet());
        require(!styles.contains("") && styles.size() == batch.getStylesJson().size()
                && styles.equals(batch.getAssigneesJson().keySet())
                && batch.getAssigneesJson().values().stream().allMatch(id -> Objects.equals(String.valueOf(id), assignee))
                && batch.getTaskIdsJson().equals(Map.of(assignee, taskId))
                && batch.getResultsJson().keySet().stream().allMatch(taskId::equals),
                "仅支持全部款式属于当前唯一处理人的整任务转办，多人或矛盾批次请退回重新分发");
    }

    public void beforeReturn(Task task, String targetNodeKey) {
        beforeReturn(task, targetNodeKey, null);
    }

    public void validateReturnTarget(Task task, String targetNodeKey) {
        if (!clothing(task.getProcessDefinitionId())) return;
        validateReturnTarget(task, targetNodeKey, batchMapper.latestPerNode(task.getProcessInstanceId(), false),
                repositoryService.getBpmnModel(task.getProcessDefinitionId()));
    }

    /** 仅放开紧邻的上一执行节点；跨阶段返工仍须回到分发，不复用失效或未完成批次。 */
    private BpmStyleAssignmentBatchDO validateReturnTarget(Task task, String targetNodeKey,
                                                          List<BpmStyleAssignmentBatchDO> batches, BpmnModel model) {
        BpmStyleAssignmentBatchDO own = batches.stream()
                .filter(batch -> batch.getTargetNodeKey().equals(task.getTaskDefinitionKey())).findFirst().orElse(null);
        if (own != null) require(sourceNodeKey(own).equals(targetNodeKey), "并行款式任务须整体退回对应分发或来源审核节点");
        BpmStyleAssignmentBatchDO previous = batches.stream()
                .filter(batch -> batch.getTargetNodeKey().equals(targetNodeKey)).findFirst().orElse(null);
        if (previous == null) return null;
        FlowElement current = model == null ? null : BpmnModelUtils.getFlowElementById(model, task.getTaskDefinitionKey());
        FlowElement target = model == null ? null : BpmnModelUtils.getFlowElementById(model, targetNodeKey);
        require(own == null && current instanceof UserTask review && target instanceof UserTask
                        && review.getIncomingFlows().size() == 1
                        && targetNodeKey.equals(review.getIncomingFlows().get(0).getSourceRef())
                        && ((UserTask) target).getOutgoingFlows().size() == 1
                        && task.getTaskDefinitionKey().equals(((UserTask) target).getOutgoingFlows().get(0).getTargetRef()),
                "只能退回紧邻的上一款式执行节点，跨阶段请退回分发节点重新分发");
        require("COMPLETED".equals(previous.getStatus()), "上一执行节点的本轮批次未完整完成或已失效，请退回分发节点重新分发");
        UserTask targetTask = (UserTask) target;
        validateTarget(targetTask);
        require(Objects.equals(String.valueOf(previous.getTargetFormVersionId()), targetTask.getFormKey()),
                "上一执行节点表单版本与本轮分发不一致，请退回分发节点重新分发");
        require(previous.getStylesJson() != null && !previous.getStylesJson().isEmpty()
                        && previous.getAssigneesJson() != null && previous.getTaskIdsJson() != null
                        && previous.getResultsJson() != null
                        && previous.getStylesJson().stream().map(style -> text(style.get("id"))).collect(Collectors.toSet())
                            .equals(previous.getAssigneesJson().keySet())
                        && previous.getAssigneesJson().values().stream().allMatch(id -> id != null && id > 0)
                        && previous.getAssigneesJson().values().stream().map(String::valueOf).collect(Collectors.toSet())
                            .equals(previous.getTaskIdsJson().keySet())
                        && previous.getTaskIdsJson().size() == new HashSet<>(previous.getTaskIdsJson().values()).size()
                        && previous.getTaskIdsJson().values().stream().allMatch(id -> id != null && !id.isBlank())
                        && new HashSet<>(previous.getTaskIdsJson().values()).equals(previous.getResultsJson().keySet()),
                "上一执行节点的款式分配或成果不完整，请退回分发节点重新分发");
        require(taskService.createTaskQuery().processInstanceId(task.getProcessInstanceId())
                .taskDefinitionKey(targetNodeKey).count() == 0, "上一执行节点仍有待办，不能重复创建返工任务");
        return previous;
    }

    public BpmStyleAssignmentBatchDO beforeReturn(Task task, String targetNodeKey, BpmnModel model) {
        if (!clothing(task.getProcessDefinitionId())) return null;
        List<BpmStyleAssignmentBatchDO> batches = batchMapper.latestPerNode(task.getProcessInstanceId(), true);
        BpmStyleAssignmentBatchDO previous = validateReturnTarget(task, targetNodeKey, batches, model);
        Set<Long> users = previous == null ? Set.of() : new LinkedHashSet<>(previous.getAssigneesJson().values());
        if (previous != null) adminUserApi.validateUserList(users);
        for (BpmStyleAssignmentBatchDO batch : batches) {
            String sourceKey = sourceNodeKey(batch);
            boolean affected = batch == previous || sourceKey.equals(targetNodeKey) || (model != null
                    && BpmnModelUtils.isSequentialReachable(BpmnModelUtils.getFlowElementById(model, sourceKey),
                    BpmnModelUtils.getFlowElementById(model, targetNodeKey), null));
            if (affected) {
                batch.setStatus("INVALID");
                batchMapper.updateById(batch);
            }
        }
        if (previous == null) return null;
        // 素材与人员沿用原分发快照，来源仍指向真实分发待办，保证返工下载授权不变。
        // 不复制旧 taskIds/results，也不恢复旧批次；所有人必须在新一轮重新提交。
        BpmStyleAssignmentBatchDO next = new BpmStyleAssignmentBatchDO()
                .setProcessInstanceId(previous.getProcessInstanceId()).setSourceTaskId(previous.getSourceTaskId())
                .setReworkSourceTaskId(task.getId())
                .setTargetNodeKey(previous.getTargetNodeKey()).setTargetFormVersionId(previous.getTargetFormVersionId())
                .setMaterialField(previous.getMaterialField()).setResultField(previous.getResultField())
                .setStylesJson(JsonUtils.parseObject(JsonUtils.toJsonString(previous.getStylesJson()),
                        new TypeReference<List<Map<String, Object>>>() {}))
                .setAssigneesJson(new LinkedHashMap<>(previous.getAssigneesJson()))
                .setTaskIdsJson(new LinkedHashMap<>()).setResultsJson(new LinkedHashMap<>()).setStatus("ACTIVE");
        batchMapper.insert(next);
        Map<String, List<Long>> selected = FlowableUtils.getApproveUserSelectAssignees(runtimeService.getVariables(task.getProcessInstanceId()));
        selected = selected == null ? new LinkedHashMap<>() : new LinkedHashMap<>(selected);
        selected.put(targetNodeKey, new ArrayList<>(users));
        runtimeService.setVariable(task.getProcessInstanceId(), PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES, selected);
        return next;
    }

    /** 动作入参中的输入槽位只能使用服务端素材；成果字段也按本待办的来源款式校验。 */
    public Map<String, Object> scopeAction(Task task, BpmFormVersionDO form, Map<String, Object> submitted) {
        if (!isScoped(task)) return submitted;
        BpmStyleAssignmentBatchDO batch = requireBatch(task, false);
        Map<String, Object> result = new HashMap<>(submitted == null ? Map.of() : submitted);
        result.keySet().retainAll(BpmFormSchemaUtils.extractDataFields(form.getFields()));
        if (result.containsKey(batch.getResultField())) {
            validateSubmission(batch, task, object(result.get(batch.getResultField())), resultRule(form), false);
        }
        result.put(batch.getMaterialField(), Map.of("schemaVersion", 1, "styles", ownStyles(batch, task)));
        return result;
    }

    private static List<Map<String, Object>> ownStyles(BpmStyleAssignmentBatchDO batch, TaskInfo task) {
        return batch.getStylesJson().stream().filter(style -> Objects.equals(
                String.valueOf(batch.getAssigneesJson().get(text(style.get("id")))), task.getAssignee())).toList();
    }

    static Map<String, Long> resolveAssignees(List<Map<String, Object>> styles, Map<String, Object> value) {
        require(!styles.isEmpty(), "没有可分发的款式");
        Set<String> sourceIds = new LinkedHashSet<>();
        for (Map<String, Object> style : styles) {
            String id = text(style.get("id"));
            require(!id.isBlank() && sourceIds.add(id), "来源款式ID不能为空或重复");
        }
        String mode = text(value.get("mode"));
        require(Set.of("UNIFIED", "BY_STYLE").contains(mode), "分配方式不合法");
        require(value.get("assignments") instanceof List<?>, "缺少款式分配明细");
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object entry : (List<?>) value.get("assignments")) {
            Map<String, Object> item = object(entry);
            String id = text(item.get("itemId"));
            require(sourceIds.contains(id) && !result.containsKey(id), "分配明细包含重复或不属于来源的款式");
            result.put(id, userId("UNIFIED".equals(mode) ? value.get("unifiedAssigneeId") : item.get("assigneeId")));
        }
        require(result.keySet().equals(sourceIds), "每个来源款式必须且只能分配一次");
        return result;
    }

    private static Map<String, Object> resultRule(BpmFormVersionDO form) {
        List<Map<String, Object>> found = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(field ->
                walk(JsonUtils.parseObject(field, Object.class), rule -> {
                    if (GENERATOR.equalsIgnoreCase(text(rule.get("type")))
                            || RETOUCH.equalsIgnoreCase(text(rule.get("type")))
                            || VIDEO.equalsIgnoreCase(text(rule.get("type")))) found.add(rule);
                }));
        require(found.size() == 1 && !text(found.get(0).get("field")).isBlank(),
                "按款式执行表单须配置一个生图工作台、视频工作台或成果提交组件，不能混用");
        return found.get(0);
    }

    private static List<Map<String, Object>> resultRows(Object value, boolean retouch) {
        return retouch ? list(object(value).get("items")).stream().map(BpmStyleAssignmentService::object).toList()
                : styles(value);
    }

    private static void validateSubmission(BpmStyleAssignmentBatchDO batch, Task task, Map<String, Object> value,
                                           Map<String, Object> rule, boolean complete) {
        if (RETOUCH.equalsIgnoreCase(text(rule.get("type")))) validateRetouchResult(batch, task, value, rule, complete);
        else if (VIDEO.equalsIgnoreCase(text(rule.get("type")))) validateVideoResult(batch, task, value, rule, complete);
        else validateResult(batch, task, value, rule, complete);
    }

    /** 视频使用独立结果协议。最终地址由候选 ID 重建，款式及原始素材以分发冻结快照为准。 */
    static void validateVideoResult(BpmStyleAssignmentBatchDO batch, Task task, Map<String, Object> value,
                                    Map<String, Object> rule, boolean complete) {
        require(value.get("styles") instanceof List<?>, "缺少视频成果款式明细");
        require(!Boolean.TRUE.equals(value.get("_uploading")) && text(value.get("_validationError")).isBlank(),
                "视频上传、生成提交或素材校验尚未完成");
        Map<String, Map<String, Object>> sources = ownStyles(batch, task).stream()
                .collect(Collectors.toMap(row -> text(row.get("id")), row -> row));
        Map<String, Object> props = object(rule.get("props"));
        int max = props.get("finalVideoMax") instanceof Number n ? Math.max(1, n.intValue()) : 1;
        int resultLimit = props.get("resultLimit") instanceof Number n ? Math.max(1, n.intValue()) : 20;
        Set<String> received = new HashSet<>();
        for (Map<String, Object> style : styles(value)) {
            String id = text(style.get("sourceStyleId"));
            require(sources.containsKey(id) && received.add(id) && id.equals(text(style.get("id")))
                    && "UPSTREAM".equals(style.get("sourceType")), "不能提交未分配给自己、重复或伪造来源的视频款式");
            Map<String, Object> source = sources.get(id);
            style.put("styleName", source.get("styleName"));
            Map<String, Object> sourceMaterials = source.get("materials") instanceof Map<?, ?>
                    ? object(source.get("materials")) : source;
            Map<String, Object> materials = new LinkedHashMap<>();
            for (String field : List.of("aiPlanImages", "modelImages", "clothingImages", "backgroundImages",
                    "propImages", "mainReferenceImages", "otherReferenceImages", "stillLifeImages", "shootingImages", "retouchedImages")) {
                if (sourceMaterials.containsKey(field)) materials.put(field, sourceMaterials.get(field));
            }
            style.put("materials", materials);
            style.put("upstreamResultImages", "CONFIRMED".equals(source.get("status"))
                    ? list(source.get("selectedImageUrls")) : List.of());
            require(style.get("results") instanceof List<?> && style.get("finalResultIds") instanceof List<?>, "视频成果格式错误");
            List<?> results = list(style.get("results"));
            require(results.size() <= resultLimit, "候选视频数量超出表单限制");
            Map<String, String> videos = new LinkedHashMap<>();
            for (Object raw : results) {
                Map<String, Object> result = object(raw);
                String key = text(result.get("id"));
                String url = text(result.get("url"));
                require(!key.isBlank() && "video".equals(result.get("type")) && validVideoUrl(url)
                        && Set.of("UPLOAD", "GENERATED").contains(text(result.get("source")))
                        && videos.putIfAbsent(key, url) == null, "候选视频 ID、类型或地址不合法");
            }
            List<?> selected = list(style.get("finalResultIds"));
            require(selected.size() <= max && new HashSet<>(selected).size() == selected.size()
                    && selected.stream().allMatch(key -> videos.containsKey(text(key))), "最终视频必须来自本款候选成果，且数量不可超限或重复");
            if (complete) {
                require(!selected.isEmpty() && "SUBMITTED".equals(style.get("status")), "请逐款确认最终视频成果后再完成待办");
                require(!Set.of("RUNNING", "SUBMIT_UNKNOWN").contains(text(object(style.get("job")).get("status"))), "视频仍在生成或提交状态待核对");
            }
            style.put("finalVideoUrls", selected.stream().map(key -> videos.get(text(key))).toList());
        }
        require(received.equals(sources.keySet()), "必须提交分配给自己的全部视频款式，不能删除或遗漏");
    }

    private static boolean validVideoUrl(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return Set.of("https", "http").contains(Objects.toString(uri.getScheme(), "")) && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static void validateRetouchResult(BpmStyleAssignmentBatchDO batch, Task task, Map<String, Object> value,
                                     Map<String, Object> rule, boolean complete) {
        require(value.get("items") instanceof List<?>, "缺少修图成果款式明细");
        require(!Boolean.TRUE.equals(value.get("_uploading")), "图片上传尚未完成");
        Map<String, Map<String, Object>> sources = ownStyles(batch, task).stream()
                .collect(Collectors.toMap(row -> text(row.get("id")), row -> row));
        Set<String> received = new HashSet<>();
        List<Map<String, Object>> sanitized = new ArrayList<>();
        Object configuredLimit = object(rule.get("props")).get("imageLimit");
        int limit = configuredLimit instanceof Number n ? Math.max(1, n.intValue()) : 10;
        for (Map<String, Object> item : resultRows(value, true)) {
            String id = text(item.get("styleId"));
            require(sources.containsKey(id) && received.add(id), "不能提交未分配给自己或重复的款式");
            require(item.get("retouchedImages") instanceof List<?>, "修图图片格式错误");
            List<?> images = list(item.get("retouchedImages"));
            require(images.size() <= limit && (!complete || !images.isEmpty()), "每款请上传 1 至 " + limit + " 张已修图片");
            require(new HashSet<>(images).size() == images.size(), "已修图片不能重复");
            for (Object image : images) {
                require(image instanceof String && (text(image).startsWith("https://") || text(image).startsWith("http://")),
                        "修图成果图片地址不合法");
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("styleId", id);
            row.put("styleName", sources.get(id).get("styleName"));
            if (sources.get(id).get("mainStyleNo") instanceof String main && !main.isBlank()) {
                row.put("mainStyleNo", main);
            }
            row.put("retouchedImages", new ArrayList<>(images));
            sanitized.add(row);
        }
        require(received.equals(sources.keySet()), "必须提交分配给自己的全部款式，不能删除或遗漏");
        value.clear();
        value.put("schemaVersion", 1);
        value.put("items", sanitized);
    }

    private static BpmFormInputBinding inputBinding(UserTask node, String field) {
        String json = node.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        if (json == null || json.isBlank()) return null;
        List<BpmFormInputBinding> bindings = JsonUtils.parseArray(json, BpmFormInputBinding.class);
        return bindings == null ? null : bindings.stream().filter(binding -> field.equals(binding.getTargetField())
                && BpmFormInputBinding.SOURCE_NODE_COMPONENT.equals(Objects.toString(binding.getSourceType(),
                BpmFormInputBinding.SOURCE_NODE_COMPONENT))).findFirst().orElse(null);
    }

    private BpmFormInputBinding reviewSourceBinding(UserTask dispatch, String field, BpmnModel model) {
        BpmFormInputBinding binding = inputBinding(dispatch, field);
        if (binding == null || !(BpmnModelUtils.getFlowElementById(model, binding.getSourceNodeKey()) instanceof UserTask review)
                || review.getFormKey() == null || !review.getFormKey().matches("[0-9]+")
                || !Objects.equals(review.getFormKey(), String.valueOf(binding.getSourceFormVersionId()))) return null;
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(review.getFormKey()));
        if (form == null) return null;
        Map<String, Object> rule = BpmFormSchemaUtils.extractFieldRules(form.getFields()).get(binding.getSourceField());
        return rule != null && "ClothingAiImageReview".equalsIgnoreCase(text(rule.get("type"))) ? binding : null;
    }

        /** 历史下载只认消费任务所属批次，不能选择最新批次或回退到原始分配配置。 */
        public HistoricTaskInstance historicDispatchDownloadSource(HistoricTaskInstance task,
                                       String nodeKey, BpmnModel model) {
        if (!(BpmnModelUtils.getFlowElementById(model, nodeKey) instanceof UserTask node)
            || !hasComponent(node.getFormKey(), ASSIGNMENT)) return null;
        BpmStyleAssignmentBatchDO batch = requireHistoricDownloadBatch(task);
        HistoricTaskInstance source = historyService.createHistoricTaskInstanceQuery()
            .taskTenantId(FlowableUtils.getTenantId()).taskId(batch.getSourceTaskId())
            .includeTaskLocalVariables().singleResult();
        require(source != null && Objects.equals(task.getProcessInstanceId(), source.getProcessInstanceId())
            && Objects.equals(task.getProcessDefinitionId(), source.getProcessDefinitionId())
            && Objects.equals(nodeKey, source.getTaskDefinitionKey())
            && Objects.equals(node.getFormKey(), source.getFormKey())
            && source.getEndTime() != null && task.getCreateTime() != null
            && !source.getEndTime().after(task.getCreateTime())
            && Objects.equals(BpmTaskStatusEnum.APPROVE.getStatus(), FlowableUtils.getTaskStatus(source)),
            "历史消费任务没有匹配的本轮通过分发来源");
        validateDispatchLoop(node.getLoopCharacteristics());
        return source;
        }

        private BpmStyleAssignmentBatchDO requireHistoricDownloadBatch(HistoricTaskInstance task) {
        require(task.getEndTime() != null && Objects.equals(text(task.getTenantId()), FlowableUtils.getTenantId()),
            "历史消费任务尚未完成或租户不匹配");
        List<BpmStyleAssignmentBatchDO> matches = batchMapper.selectList(new LambdaQueryWrapperX<BpmStyleAssignmentBatchDO>()
            .eq(BpmStyleAssignmentBatchDO::getProcessInstanceId, task.getProcessInstanceId())
            .eq(BpmStyleAssignmentBatchDO::getTargetNodeKey, task.getTaskDefinitionKey())).stream()
            .filter(batch -> batch.getTaskIdsJson() != null && batch.getTaskIdsJson().containsValue(task.getId()))
            .toList();
        require(matches.size() == 1, "找不到唯一的历史消费任务分发批次，不能读取原始分配配置");
        BpmStyleAssignmentBatchDO batch = matches.get(0);
        require(Objects.equals(task.getProcessInstanceId(), batch.getProcessInstanceId())
            && Objects.equals(task.getTaskDefinitionKey(), batch.getTargetNodeKey())
                && Objects.equals(batch.getTenantId() == null ? "" : String.valueOf(batch.getTenantId()), text(task.getTenantId()))
            && Objects.equals(task.getId(), batch.getTaskIdsJson().get(task.getAssignee()))
            && Objects.equals(task.getFormKey(), String.valueOf(batch.getTargetFormVersionId()))
            && Set.of("ACTIVE", "COMPLETED").contains(text(batch.getStatus())),
            "历史分发批次已失效或消费任务、节点、表单版本不匹配");
        if (!text(batch.getReworkSourceTaskId()).isBlank()) {
            HistoricTaskInstance rework = historyService.createHistoricTaskInstanceQuery()
                .taskTenantId(FlowableUtils.getTenantId()).taskId(batch.getReworkSourceTaskId()).singleResult();
            require(rework != null && Objects.equals(task.getProcessInstanceId(), rework.getProcessInstanceId())
                && Objects.equals(task.getProcessDefinitionId(), rework.getProcessDefinitionId())
                && rework.getEndTime() != null && task.getCreateTime() != null
                && !rework.getEndTime().after(task.getCreateTime()), "历史返工批次来源与消费轮次不匹配");
        }
        return batch;
        }

        public Map<String, Object> historicDispatchedDownloadResult(HistoricTaskInstance task, Long userId,
            BpmnModel model, String dispatchNodeKey, String assignmentField, String dispatchTaskId, boolean all) {
        HistoricTaskInstance source = historicDispatchDownloadSource(task, dispatchNodeKey, model);
        require(source != null && Objects.equals(source.getId(), dispatchTaskId), "历史下载不能使用其他轮次分发来源");
        return dispatchedDownloadResult(task, requireHistoricDownloadBatch(task), userId, model,
            dispatchNodeKey, assignmentField, dispatchTaskId, all);
        }

        /** 下载当前分发冻结的审核图片，按本阶段执行人的款式授权过滤。 */
    public Map<String, Object> dispatchedDownloadResult(Task task, Long userId, BpmnModel model,
                                                        String dispatchNodeKey, String assignmentField,
                                                        String dispatchTaskId, boolean all) {
        BpmStyleAssignmentBatchDO batch = requireBatch(task, false);
        return dispatchedDownloadResult(task, batch, userId, model, dispatchNodeKey, assignmentField, dispatchTaskId, all);
    }

    private Map<String, Object> dispatchedDownloadResult(TaskInfo task, BpmStyleAssignmentBatchDO batch,
            Long userId, BpmnModel model, String dispatchNodeKey, String assignmentField, String dispatchTaskId, boolean all) {
        // 不再限制下载人必须是当前待办处理人；管理员等未获分配人员按全部款式下载。
        require(Objects.equals(dispatchTaskId, batch.getSourceTaskId())
                && dispatchNodeKey.equals(sourceNodeKey(batch)), "下载来源必须是当前执行节点的本轮分发，不能使用其他阶段或旧批次");
        FlowElement element = BpmnModelUtils.getFlowElementById(model, dispatchNodeKey);
        require(element instanceof UserTask, "下载来源分发节点不存在");
        UserTask dispatch = (UserTask) element;
        validateDispatchLoop(dispatch.getLoopCharacteristics());
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(dispatch.getFormKey()));
        Map<String, Object> rule = singleRule(form, ASSIGNMENT);
        require(assignmentField.equals(text(rule.get("field"))), "下载来源必须指向本轮任务分配组件");
        String sourceField = text(object(rule.get("props")).get("styleSourceField"));
        BpmFormInputBinding binding = inputBinding(dispatch, sourceField);
        boolean submission = batch.getStylesJson().stream().anyMatch(row -> row.containsKey("retouchedImages"));
        if (submission) {
            require(binding != null && BpmApprovedStyleOutput.OUTPUT_FIELD.equals(binding.getSourceField()),
                    "分发图片必须来自显式输出的审核通过成果");
            // 重验审核及退回失效状态，下载内容仍使用本次分发时冻结的图片。
            approvedSubmissionSources(approvedOutputService.resolve(task, binding, model));
        } else {
            require(reviewSourceBinding(dispatch, sourceField, model) != null,
                    "分发下载仅支持审核通过的图片，不支持原始素材");
        }
        Set<String> assigned = all ? null : assignedStyleIds(batch, userId);
        Set<String> allowed = assigned == null || assigned.isEmpty() ? null : assigned;
        List<Map<String, Object>> rows = batch.getStylesJson().stream()
                .filter(row -> allowed == null || allowed.contains(text(row.get("id")))).toList();
        return Map.of("schemaVersion", 1, submission ? "items" : "styles", rows);
    }

    /** 保留款式稳定ID及审核图片；原始上传不能作为审核成果分发。 */
    static List<Map<String, Object>> approvedSubmissionSources(Object value) {
        Map<String, Object> source = object(value);
        require(!source.containsKey("styles") && source.get("items") instanceof List<?> items && !items.isEmpty(),
                "后续制作分发须使用审核通过的成果提交数据");
        require(!Boolean.TRUE.equals(source.get("_uploading")) && text(source.get("_validationError")).isBlank(),
                "审核成果尚未就绪");
        Set<String> ids = new HashSet<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object raw : list(source.get("items"))) {
            Map<String, Object> item = object(raw);
            String id = text(item.get("styleId")).trim();
            require(!id.isEmpty() && ids.add(id), "审核款式ID不能为空或重复");
            require(!text(item.get("styleName")).isBlank(), "审核款式名称不能为空");
            require(item.get("retouchedImages") instanceof List<?> images && !images.isEmpty(), "审核款式没有成果图片");
            List<?> images = list(item.get("retouchedImages"));
            require(new HashSet<>(images).size() == images.size(), "审核成果图片不能重复");
            for (Object image : images) require(image instanceof String url
                    && (url.startsWith("https://") || url.startsWith("http://")), "审核成果图片地址不合法");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("styleId", id);
            row.put("styleName", item.get("styleName"));
            if (item.get("mainStyleNo") instanceof String main && !main.isBlank()) row.put("mainStyleNo", main);
            row.put("retouchedImages", new ArrayList<>(images));
            result.add(row);
        }
        return result;
    }

    /** 修图下载必须使用本节点的分发批次，不能回退到生图人员；失效批次仍按已接管处理。 */
    public boolean isRetouchScoped(Task task) {
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), false);
        return batch != null && hasComponent(String.valueOf(batch.getTargetFormVersionId()), RETOUCH);
    }

    public Set<String> retouchDownloadStyleIds(Task task, Long userId, BpmnModel model,
                                             String reviewNodeKey, String reviewField, boolean all) {
        BpmStyleAssignmentBatchDO batch = validateRetouchDownload(task, userId, model, reviewNodeKey, reviewField, all);
        return all ? batch.getStylesJson().stream().map(row -> text(row.get("id"))).collect(Collectors.toSet())
                : assignedStyleIds(batch, userId);
    }

    /** 下载与分发使用同一份冻结审核选图，不能混入其他审核人的个人选图。 */
    public Map<String, Object> retouchDownloadResult(Task task, Long userId, BpmnModel model,
                                                    String reviewNodeKey, String reviewField, boolean all) {
        BpmStyleAssignmentBatchDO batch = validateRetouchDownload(task, userId, model, reviewNodeKey, reviewField, all);
        Set<String> assigned = all ? null : assignedStyleIds(batch, userId);
        Set<String> allowed = assigned == null || assigned.isEmpty() ? null : assigned;
        return Map.of("styles", batch.getStylesJson().stream()
                .filter(style -> allowed == null || allowed.contains(text(style.get("id")))).toList());
    }

    private BpmStyleAssignmentBatchDO validateRetouchDownload(Task task, Long userId, BpmnModel model,
                                                             String reviewNodeKey, String reviewField, boolean all) {
        BpmStyleAssignmentBatchDO batch = batchMapper.latest(task.getProcessInstanceId(), task.getTaskDefinitionKey(), false);
        require(batch != null && "ACTIVE".equals(batch.getStatus()), "修图分发批次已失效，请重新分发");
        require(Objects.equals(String.valueOf(batch.getTargetFormVersionId()), task.getFormKey()), "修图表单版本与分发批次不一致");
        // 不再要求下载人是批次内的修图人员，保留批次有效性及来源一致性校验。
        FlowElement source = BpmnModelUtils.getFlowElementById(model, sourceNodeKey(batch));
        require(source instanceof UserTask, "修图分发来源节点不存在");
        UserTask dispatch = (UserTask) source;
        BpmFormVersionDO form = formService.getFormVersion(Long.valueOf(dispatch.getFormKey()));
        String materialField = text(object(singleRule(form, ASSIGNMENT).get("props")).get("styleSourceField"));
        BpmFormInputBinding binding = reviewSourceBinding(dispatch, materialField, model);
        require(binding != null && reviewNodeKey.equals(binding.getSourceNodeKey()) && reviewField.equals(binding.getSourceField()),
                "下载来源必须与本轮修图分发使用的审核成果一致");
        return batch;
    }

    static void validateResult(BpmStyleAssignmentBatchDO batch, Task task, Map<String, Object> value,
                               Map<String, Object> rule, boolean complete) {
        List<Map<String, Object>> own = ownStyles(batch, task);
        Map<String, Map<String, Object>> sources = own.stream().collect(Collectors.toMap(s -> text(s.get("id")), s -> s));
        Set<String> received = new HashSet<>();
        Set<String> internalIds = new HashSet<>();
        Map<String, Object> props = object(rule.get("props"));
        int min = props.get("finalImageMin") instanceof Number n ? Math.max(1, n.intValue()) : 1;
        int max = props.get("finalImageMax") instanceof Number n ? n.intValue() : 10;
        require(!Boolean.TRUE.equals(value.get("_uploading")), "图片上传尚未完成");
        for (Map<String, Object> style : styles(value)) {
            String sourceId = text(style.get("sourceStyleId"));
            String id = text(style.get("id"));
            require(sources.containsKey(sourceId) && received.add(sourceId), "不能提交未分配给自己或重复的款式");
            require(!id.isBlank() && internalIds.add(id) && "UPSTREAM".equals(style.get("sourceType")),
                    "分发生图不允许手动增加款式或伪造来源");
            // 不信任客户端携带的原始素材及标题，始终恢复为冻结快照。
            restoreGenerationSource(style, sources.get(sourceId));
            if (complete) {
                boolean skipped = "SKIPPED".equals(style.get("status"));
                List<?> rawSelected = !skipped && style.get("finalResultIds") instanceof List<?> list ? list : List.of();
                boolean submitted = "SUBMITTED".equals(style.get("status"));
                if (skipped || (!submitted && rawSelected.isEmpty())) {
                    style.put("status", "SKIPPED");
                    style.put("finalResultIds", List.of());
                    style.put("finalImageUrls", List.of());
                    continue;
                }
                require(style.get("finalResultIds") instanceof List<?>, "请选择每款的最终图片");
                List<?> selected = (List<?>) style.get("finalResultIds");
                require(selected.size() >= min && selected.size() <= max && new HashSet<>(selected).size() == selected.size(),
                        "每款最终图片数量不符合表单要求");
                Map<String, String> images = new HashMap<>();
                for (Object generation : list(style.get("batches"))) {
                    for (Object image : list(object(generation).get("results"))) {
                        Map<String, Object> imageValue = object(image);
                        String url = text(imageValue.get("url"));
                        require(url.startsWith("https://") || url.startsWith("http://"), "成果图片地址不合法");
                        require(images.put(text(imageValue.get("id")), url) == null, "成果图片ID重复");
                    }
                }
                require(selected.stream().allMatch(key -> images.containsKey(text(key))), "最终图片必须来自本款成果");
                style.put("finalImageUrls", selected.stream().map(key -> images.get(text(key))).toList());
                if (!Boolean.FALSE.equals(props.get("requireStyleSubmit"))) {
                    require("SUBMITTED".equals(style.get("status")), "请逐款提交成果后再完成待办");
                }
            }
        }
        require(received.equals(sources.keySet()), "必须提交分配给自己的全部款式，不能删除或遗漏");
    }

    private static void restoreGenerationSource(Map<String, Object> style, Map<String, Object> source) {
        style.put("styleName", source.get("styleName"));
        Map<String, Object> sourceMaterials = source.get("materials") instanceof Map<?, ?>
                ? object(source.get("materials")) : source;
        Map<String, Object> materials = new LinkedHashMap<>();
        for (String field : List.of("aiPlanImages", "modelImages", "clothingImages", "backgroundImages",
                "propImages", "mainReferenceImages", "otherReferenceImages", "stillLifeImages")) {
            if (sourceMaterials.containsKey(field)) materials.put(field, sourceMaterials.get(field));
        }
        style.put("materials", materials);
        style.put("upstreamResultImages", "CONFIRMED".equals(source.get("status"))
                ? list(source.get("selectedImageUrls")) : List.of());
    }

    private static void keepFormFields(BpmTaskApproveReqVO request, BpmFormVersionDO form) {
        Map<String, Object> variables = new HashMap<>(request.getVariables() == null ? Map.of() : request.getVariables());
        variables.keySet().retainAll(BpmFormSchemaUtils.extractDataFields(form.getFields()));
        request.setVariables(variables);
    }

    private static Map<String, Object> singleRule(BpmFormVersionDO form, String type) {
        List<Map<String, Object>> found = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(field ->
                walk(JsonUtils.parseObject(field, Object.class), rule -> {
                    if (type.equalsIgnoreCase(text(rule.get("type")))) found.add(rule);
                }));
        require(found.size() == 1 && !text(found.get(0).get("field")).isBlank(), "表单必须且只能配置一个" + type + "组件");
        return found.get(0);
    }

    private static Map<String, Object> ruleByField(BpmFormVersionDO form, String type, String field) {
        List<Map<String, Object>> found = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(json ->
                walk(JsonUtils.parseObject(json, Object.class), rule -> {
                    if (type.equalsIgnoreCase(text(rule.get("type"))) && field.equals(text(rule.get("field")))) found.add(rule);
                }));
        require(!field.isBlank() && found.size() == 1, "沿用处理人的素材来源必须是完整的 AI 生图审核组件成果");
        return found.get(0);
    }

    @SuppressWarnings("unchecked")
    private static void walk(Object node, Consumer<Map<String, Object>> visitor) {
        if (node instanceof List<?> list) list.forEach(child -> walk(child, visitor));
        else if (node instanceof Map<?, ?> map) {
            Map<String, Object> rule = (Map<String, Object>) map;
            visitor.accept(rule);
            walk(rule.get("children"), visitor);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Collections.emptyMap();
    }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : List.of(); }
    static List<Map<String, Object>> canonicalSources(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> source = new LinkedHashMap<>(row);
            String id = text(row.get("sourceStyleId")).trim();
            if (!id.isEmpty()) source.put("id", id);
            return source;
        }).toList();
    }

    private static List<Map<String, Object>> styles(Object value) {
        Object rows = value instanceof Map<?, ?> map ? map.get("styles") : value;
        return list(rows).stream().map(BpmStyleAssignmentService::object).toList();
    }
    private static String text(Object value) { return Objects.toString(value, ""); }
    private static Long userId(Object value) {
        require(text(value).matches("[1-9][0-9]*"), "每个款式都必须选择有效处理人");
        try { return Long.valueOf(text(value)); }
        catch (NumberFormatException ex) { throw exception(STYLE_ASSIGNMENT_INVALID, "处理人编号无效"); }
    }
    private static void require(boolean valid, String message) {
        if (!valid) throw exception(STYLE_ASSIGNMENT_INVALID, message);
    }
}
