package cn.iocoder.yudao.module.bpm.service.definition;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.util.number.NumberUtils;
import cn.iocoder.yudao.framework.common.util.validation.ValidationUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelMetaInfoVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.simple.BpmSimpleModelNodeVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.simple.BpmSimpleModelUpdateReqVO;
import cn.iocoder.yudao.module.bpm.convert.definition.BpmModelConvert;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelFormTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.task.BpmReasonEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.candidate.BpmTaskCandidateInvoker;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.SimpleModelUtils;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionDefinition;
import cn.iocoder.yudao.module.bpm.service.task.BpmProcessInstanceCopyService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.*;
import org.flowable.common.engine.impl.db.SuspensionState;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.repository.Model;
import org.flowable.engine.repository.ModelQuery;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertMap;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.*;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.parseCandidateStrategy;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_FORM_INPUT_BINDINGS;

/**
 * 流程模型实现：主要进行 Flowable {@link Model} 的维护
 *
 * @author yunlongn
 * @author 芋道源码
 * @author jason
 */
@Service
@Validated
@Slf4j
public class BpmModelServiceImpl implements BpmModelService {

    @Resource
    private RepositoryService repositoryService;
    @Resource
    private BpmProcessDefinitionService processDefinitionService;
    @Resource
    private BpmFormService bpmFormService;

    @Resource
    private BpmTaskCandidateInvoker taskCandidateInvoker;

    @Resource
    private HistoryService historyService;
    @Resource
    private RuntimeService runtimeService;
    @Resource
    private TaskService taskService;
    @Resource
    private BpmProcessInstanceCopyService processInstanceCopyService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private List<BpmModelPublishExtension> publishExtensions = Collections.emptyList();

    @Override
    public List<Model> getModelList(String name) {
        ModelQuery modelQuery = repositoryService.createModelQuery();
        if (StrUtil.isNotEmpty(name)) {
            modelQuery.modelNameLike("%" + name + "%");
        }
        modelQuery.modelTenantId(FlowableUtils.getTenantId());
        return modelQuery.list();
    }

