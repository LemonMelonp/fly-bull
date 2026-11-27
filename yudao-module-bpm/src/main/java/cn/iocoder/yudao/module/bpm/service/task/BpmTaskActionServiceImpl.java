package cn.iocoder.yudao.module.bpm.service.task;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionRunReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionRunRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionStateRespVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmDataArtifactDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskActionRunDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskActionStateDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmDataArtifactMapper;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskActionRunMapper;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskActionStateMapper;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskNodeSnapshotMapper;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionDefinition;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionInputDefinition;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.flowable.task.api.Task;
import org.flowable.engine.RuntimeService;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.*;
import static cn.iocoder.yudao.framework.web.core.util.WebFrameworkUtils.HEADER_TENANT_ID;

@Service
@Slf4j
public class BpmTaskActionServiceImpl implements BpmTaskActionService {

    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String STATUS_FAILED = "FAILED";

    @Resource
    private BpmFormService formService;
    @Resource
    private BpmTaskActionRunMapper actionRunMapper;
    @Resource
    private BpmDataArtifactMapper artifactMapper;
    @Resource
    private BpmTaskActionStateMapper actionStateMapper;
    @Resource
    private BpmTaskNodeSnapshotMapper snapshotMapper;
    @Resource
    private RestTemplate restTemplate;
    @Resource
    private BpmStyleAssignmentService styleAssignmentService;
    @Resource
    private RuntimeService runtimeService;

    @Override
    public BpmTaskActionRunRespVO execute(Task task, BpmTaskActionRunReqVO reqVO) {
        BpmTaskActionRunDO duplicated = actionRunMapper.selectByIdempotencyKey(task.getId(), reqVO.getActionKey(),
                reqVO.getIdempotencyKey());
        if (duplicated != null) {
            return new BpmTaskActionRunRespVO().setRunId(duplicated.getId()).setStatus(duplicated.getStatus());
        }
        BpmFormVersionDO formVersion = formService.getFormVersion(Long.valueOf(task.getFormKey()));
        BpmFormActionDefinition action = BpmFormSchemaUtils.extractActions(formVersion.getFields())
                .get(reqVO.getActionKey());
        if (action == null) {
            throw exception(TASK_ACTION_NOT_EXISTS, reqVO.getActionKey());
        }
        Map<String, Object> input = buildActionInput(action, formVersion,
                styleAssignmentService.scopeAction(task, formVersion, reqVO.getFormVariables()));
        BpmTaskActionRunDO run = new BpmTaskActionRunDO()
                .setProcessInstanceId(task.getProcessInstanceId()).setTaskId(task.getId())
                .setNodeKey(task.getTaskDefinitionKey()).setFormVersionId(formVersion.getId())
                .setActionKey(action.getActionKey()).setStatus(STATUS_RUNNING)
                .setInputSnapshot(JsonUtils.toJsonString(input)).setIdempotencyKey(reqVO.getIdempotencyKey())
                .setAttemptCount(1).setStartedTime(LocalDateTime.now());
        actionRunMapper.insert(run);
        try {
            String responseBody = invokeApi(action, input);
            Object output = extractOutput(responseBody, action);
            validateOutput(action, output);
            BpmDataArtifactDO artifact = new BpmDataArtifactDO().setActionRunId(run.getId())
                    .setOutputKey(action.getOutputKey()).setDataType(action.getOutputDataType()).setSchemaVersion(1)
                    .setValueJson(JsonUtils.toJsonString(output)).setContentHash(sha256(JsonUtils.toJsonString(output)));
            artifactMapper.insert(artifact);
            updateEffectiveState(task.getId(), action.getActionKey(), action.getOutputKey(), artifact.getId());
            actionRunMapper.updateById(new BpmTaskActionRunDO().setId(run.getId()).setStatus(STATUS_SUCCESS)
                    .setFinishedTime(LocalDateTime.now()));
            return new BpmTaskActionRunRespVO().setRunId(run.getId()).setStatus(STATUS_SUCCESS);
        } catch (RuntimeException ex) {
            actionRunMapper.updateById(new BpmTaskActionRunDO().setId(run.getId()).setStatus(STATUS_FAILED)
                    .setErrorMessage(StrUtil.sub(ex.getMessage(), 0, 2000)).setFinishedTime(LocalDateTime.now()));
            throw ex;
        }
    }

    private String invokeApi(BpmFormActionDefinition action, Map<String, Object> input) {
        if (StrUtil.isBlank(action.getApiUrl()) || !(action.getApiUrl().startsWith("http://")
                || action.getApiUrl().startsWith("https://"))) {
            throw exception(TASK_ACTION_HTTP_CALL_ERROR, action.getActionKey(), "API 地址不合法");
        }
        HttpMethod method = "GET".equalsIgnoreCase(action.getHttpMethod()) ? HttpMethod.GET : HttpMethod.POST;
        try {
            HttpHeaders headers = buildActionRequestHeaders();
            if (HttpMethod.GET.equals(method)) {
                UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(action.getApiUrl());
                input.forEach((key, value) -> {
                    if (value instanceof Collection<?> values) {
                        builder.queryParam(key, values.toArray());
                    } else if (value != null) {
                        builder.queryParam(key, value);
                    }
                });
                return restTemplate.exchange(builder.build(true).toUri(), method,
                        new HttpEntity<>(headers), String.class).getBody();
            }
            headers.setContentType(MediaType.APPLICATION_JSON);
            return restTemplate.exchange(action.getApiUrl(), method, new HttpEntity<>(input, headers), String.class).getBody();
        } catch (RestClientException ex) {
            log.warn("[invokeApi][actionKey({}) url({}) 调用失败]", action.getActionKey(), action.getApiUrl(), ex);
            throw exception(TASK_ACTION_HTTP_CALL_ERROR, action.getActionKey(), ex.getMessage());
        }
    }

    private Map<String, Object> buildActionInput(BpmFormActionDefinition action, BpmFormVersionDO formVersion,
                                                  Map<String, Object> formVariables) {
        Map<String, Object> values = formVariables != null ? formVariables : Collections.emptyMap();
        Map<String, Object> input = new LinkedHashMap<>();
        // 兼容发布于“显式入参”功能之前的不可变表单版本。
        if (action.getInputs() == null) {
            Set<String> dataFields = BpmFormSchemaUtils.extractDataFields(formVersion.getFields());
            values.forEach((field, value) -> {
                if (dataFields.contains(field)) {
                    input.put(field, value);
                }
            });
            return input;
        }
        for (BpmFormActionInputDefinition definition : action.getInputs()) {
            Object value = BpmFormActionInputDefinition.SOURCE_CONSTANT.equals(definition.getSourceType())
                    ? convertConstantValue(definition) : values.get(definition.getSourceField());
            if (isEmptyValue(value)) {
                if (Boolean.TRUE.equals(definition.getRequired())) {
                    throw exception(TASK_ACTION_INPUT_REQUIRED, action.getActionKey(), definition.getInputKey());
                }
                continue;
            }
            if (!isValueCompatible(definition.getDataType(), value)) {
                throw exception(TASK_ACTION_INPUT_INVALID, action.getActionKey(), definition.getInputKey(),
                        definition.getDataType());
            }
            input.put(definition.getInputKey(), value);
        }
        return input;
    }

    private Object convertConstantValue(BpmFormActionInputDefinition definition) {
        Object value = definition.getConstantValue();
        if (!(value instanceof String text)) {
            return value;
        }
        String type = StrUtil.blankToDefault(definition.getDataType(), "STRING");
        try {
            return switch (type) {
                case "NUMBER" -> new BigDecimal(text);
                case "BOOLEAN" -> "true".equalsIgnoreCase(text) ? Boolean.TRUE
                        : "false".equalsIgnoreCase(text) ? Boolean.FALSE : text;
                case "ENUM_LIST", "IMAGE_LIST", "FILE_LIST", "OBJECT" ->
                        JsonUtils.parseObject(text, Object.class);
                default -> text;
            };
        } catch (RuntimeException ex) {
            return value;
        }
    }