    @Override
    public Long getModelCountByCategory(String category) {
        return repositoryService.createModelQuery()
                .modelCategory(category)
                .modelTenantId(FlowableUtils.getTenantId())
                .count();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String createModel(@Valid BpmModelSaveReqVO createReqVO) {
        if (!ValidationUtils.isXmlNCName(createReqVO.getKey())) {
            throw exception(MODEL_KEY_VALID);
        }
        // 1. 校验流程标识已经存在
        Model keyModel = getModelByKey(createReqVO.getKey());
        if (keyModel != null) {
            throw exception(MODEL_KEY_EXISTS, createReqVO.getKey());
        }

        // 2. 创建 Model 对象
        createReqVO.setSort(System.currentTimeMillis()); // 使用当前时间，作为排序
        Model model = repositoryService.newModel();
        BpmModelConvert.INSTANCE.copyToModel(model, createReqVO);
        model.setTenantId(FlowableUtils.getTenantId());

        // 3. 保存模型
        saveModel(model, createReqVO);
        return model.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String importModel(@Valid BpmModelSaveReqVO reqVO) {
        if (!ValidationUtils.isXmlNCName(reqVO.getKey())) {
            throw exception(MODEL_KEY_VALID);
        }
        // 1. 校验流程标识已经存在
        Model keyModel = getModelByKey(reqVO.getKey());
        if (keyModel != null) {
            throw exception(MODEL_KEY_EXISTS, reqVO.getKey());
        }

        // 2. 创建 Model 对象，并归属到当前租户
        reqVO.setSort(System.currentTimeMillis());
        Model model = repositoryService.newModel();
        BpmModelConvert.INSTANCE.copyToModel(model, reqVO);
        model.setTenantId(FlowableUtils.getTenantId());

        // 3. 保存模型
        saveModel(model, reqVO);
        return model.getId();
    }

    @Override
    public BpmModelSaveReqVO exportModel(String id) {
        Model model = validateModelExists(id);
        BpmModelSaveReqVO result = BpmModelConvert.INSTANCE.convertToSaveReqVO(model);
        if (Objects.equals(result.getType(), BpmModelTypeEnum.BPMN.getType())) {
            byte[] bpmnBytes = getModelBpmnXML(id);
            result.setBpmnXml(ArrayUtil.isEmpty(bpmnBytes) ? null : StrUtil.utf8Str(bpmnBytes));
        } else if (Objects.equals(result.getType(), BpmModelTypeEnum.SIMPLE.getType())) {
            result.setSimpleModel(JsonUtils.parseObject(getModelSimpleJson(id), BpmSimpleModelNodeVO.class));
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class) // 因为进行多个操作，所以开启事务
    public void updateModel(Long userId, BpmModelSaveReqVO updateReqVO) {
        // 1. 校验流程模型存在
        Model model = validateModelManager(updateReqVO.getId(), userId);

        // 2. 填充 Model 信息
        BpmModelConvert.INSTANCE.copyToModel(model, updateReqVO);

        // 3. 保存模型
        saveModel(model, updateReqVO);
    }

    /**
     * 保存模型的基本信息、流程图
     *
     * @param model 模型
     * @param saveReqVO 保存信息
     */
    private void saveModel(Model model, BpmModelSaveReqVO saveReqVO) {
        // 1. 保存模型的基础信息
        repositoryService.saveModel(model);

        // 2. 保存流程图
        if (ObjUtil.equals(BpmModelTypeEnum.BPMN.getType(), saveReqVO.getType())
                && StrUtil.isNotEmpty(saveReqVO.getBpmnXml())) {
            updateModelBpmnXml(model.getId(), saveReqVO.getBpmnXml());
        } else if (ObjUtil.equals(BpmModelTypeEnum.SIMPLE.getType(), saveReqVO.getType())
                && saveReqVO.getSimpleModel() != null) {
            // JSON 转换成 bpmnModel
            BpmnModel bpmnModel = SimpleModelUtils.buildBpmnModel(model.getKey(), model.getName(),
                    saveReqVO.getSimpleModel());
            // 保存 Bpmn XML
            updateModelBpmnXml(model.getId(), BpmnModelUtils.getBpmnXml(bpmnModel));
            // 保存 JSON 数据
            updateModelSimpleJson(model.getId(), saveReqVO.getSimpleModel());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateModelSortBatch(Long userId, List<String> ids) {
        // 1.1 校验流程模型存在
        List<Model> models = repositoryService.createModelQuery()
                .modelTenantId(FlowableUtils.getTenantId()).list();
        models.removeIf(model -> !ids.contains(model.getId()));
        if (ids.size() != models.size()) {
            throw exception(MODEL_NOT_EXISTS);
        }
        Map<String, Model> modelMap = convertMap(models, Model::getId);
        // 1.2 校验是否为管理员
        ids.forEach(id -> validateModelManager(id, userId));

        // 保存排序
        long sort = System.currentTimeMillis(); // 使用时间戳 - i 作为排序
        for (int i = ids.size() - 1; i > 0; i--) {
            Model model = modelMap.get(ids.get(i));
            // 更新模型
            BpmModelMetaInfoVO metaInfo = BpmModelConvert.INSTANCE.parseMetaInfo(model).setSort(sort);
            model.setMetaInfo(JsonUtils.toJsonString(metaInfo));
            repositoryService.saveModel(model);
            // 更新排序
            processDefinitionService.updateProcessDefinitionSortByModelId(model.getId(), sort);
            sort--;
        }
    }

    private Model validateModelExists(String id) {
        Model model = repositoryService.createModelQuery()
                .modelId(id).modelTenantId(FlowableUtils.getTenantId()).singleResult();
        if (model == null) {
            throw exception(MODEL_NOT_EXISTS);
        }
        return model;
    }

    /**
     * 校验是否有流程模型的管理权限
     *
     * @param id     流程模型编号
     * @param userId 用户编号
     * @return 流程模型
     */
    private Model validateModelManager(String id, Long userId) {
        Model model = validateModelExists(id);
        BpmModelMetaInfoVO metaInfo = BpmModelConvert.INSTANCE.parseMetaInfo(model);
        if (metaInfo == null || !CollUtil.contains(metaInfo.getManagerUserIds(), userId)) {
            throw exception(MODEL_UPDATE_FAIL_NOT_MANAGER, model.getName());
        }
        return model;
    }

    @Override
    @Transactional(rollbackFor = Exception.class) // 因为进行多个操作，所以开启事务
    public void deployModel(Long userId, String id) {
        // 1.1 校验流程模型存在
        Model model = validateModelManager(id, userId);
        BpmModelMetaInfoVO metaInfo = BpmModelConvert.INSTANCE.parseMetaInfo(model);
        // 1.2 校验流程图
        byte[] bpmnBytes = getModelBpmnXML(model.getId());
        validateBpmnXml(bpmnBytes, metaInfo.getType());
        // 1.3 校验表单已配
        BpmFormVersionDO formVersion = validateFormConfig(metaInfo);
        // 1.4 校验任务分配规则已配置
        taskCandidateInvoker.validateBpmnConfig(bpmnBytes);
        // 1.5 获取仿钉钉流程设计器模型数据
        String simpleJson = getModelSimpleJson(model.getId());

        BpmnModel publishModel = BpmnModelUtils.getBpmnModel(bpmnBytes);
        publishExtensions.forEach(extension -> extension.validate(userId, model, publishModel));

        // 2.1 创建流程定义
        String definitionId = processDefinitionService.createProcessDefinition(model, metaInfo, bpmnBytes, simpleJson,
                formVersion);

        publishExtensions.forEach(extension -> extension.published(userId, model, publishModel, definitionId));

        // 2.2 将老的流程定义进行挂起。也就是说，只有最新部署的流程定义，才可以发起任务。
        updateProcessDefinitionSuspended(model.getDeploymentId());

        // 2.3 更新 model 的 deploymentId，进行关联
        ProcessDefinition definition = processDefinitionService.getProcessDefinition(definitionId);
        model.setDeploymentId(definition.getDeploymentId());
        repositoryService.saveModel(model);
    }

    private void validateBpmnXml(byte[] bpmnBytes, Integer type) {
        BpmnModel bpmnModel = BpmnModelUtils.getBpmnModel(bpmnBytes);
        if (bpmnModel == null) {
            throw exception(MODEL_NOT_EXISTS);
        }
        // 1. 没有 StartEvent
        StartEvent startEvent = BpmnModelUtils.getStartEvent(bpmnModel);
        if (startEvent == null) {
            throw exception(MODEL_DEPLOY_FAIL_BPMN_START_EVENT_NOT_EXISTS);
        }
        // 2. 校验 UserTask 的 name 都配置了
        List<UserTask> userTasks = BpmnModelUtils.getBpmnModelElements(bpmnModel, UserTask.class);
        userTasks.forEach(userTask -> {
            if (StrUtil.isEmpty(userTask.getName())) {
                throw exception(MODEL_DEPLOY_FAIL_BPMN_USER_TASK_NAME_NOT_EXISTS, userTask.getId());
            }
            if (StrUtil.isBlank(userTask.getFormKey()) && BpmApprovedStyleOutput.parse(userTask) != null) {
                throw exception(APPROVED_STYLE_OUTPUT_INVALID, "节点【" + userTask.getName() + "】必须绑定已发布流程表单");
            }
            if (StrUtil.isNotBlank(userTask.getFormKey())) {
                BpmFormVersionDO formVersion = bpmFormService.validatePublishedFormVersion(
                        NumberUtils.parseLong(userTask.getFormKey()));
                validateInputSlotBindings(bpmnModel, userTask, formVersion);
            }
        });
        // 3. 校验第一个用户任务节点的规则类型是否为“审批人自选”，BPMN 设计器，校验第一个用户任务节点，SIMPLE 设计器，第一个节点固定为发起人所以校验第二个用户任务节点
        UserTask firUserTask = CollUtil.get(userTasks, BpmModelTypeEnum.BPMN.getType().equals(type) ? 0 : 1);
        if (firUserTask == null) {
            return;
        }
        Integer candidateStrategy = parseCandidateStrategy(firUserTask);
        if (Objects.equals(candidateStrategy, BpmTaskCandidateStrategyEnum.APPROVE_USER_SELECT.getStrategy())) {
            throw exception(MODEL_DEPLOY_FAIL_FIRST_USER_TASK_CANDIDATE_STRATEGY_ERROR, firUserTask.getName());
        }
    }

    private void validateInputSlotBindings(BpmnModel bpmnModel, UserTask userTask,
                                           BpmFormVersionDO targetFormVersion) {
        validateApprovedStyleOutput(userTask, targetFormVersion);
        Map<String, InputSlotDefinition> targetSlots = extractInputSlots(targetFormVersion.getFields());
        if (targetSlots.isEmpty()) {
            return;
        }
        String bindingJson = userTask.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        List<BpmFormInputBinding> bindings = StrUtil.isBlank(bindingJson)
                ? Collections.emptyList() : JsonUtils.parseArray(bindingJson, BpmFormInputBinding.class);
        Map<String, BpmFormInputBinding> bindingMap = new HashMap<>();
        if (bindings != null) {
            bindings.forEach(binding -> bindingMap.put(binding.getTargetField(), binding));
        }
        Set<String> previousNodeIds = new HashSet<>();
        BpmnModelUtils.getPreviousUserTaskList(userTask, null, null)
                .forEach(node -> previousNodeIds.add(node.getId()));
        for (Map.Entry<String, InputSlotDefinition> slot : targetSlots.entrySet()) {
            BpmFormInputBinding binding = bindingMap.get(slot.getKey());
            if (binding == null) {
                if (slot.getValue().required()) {
                    throw exception(MODEL_DEPLOY_FAIL_INPUT_SLOT_NOT_MAPPED,
                            userTask.getName(), slot.getValue().title());
                }
                continue;
            }
            String sourceType = StrUtil.blankToDefault(binding.getSourceType(),
                    BpmFormInputBinding.SOURCE_NODE_COMPONENT);
            if (BpmFormInputBinding.SOURCE_CURRENT_ACTION_OUTPUT.equals(sourceType)) {
                if (!Objects.equals(userTask.getId(), binding.getSourceNodeKey())
                        || !Objects.equals(targetFormVersion.getId(), binding.getSourceFormVersionId())
                        || !isActionOutputValid(targetFormVersion, slot.getValue(), binding)) {
                    throw exception(MODEL_DEPLOY_FAIL_INPUT_SLOT_MAPPING_INVALID,
                            userTask.getName(), slot.getValue().title());
                }
                continue;
            }
            FlowElement sourceElement = BpmnModelUtils.getFlowElementById(bpmnModel, binding.getSourceNodeKey());
            if (!(sourceElement instanceof UserTask sourceTask)
                    || !previousNodeIds.contains(sourceTask.getId())
                    || StrUtil.isBlank(sourceTask.getFormKey())
                    || !Objects.equals(NumberUtils.parseLong(sourceTask.getFormKey()), binding.getSourceFormVersionId())) {
                throw exception(MODEL_DEPLOY_FAIL_INPUT_SLOT_MAPPING_INVALID,
                        userTask.getName(), slot.getValue().title());
            }
            BpmFormVersionDO sourceVersion = bpmFormService.validatePublishedFormVersion(
                    binding.getSourceFormVersionId());
            boolean sourceValid = BpmFormInputBinding.SOURCE_NODE_ACTION_OUTPUT.equals(sourceType)
                    ? isActionOutputValid(sourceVersion, slot.getValue(), binding)
                    : BpmFormInputBinding.SOURCE_NODE_COMPONENT.equals(sourceType)
                        && (BpmApprovedStyleOutput.OUTPUT_FIELD.equals(binding.getSourceField())
                            ? BpmApprovedStyleOutput.parse(sourceTask) != null
                                && "OBJECT".equals(slot.getValue().dataType())
                            : isComponentOutputValid(sourceVersion, slot.getValue(), binding));
            if (!sourceValid) {
                throw exception(MODEL_DEPLOY_FAIL_INPUT_SLOT_MAPPING_INVALID,
                        userTask.getName(), slot.getValue().title());
            }
        }
    }

    /** 审核通过后保存整个槽位的数据；有筛选规则时，应使用相应业务组件的成果输出。 */
    private void validateApprovedStyleOutput(UserTask task, BpmFormVersionDO form) {
        Map<String, Map<String, Object>> rules = BpmFormSchemaUtils.extractFieldRules(form.getFields());
        if (rules.keySet().stream().anyMatch(field -> field.startsWith(BpmApprovedStyleOutput.PREFIX))) {
            throw exception(APPROVED_STYLE_OUTPUT_INVALID, "表单字段不能使用系统审核成果保留前缀");
        }
        BpmApprovedStyleOutput config = BpmApprovedStyleOutput.parse(task);
        if (config == null) return;
        InputSlotDefinition slot = extractInputSlots(form.getFields()).get(config.getSourceField());
        String json = task.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        List<BpmFormInputBinding> mappings = StrUtil.isBlank(json) ? Collections.emptyList()
                : JsonUtils.parseArray(json, BpmFormInputBinding.class);
        boolean mapped = mappings != null && mappings.stream().anyMatch(binding ->
                Objects.equals(config.getSourceField(), binding.getTargetField())
                    && StrUtil.isNotBlank(binding.getSourceNodeKey())
                    && !Objects.equals(task.getId(), binding.getSourceNodeKey()));
        boolean hasImageReview = rules.values().stream().anyMatch(rule ->
                "ClothingAiImageReview".equalsIgnoreCase(Objects.toString(rule.get("type"), "")));
        if (slot == null || !"OBJECT".equals(slot.dataType()) || !mapped
                || StrUtil.isBlank(config.getTitle()) || hasImageReview) {
            throw exception(APPROVED_STYLE_OUTPUT_INVALID, "节点【" + task.getName()
                    + "】请选择已映射的对象输入槽位并填写成果名称；本配置保存整个槽位的数据，需筛选审核结果时应使用对应审核组件成果");
        }
    }

    private boolean isActionOutputValid(BpmFormVersionDO sourceVersion, InputSlotDefinition targetSlot,
                                        BpmFormInputBinding binding) {
        if (StrUtil.hasBlank(binding.getSourceActionKey(), binding.getSourceOutputKey())) {
            return false;
        }
        BpmFormActionDefinition action = BpmFormSchemaUtils.extractActions(sourceVersion.getFields())
                .get(binding.getSourceActionKey());
        return action != null
                && Objects.equals(action.getOutputKey(), binding.getSourceOutputKey())
                && isDataTypeCompatible(StrUtil.blankToDefault(targetSlot.dataType(), "STRING"),
                    StrUtil.blankToDefault(action.getOutputDataType(), "STRING"));
    }

    private boolean isDataTypeCompatible(String targetType, String sourceType) {
        if (Objects.equals(targetType, sourceType)) {
            return true;
        }
        return "STRING".equals(targetType) && !sourceType.endsWith("_LIST") && !"OBJECT".equals(sourceType);
    }

    private Map<String, InputSlotDefinition> extractInputSlots(List<String> fields) {
        Map<String, InputSlotDefinition> result = new LinkedHashMap<>();
        if (CollUtil.isEmpty(fields)) {
            return result;
        }
        fields.forEach(field -> collectInputSlots(JsonUtils.parseObject(field, Map.class), result));
        return result;
    }

    @SuppressWarnings("unchecked")
    private void collectInputSlots(Map<String, Object> rule, Map<String, InputSlotDefinition> result) {
        if (rule == null) {
            return;
        }
        if ("forminputslot".equalsIgnoreCase(Objects.toString(rule.get("type"), "")) && rule.get("field") != null) {
            Map<String, Object> props = rule.get("props") instanceof Map<?, ?> value
                    ? (Map<String, Object>) value : Collections.emptyMap();
            result.put(String.valueOf(rule.get("field")), new InputSlotDefinition(
                    Objects.toString(rule.get("title"), "未命名槽位"),
                    Objects.toString(props.get("dataType"), "STRING"),
                    Boolean.TRUE.equals(props.get("requiredSource"))));
        }
        for (String childKey : List.of("children", "control")) {
            Object children = rule.get(childKey);
            if (children instanceof List<?> childList) {
                childList.stream().filter(Map.class::isInstance)
                        .forEach(child -> collectInputSlots((Map<String, Object>) child, result));
            }
        }
    }

    private record InputSlotDefinition(String title, String dataType, boolean required) {
    }

    private boolean isComponentOutputValid(BpmFormVersionDO sourceVersion, InputSlotDefinition targetSlot,
                                           BpmFormInputBinding binding) {
        Map<String, Object> sourceRule = findFormField(sourceVersion.getFields(), binding.getSourceField());
        return sourceRule != null && isDataTypeCompatible(
                StrUtil.blankToDefault(targetSlot.dataType(), "STRING"), inferFormFieldDataType(sourceRule));
    }

    private Map<String, Object> findFormField(List<String> fields, String fieldName) {
        if (CollUtil.isEmpty(fields) || StrUtil.isBlank(fieldName)) {
            return null;
        }
        for (String field : fields) {
            Map<String, Object> result = findFormField(JsonUtils.parseObject(field, Map.class), fieldName);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> findFormField(Map<String, Object> rule, String fieldName) {
        if (rule == null) {
            return null;
        }
        String type = Objects.toString(rule.get("type"), "");
        if (Objects.equals(Objects.toString(rule.get("field"), null), fieldName)
                && !"forminputslot".equalsIgnoreCase(type) && !"formactionbutton".equalsIgnoreCase(type)) {
            return rule;
        }
        for (String childKey : List.of("children", "control")) {
            Object children = rule.get(childKey);
            if (children instanceof List<?> childList) {
                for (Object child : childList) {
                    if (child instanceof Map<?, ?> childRule) {
                        Map<String, Object> result = findFormField((Map<String, Object>) childRule, fieldName);
                        if (result != null) {
                            return result;
                        }
                    }
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String inferFormFieldDataType(Map<String, Object> rule) {
        String type = Objects.toString(rule.get("type"), "").toLowerCase(Locale.ROOT);
        Map<String, Object> props = rule.get("props") instanceof Map<?, ?> value
                ? (Map<String, Object>) value : Collections.emptyMap();
        if (type.contains("number") || "rate".equals(type) || "slider".equals(type)) {
            return "NUMBER";
        }
        if ("switch".equals(type)) {
            return "BOOLEAN";
        }
        if (type.contains("timepicker")) {
            return "TIME";
        }
        if (type.contains("datepicker")) {
            String pickerType = Objects.toString(props.get("type"), "").toLowerCase(Locale.ROOT);
            if (pickerType.contains("range")) {
                return "ENUM_LIST";
            }
            return pickerType.contains("datetime") ? "DATETIME" : "DATE";
        }
        if (type.contains("uploadimgs")) {
            return "IMAGE_LIST";
        }
        if (type.contains("uploadimg")) {
            return "IMAGE";
        }
        if (type.contains("uploadfile")) {
            return Objects.equals(Convert.toInt(props.get("limit")), 1) ? "FILE" : "FILE_LIST";
        }
        if ("clothingstyleimages".equals(type) || "clothingaiimagegenerator".equals(type)
                || "clothingaivideoworkbench".equals(type) || "clothingaiimagereview".equals(type)
                || "clothingtaskassignment".equals(type) || "clothingretouchsubmission".equals(type)) {
            return "OBJECT";
        }
        if (type.contains("checkbox") || Boolean.TRUE.equals(props.get("multiple"))) {
            return "ENUM_LIST";
        }
        if (type.contains("select") || type.contains("radio") || type.contains("cascader")) {
            return "ENUM";
        }
        return "STRING";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteModel(Long userId, String id) {
        // 校验流程模型存在
        Model model = validateModelManager(id, userId);

        // 执行删除
        repositoryService.deleteModel(id);
        // 禁用流程定义
        updateProcessDefinitionSuspended(model.getDeploymentId());
    }

    @Override
    public void cleanModel(Long userId, String id) {
        // 1. 校验流程模型存在
        Model model = validateModelManager(id, userId);

        // 2. 清理所有流程数据
        // 2.1 先取消所有正在运行的流程
        List<ProcessInstance> processInstances = runtimeService.createProcessInstanceQuery()
                .processDefinitionKey(model.getKey()).list();
        processInstances.forEach(processInstance -> {
            runtimeService.deleteProcessInstance(processInstance.getId(),
                    BpmReasonEnum.CANCEL_BY_SYSTEM.getReason());
            historyService.deleteHistoricProcessInstance(processInstance.getId());
            processInstanceCopyService.deleteProcessInstanceCopy(processInstance.getId());
        });
        // 2.2 再从历史中删除所有相关的流程数据
        List<HistoricProcessInstance> historicProcessInstances = historyService.createHistoricProcessInstanceQuery()
                .processDefinitionKey(model.getKey()).list();
        historicProcessInstances.forEach(historicProcessInstance -> {
            historyService.deleteHistoricProcessInstance(historicProcessInstance.getId());
            processInstanceCopyService.deleteProcessInstanceCopy(historicProcessInstance.getId());
        });
        // 2.3 清理所有 Task
        List<Task> tasks = taskService.createTaskQuery()
                .processDefinitionKey(model.getKey()).list();
        tasks.forEach(task -> taskService.deleteTask(task.getId(),BpmReasonEnum.CANCEL_BY_PROCESS_CLEAN.getReason()));
    }

    @Override
    public void updateModelState(Long userId, String id, Integer state) {
        // 1.1 校验流程模型存在
        Model model = validateModelManager(id, userId);
        // 1.2 校验流程定义存在
        ProcessDefinition definition = processDefinitionService
                .getProcessDefinitionByDeploymentId(model.getDeploymentId());
        if (definition == null) {
            throw exception(PROCESS_DEFINITION_NOT_EXISTS);
        }

        // 2. 更新状态
        processDefinitionService.updateProcessDefinitionState(definition.getId(), state);
    }

    @Override
    public BpmnModel getBpmnModelByDefinitionId(String processDefinitionId) {
        return repositoryService.getBpmnModel(processDefinitionId);
    }

    @Override
    public BpmSimpleModelNodeVO getSimpleModel(String modelId) {
        Model model = validateModelExists(modelId);
        // 通过 ACT_RE_MODEL 表 EDITOR_SOURCE_EXTRA_VALUE_ID_ ，获取仿钉钉快搭模型的 JSON 数据
        String json = getModelSimpleJson(model.getId());
        return JsonUtils.parseObject(json, BpmSimpleModelNodeVO.class);
    }

    @Override
    public void updateSimpleModel(Long userId, BpmSimpleModelUpdateReqVO reqVO) {
        // 1. 校验流程模型存在
        Model model = validateModelManager(reqVO.getId(), userId);

        // 2.1 JSON 转换成 bpmnModel
        BpmnModel bpmnModel = SimpleModelUtils.buildBpmnModel(model.getKey(), model.getName(), reqVO.getSimpleModel());
        // 2.2 保存 Bpmn XML
        updateModelBpmnXml(model.getId(), BpmnModelUtils.getBpmnXml(bpmnModel));
        // 2.3 保存 JSON 数据
        updateModelSimpleJson(model.getId(), reqVO.getSimpleModel());
    }

    /**
     * 校验流程表单已配置
     *
     * @param metaInfo 流程模型元数据
     * @return 表单配置
     */
    private BpmFormVersionDO validateFormConfig(BpmModelMetaInfoVO metaInfo) {
        if (metaInfo == null || metaInfo.getFormType() == null) {
            throw exception(MODEL_DEPLOY_FAIL_FORM_NOT_CONFIG);
        }
        // 校验表单存在
        if (Objects.equals(metaInfo.getFormType(), BpmModelFormTypeEnum.NORMAL.getType())) {
            if (metaInfo.getFormId() == null) {
                throw exception(MODEL_DEPLOY_FAIL_FORM_NOT_CONFIG);
            }
            return bpmFormService.validatePublishedFormVersion(metaInfo.getFormId());
        } else {
            if (StrUtil.isEmpty(metaInfo.getFormCustomCreatePath())
                    || StrUtil.isEmpty(metaInfo.getFormCustomViewPath())) {
                throw exception(MODEL_DEPLOY_FAIL_FORM_NOT_CONFIG);
            }
            return null;
        }
    }

    @Override
    public void updateModelBpmnXml(String id, String bpmnXml) {
        if (StrUtil.isEmpty(bpmnXml)) {
            return;
        }
        repositoryService.addModelEditorSource(id, StrUtil.utf8Bytes(bpmnXml));
    }

    @SuppressWarnings("JavaExistingMethodCanBeUsed")
    private String getModelSimpleJson(String id) {
        byte[] bytes = repositoryService.getModelEditorSourceExtra(id);
        if (ArrayUtil.isEmpty(bytes)) {
            return null;
        }
        return StrUtil.utf8Str(bytes);
    }

    private void updateModelSimpleJson(String id, BpmSimpleModelNodeVO node) {
        if (node == null) {
            return;
        }
        byte[] bytes = JsonUtils.toJsonByte(node);
        repositoryService.addModelEditorSourceExtra(id, bytes);
    }

    /**
     * 挂起 deploymentId 对应的流程定义
     * <p>
     * 注意：这里一个 deploymentId 只关联一个流程定义
     *
     * @param deploymentId 流程发布Id
     */
    private void updateProcessDefinitionSuspended(String deploymentId) {
        if (StrUtil.isEmpty(deploymentId)) {
            return;
        }
        ProcessDefinition oldDefinition = processDefinitionService.getProcessDefinitionByDeploymentId(deploymentId);
        if (oldDefinition == null) {
            return;
        }
        processDefinitionService.updateProcessDefinitionState(oldDefinition.getId(),
                SuspensionState.SUSPENDED.getStateCode());
    }

    private Model getModelByKey(String key) {
        return repositoryService.createModelQuery()
                .modelTenantId(FlowableUtils.getTenantId())
                .modelKey(key).singleResult();
    }

    @Override
    public Model getModel(String id) {
        return repositoryService.createModelQuery()
                .modelId(id).modelTenantId(FlowableUtils.getTenantId()).singleResult();
    }

    @Override
    public byte[] getModelBpmnXML(String id) {
        return repositoryService.getModelEditorSource(id);
    }

}