    private boolean isEmptyValue(Object value) {
        return value == null || value instanceof String text && text.isBlank()
                || value instanceof Collection<?> collection && collection.isEmpty()
                || value instanceof Map<?, ?> map && map.isEmpty();
    }

    private boolean isValueCompatible(String dataType, Object value) {
        return switch (StrUtil.blankToDefault(dataType, "STRING")) {
            case "NUMBER" -> value instanceof Number;
            case "BOOLEAN" -> value instanceof Boolean;
            case "ENUM" -> value instanceof String || value instanceof Number || value instanceof Boolean;
            case "ENUM_LIST" -> value instanceof Collection<?>;
            case "IMAGE_LIST", "FILE_LIST" -> value instanceof Collection<?> values
                    && values.stream().allMatch(String.class::isInstance);
            case "OBJECT" -> value instanceof Map<?, ?>;
            default -> value instanceof String;
        };
    }

    /**
     * 动作 API 由服务端发起，无法自动继承浏览器请求头，因此需要显式传递当前租户。
     */
    private HttpHeaders buildActionRequestHeaders() {
        HttpHeaders headers = new HttpHeaders();
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId != null) {
            headers.set(HEADER_TENANT_ID, tenantId.toString());
        }
        return headers;
    }

    private Object extractOutput(String responseBody, BpmFormActionDefinition action) {
        if (StrUtil.isBlank(responseBody)) {
            return null;
        }
        JsonNode root = JsonUtils.parseTree(responseBody);
        JsonNode node = root;
        if (StrUtil.isNotBlank(action.getOutputPath())) {
            String normalized = StrUtil.removePrefix(action.getOutputPath().trim(), "$");
            normalized = StrUtil.removePrefix(normalized, ".");
            for (String part : normalized.split("\\.")) {
                if (StrUtil.isNotBlank(part)) node = node.path(part);
            }
        }
        if (node == null || node.isMissingNode() || node.isNull()) {
            String remoteMessage = root.path("msg").asText();
            if (StrUtil.isNotBlank(remoteMessage)) {
                throw exception(TASK_ACTION_HTTP_CALL_ERROR, action.getActionKey(), remoteMessage);
            }
            return null;
        }
        if (node.isTextual()) return node.asText();
        if (node.isBoolean()) return node.asBoolean();
        if (node.isIntegralNumber()) return node.asLong();
        if (node.isFloatingPointNumber()) return node.decimalValue();
        return JsonUtils.parseObject(node.toString(), Object.class);
    }

    private void validateOutput(BpmFormActionDefinition action, Object value) {
        String type = StrUtil.blankToDefault(action.getOutputDataType(), "STRING");
        boolean valid = value != null && isValueCompatible(type, value);
        if (!valid) {
            throw exception(TASK_ACTION_OUTPUT_INVALID, action.getActionKey(), action.getOutputKey(), type);
        }
    }

    private void updateEffectiveState(String taskId, String actionKey, String outputKey, Long artifactId) {
        BpmTaskActionStateDO state = actionStateMapper.selectByActionOutput(taskId, actionKey, outputKey);
        if (state == null) {
            actionStateMapper.insert(new BpmTaskActionStateDO().setTaskId(taskId).setActionKey(actionKey)
                    .setOutputKey(outputKey).setEffectiveArtifactId(artifactId).setRevision(0));
        } else {
            actionStateMapper.updateById(new BpmTaskActionStateDO().setId(state.getId())
                    .setEffectiveArtifactId(artifactId).setRevision(state.getRevision() + 1));
        }
    }

    @Override
    public BpmTaskActionStateRespVO getState(String taskId, String actionKey) {
        Map<String, Object> outputs = new LinkedHashMap<>();
        actionStateMapper.selectListByTaskId(taskId).stream()
                .filter(state -> Objects.equals(actionKey, state.getActionKey()))
                .forEach(state -> outputs.put(state.getOutputKey(), readArtifactValue(state.getEffectiveArtifactId())));
        return new BpmTaskActionStateRespVO().setTaskId(taskId).setActionKey(actionKey).setOutputs(outputs);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object resolveBindingValue(Task currentTask, BpmFormInputBinding binding) {
        if (BpmFormInputBinding.SOURCE_CURRENT_ACTION_OUTPUT.equals(binding.getSourceType())) {
            BpmTaskActionStateDO state = actionStateMapper.selectByActionOutput(currentTask.getId(),
                    binding.getSourceActionKey(), binding.getSourceOutputKey());
            return state == null ? null : readArtifactValue(state.getEffectiveArtifactId());
        }
        if (styleAssignmentService.aggregate(currentTask.getProcessInstanceId(), binding.getSourceNodeKey()) != null) {
            throw exception(STYLE_ASSIGNMENT_INVALID, "多人生成节点请映射 AI生图工作台组件成果，不能读取最后一人的动作输出");
        }
        BpmTaskNodeSnapshotDO snapshot = snapshotMapper.selectLatestByNode(currentTask.getProcessInstanceId(),
                binding.getSourceNodeKey());
        if (snapshot == null || snapshot.getOutputRefsJson() == null) {
            return null;
        }
        Object ref = snapshot.getOutputRefsJson().get(binding.getSourceActionKey() + "." + binding.getSourceOutputKey());
        if (!(ref instanceof Map<?, ?> refMap) || refMap.get("artifactId") == null) {
            return null;
        }
        return readArtifactValue(Long.valueOf(String.valueOf(refMap.get("artifactId"))));
    }

    private Object readArtifactValue(Long artifactId) {
        BpmDataArtifactDO artifact = artifactMapper.selectById(artifactId);
        return artifact == null ? null : JsonUtils.parseObject(artifact.getValueJson(), Object.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createNodeSnapshot(Task task, BpmFormVersionDO formVersion, Map<String, Object> formData) {
        if (snapshotMapper.selectByTaskId(task.getId()) != null) {
            return;
        }
        Map<String, Object> refs = new LinkedHashMap<>();
        for (BpmTaskActionStateDO state : actionStateMapper.selectListByTaskId(task.getId())) {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("artifactId", state.getEffectiveArtifactId());
            BpmDataArtifactDO artifact = artifactMapper.selectById(state.getEffectiveArtifactId());
            ref.put("dataType", artifact != null ? artifact.getDataType() : null);
            refs.put(state.getActionKey() + "." + state.getOutputKey(), ref);
        }
        captureApprovalRound(task, formVersion, refs);
        snapshotMapper.insert(new BpmTaskNodeSnapshotDO().setProcessInstanceId(task.getProcessInstanceId())
                .setTaskId(task.getId()).setNodeKey(task.getTaskDefinitionKey())
                .setFormVersionId(formVersion != null ? formVersion.getId() : null)
                .setFormDataJson(new LinkedHashMap<>(formData == null ? Collections.emptyMap() : formData))
                .setOutputRefsJson(refs).setCompletedTime(LocalDateTime.now()));
    }

    /** 完成任务前记录引擎的多实例根执行 ID 和实际人数；下载不能靠时间推测轮次。 */
    private void captureApprovalRound(Task task, BpmFormVersionDO formVersion, Map<String, Object> refs) {
        if (formVersion == null || formVersion.getFields() == null) return;
        boolean downloadable = BpmFormSchemaUtils.extractFieldRules(formVersion.getFields()).values().stream()
                .map(rule -> Objects.toString(rule.get("type"), ""))
                .anyMatch(type -> "ClothingAiImageReview".equalsIgnoreCase(type)
                        || "ClothingRetouchSubmission".equalsIgnoreCase(type)
                        || "ClothingTaskAssignment".equalsIgnoreCase(type));
        if (!downloadable) return;
        String executionId = task.getExecutionId();
        Set<String> visited = new HashSet<>();
        while (executionId != null && visited.add(executionId)) {
            var execution = runtimeService.createExecutionQuery().executionId(executionId).singleResult();
            if (execution == null || !Objects.equals(task.getTaskDefinitionKey(), execution.getActivityId())) return;
            Object count = runtimeService.getVariableLocal(executionId, "nrOfInstances");
            if (count instanceof Number number && number.intValue() > 0) {
                refs.put(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF,
                        Map.of("executionId", executionId, "instanceCount", number.intValue()));
                return;
            }
            executionId = execution.getParentId();
        }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

}
