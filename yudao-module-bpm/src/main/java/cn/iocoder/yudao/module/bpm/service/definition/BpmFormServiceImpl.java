package cn.iocoder.yudao.module.bpm.service.definition;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormPageReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormSaveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.definition.BpmFormMapper;
import cn.iocoder.yudao.module.bpm.dal.mysql.definition.BpmFormVersionMapper;
import cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmFormVersionStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionDefinition;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormActionInputDefinition;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormFieldRespDTO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;

/**
 * 动态表单 Service 实现类
 *
 * @author 风里雾里
 */
@Service
@Validated
public class BpmFormServiceImpl implements BpmFormService {

    @Resource
    private BpmFormMapper formMapper;
    @Resource
    private BpmFormVersionMapper formVersionMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createForm(BpmFormSaveReqVO createReqVO) {
        this.validateFields(createReqVO.getFields());
        BpmFormDO form = BeanUtils.toBean(createReqVO, BpmFormDO.class)
                .setCurrentDraftVersionId(null).setCurrentPublishedVersionId(null)
                .setNextVersionNo(2).setRevision(0);
        formMapper.insert(form);

        BpmFormVersionDO version = buildDraftVersion(form.getId(), 1, createReqVO);
        formVersionMapper.insert(version);
        formMapper.updateById(new BpmFormDO().setId(form.getId()).setCurrentDraftVersionId(version.getId()));
        return form.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateForm(BpmFormSaveReqVO updateReqVO) {
        validateFields(updateReqVO.getFields());
        BpmFormDO form = validateFormExists(updateReqVO.getId());
        validateRevision(updateReqVO.getRevision(), form.getRevision());

        Long draftVersionId = form.getCurrentDraftVersionId();
        Integer nextVersionNo = form.getNextVersionNo();
        if (draftVersionId == null) {
            BpmFormVersionDO draft = buildDraftVersion(form.getId(), nextVersionNo, updateReqVO);
            formVersionMapper.insert(draft);
            draftVersionId = draft.getId();
            nextVersionNo++;
        } else {
            BpmFormVersionDO draft = formVersionMapper.selectById(draftVersionId);
            if (draft == null || !BpmFormVersionStatusEnum.DRAFT.getStatus().equals(draft.getStatus())) {
                throw exception(ErrorCodeConstants.FORM_DRAFT_NOT_EXISTS);
            }
            formVersionMapper.updateById(new BpmFormVersionDO().setId(draft.getId())
                    .setConf(updateReqVO.getConf()).setFields(updateReqVO.getFields()).setSchemaHash(null));
        }
        BpmFormDO update = BeanUtils.toBean(updateReqVO, BpmFormDO.class)
                .setCurrentDraftVersionId(draftVersionId).setNextVersionNo(nextVersionNo);
        if (formMapper.updateDraftByRevision(update, updateReqVO.getRevision()) == 0) {
            throw exception(ErrorCodeConstants.FORM_REVISION_CONFLICT);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveAndPublishForm(Long userId, BpmFormSaveReqVO saveReqVO) {
        Long formId = saveReqVO.getId();
        if (formId == null) {
            formId = createForm(saveReqVO);
        } else {
            updateForm(saveReqVO);
        }
        BpmFormDO savedForm = validateFormExists(formId);
        publishForm(userId, formId, savedForm.getRevision());
        return formId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishForm(Long userId, Long id, Integer revision) {
        BpmFormDO form = validateFormExists(id);
        validateRevision(revision, form.getRevision());
        if (form.getCurrentDraftVersionId() == null) {
            throw exception(ErrorCodeConstants.FORM_DRAFT_NOT_EXISTS);
        }
        BpmFormVersionDO version = formVersionMapper.selectById(form.getCurrentDraftVersionId());
        if (version == null || !BpmFormVersionStatusEnum.DRAFT.getStatus().equals(version.getStatus())) {
            throw exception(ErrorCodeConstants.FORM_DRAFT_NOT_EXISTS);
        }
        validateActionDefinitions(version.getFields());
        if (formMapper.publishByRevision(id, revision, version.getId()) == 0) {
            throw exception(ErrorCodeConstants.FORM_REVISION_CONFLICT);
        }
        formVersionMapper.updateById(new BpmFormVersionDO().setId(version.getId())
                .setStatus(BpmFormVersionStatusEnum.PUBLISHED.getStatus())
                .setSchemaHash(calculateSchemaHash(version))
                .setPublishedBy(userId).setPublishedTime(LocalDateTime.now()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteForm(Long id) {
        BpmFormDO form = validateFormExists(id);
        if (form.getCurrentPublishedVersionId() != null) {
            throw exception(ErrorCodeConstants.FORM_DELETE_FAIL_PUBLISHED);
        }
        List<BpmFormVersionDO> versions = formVersionMapper.selectListByFormId(id);
        if (CollUtil.isNotEmpty(versions)) {
            formVersionMapper.deleteByIds(versions.stream().map(BpmFormVersionDO::getId).toList());
        }
        formMapper.deleteById(id);
    }

    @Override
    public BpmFormDO getForm(Long id) {
        return formMapper.selectById(id);
    }

    @Override
    public BpmFormVersionDO getCurrentFormVersion(Long formId) {
        BpmFormDO form = formMapper.selectById(formId);
        if (form == null) {
            return null;
        }
        Long versionId = form.getCurrentDraftVersionId() != null
                ? form.getCurrentDraftVersionId() : form.getCurrentPublishedVersionId();
        return versionId != null ? fillFormName(formVersionMapper.selectById(versionId)) : null;
    }

    @Override
    public BpmFormVersionDO getPublishedFormVersion(Long formId) {
        BpmFormDO form = formMapper.selectById(formId);
        return form == null || form.getCurrentPublishedVersionId() == null ? null
                : fillFormName(formVersionMapper.selectById(form.getCurrentPublishedVersionId()));
    }

    @Override
    public BpmFormVersionDO getFormVersion(Long versionId) {
        return fillFormName(formVersionMapper.selectById(versionId));
    }

    @Override
    public List<BpmFormVersionDO> getFormVersionList(Long formId) {
        BpmFormDO form = validateFormExists(formId);
        List<BpmFormVersionDO> versions = formVersionMapper.selectListByFormId(formId);
        versions.forEach(version -> version.setFormName(form.getName()));
        return versions;
    }

    @Override
    public List<BpmFormVersionDO> getPublishedFormVersionList() {
        // 流程设计器只允许新建模型选择每张表单“当前发布”的版本。
        // 已经保存到 BPMN formKey 中的旧版本 id 仍可通过 getFormVersion 精确读取，不受这里影响。
        List<BpmFormDO> forms = getFormList().stream()
                .filter(form -> CommonStatusEnum.isEnable(form.getStatus()))
                .filter(form -> form.getCurrentPublishedVersionId() != null)
                .sorted(Comparator.comparing(BpmFormDO::getId).reversed())
                .toList();
        if (CollUtil.isEmpty(forms)) {
            return Collections.emptyList();
        }
        Map<Long, BpmFormVersionDO> versionMap = getFormVersionMap(forms.stream()
                .map(BpmFormDO::getCurrentPublishedVersionId).toList());
        List<BpmFormVersionDO> result = new ArrayList<>();
        for (BpmFormDO form : forms) {
            BpmFormVersionDO version = versionMap.get(form.getCurrentPublishedVersionId());
            if (version != null && BpmFormVersionStatusEnum.PUBLISHED.getStatus().equals(version.getStatus())) {
                result.add(version.setFormName(form.getName()));
            }
        }
        return result;
    }

    @Override
    public Map<Long, BpmFormVersionDO> getFormVersionMap(Collection<Long> versionIds) {
        List<BpmFormVersionDO> versions = formVersionMapper.selectListByIds(versionIds);
        if (CollUtil.isEmpty(versions)) {
            return Collections.emptyMap();
        }
        Map<Long, BpmFormDO> forms = getFormMap(versions.stream().map(BpmFormVersionDO::getFormId).toList());
        Map<Long, BpmFormVersionDO> result = new HashMap<>();
        versions.forEach(version -> {
            BpmFormDO form = forms.get(version.getFormId());
            version.setFormName(form != null ? form.getName() : null);
            result.put(version.getId(), version);
        });
        return result;
    }

    @Override
    public BpmFormVersionDO validatePublishedFormVersion(Long versionId) {
        BpmFormVersionDO version = getFormVersion(versionId);
        if (version == null) {
            throw exception(ErrorCodeConstants.FORM_VERSION_NOT_EXISTS);
        }
        if (!BpmFormVersionStatusEnum.PUBLISHED.getStatus().equals(version.getStatus())) {
            throw exception(ErrorCodeConstants.FORM_VERSION_NOT_PUBLISHED, version.getVersionNo());
        }
        BpmFormDO form = formMapper.selectById(version.getFormId());
        if (form == null) {
            throw exception(ErrorCodeConstants.FORM_NOT_EXISTS);
        }
        if (!CommonStatusEnum.isEnable(form.getStatus())) {
            throw exception(ErrorCodeConstants.FORM_DISABLED, form.getName());
        }
        return version.setFormName(form.getName());
    }

    @Override
    public List<BpmFormDO> getFormList() {
        return formMapper.selectList();
    }

    @Override
    public List<BpmFormDO> getFormList(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return Collections.emptyList();
        }
        return formMapper.selectByIds(ids);
    }

    @Override
    public PageResult<BpmFormDO> getFormPage(BpmFormPageReqVO pageReqVO) {
        return formMapper.selectPage(pageReqVO);
    }

    private BpmFormDO validateFormExists(Long id) {
        BpmFormDO form = formMapper.selectById(id);
        if (form == null) {
            throw exception(ErrorCodeConstants.FORM_NOT_EXISTS);
        }
        return form;
    }

    private void validateRevision(Integer actual, Integer expected) {
        if (!Objects.equals(actual, expected)) {
            throw exception(ErrorCodeConstants.FORM_REVISION_CONFLICT);
        }
    }

    private BpmFormVersionDO buildDraftVersion(Long formId, Integer versionNo, BpmFormSaveReqVO reqVO) {
        return new BpmFormVersionDO().setFormId(formId).setVersionNo(versionNo)
                .setStatus(BpmFormVersionStatusEnum.DRAFT.getStatus())
                .setConf(reqVO.getConf()).setFields(reqVO.getFields());
    }

    private BpmFormVersionDO fillFormName(BpmFormVersionDO version) {
        if (version == null) {
            return null;
        }
        BpmFormDO form = formMapper.selectById(version.getFormId());
        return version.setFormName(form != null ? form.getName() : null);
    }

    private String calculateSchemaHash(BpmFormVersionDO version) {
        try {
            String schema = Objects.toString(version.getConf(), "") + "\n" + JsonUtils.toJsonString(version.getFields());
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(schema.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }

    private void validateActionDefinitions(List<String> fields) {
        Set<String> supportedTypes = Set.of("STRING", "NUMBER", "BOOLEAN", "DATE", "DATETIME", "TIME",
                "ENUM", "ENUM_LIST", "IMAGE", "IMAGE_LIST", "FILE", "FILE_LIST", "OBJECT");
        Set<String> actionKeys = new HashSet<>();
        Map<String, Map<String, Object>> fieldRules = BpmFormSchemaUtils.extractFieldRules(fields);
        for (BpmFormActionDefinition action : BpmFormSchemaUtils.extractActionDefinitions(fields)) {
            String name = Objects.toString(action.getButtonText(), action.getActionKey());
            if (action.getActionKey() == null || action.getActionKey().isBlank()) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, name, "动作编码不能为空");
            }
            if (!actionKeys.add(action.getActionKey())) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, name, "动作编码不能重复");
            }
            if (action.getApiUrl() == null || !(action.getApiUrl().startsWith("http://")
                    || action.getApiUrl().startsWith("https://"))) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, name, "API 地址必须是 HTTP/HTTPS");
            }
            if (action.getOutputKey() == null || action.getOutputKey().isBlank()) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, name, "输出编码不能为空");
            }
            if (!supportedTypes.contains(Objects.toString(action.getOutputDataType(), ""))) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, name, "输出数据类型不支持");
            }
            validateActionInputs(name, action.getInputs(), fieldRules, supportedTypes);
        }
    }

    private void validateActionInputs(String actionName, List<BpmFormActionInputDefinition> inputs,
                                      Map<String, Map<String, Object>> fieldRules, Set<String> supportedTypes) {
        // null 是历史版本兼容模式；新版本设计器会明确保存空数组或输入契约。
        if (inputs == null) {
            return;
        }
        Set<String> inputKeys = new HashSet<>();
        for (BpmFormActionInputDefinition input : inputs) {
            if (input.getInputKey() == null || input.getInputKey().isBlank()) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName, "入参编码不能为空");
            }
            if (!inputKeys.add(input.getInputKey())) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "入参编码不能重复：" + input.getInputKey());
            }
            if (!supportedTypes.contains(Objects.toString(input.getDataType(), ""))) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "入参数据类型不支持：" + input.getInputKey());
            }
            String sourceType = Objects.toString(input.getSourceType(), "");
            if (BpmFormActionInputDefinition.SOURCE_CONSTANT.equals(sourceType)) {
                if (Boolean.TRUE.equals(input.getRequired())
                        && (input.getConstantValue() == null
                        || input.getConstantValue() instanceof String value && value.isBlank())) {
                    throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                            "必填固定值不能为空：" + input.getInputKey());
                }
                continue;
            }
            Map<String, Object> sourceRule = fieldRules.get(input.getSourceField());
            if (sourceRule == null) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "入参来源组件不存在：" + input.getInputKey());
            }
            boolean inputSlot = BpmFormSchemaUtils.TYPE_INPUT_SLOT.equalsIgnoreCase(
                    Objects.toString(sourceRule.get("type"), ""));
            if (BpmFormActionInputDefinition.SOURCE_INPUT_SLOT.equals(sourceType) && !inputSlot) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "入参来源不是输入槽位：" + input.getInputKey());
            }
            if (BpmFormActionInputDefinition.SOURCE_FORM_COMPONENT.equals(sourceType) && inputSlot) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "普通组件入参不能选择输入槽位：" + input.getInputKey());
            }
            if (!BpmFormActionInputDefinition.SOURCE_FORM_COMPONENT.equals(sourceType)
                    && !BpmFormActionInputDefinition.SOURCE_INPUT_SLOT.equals(sourceType)) {
                throw exception(ErrorCodeConstants.FORM_ACTION_CONFIG_INVALID, actionName,
                        "入参来源类型不支持：" + input.getInputKey());
            }
        }
    }

    /**
     * 校验 Field，避免 field 重复
     *
     * @param fields field 数组
     */
    private void validateFields(List<String> fields) {
        if (true) { // TODO 芋艿：兼容 Vue3 工作流：因为采用了新的表单设计器，所以暂时不校验
            return;
        }
        Map<String, String> fieldMap = new HashMap<>(); // key 是 vModel，value 是 label
        for (String field : fields) {
            BpmFormFieldRespDTO fieldDTO = JsonUtils.parseObject(field, BpmFormFieldRespDTO.class);
            Assert.notNull(fieldDTO);
            String oldLabel = fieldMap.put(fieldDTO.getVModel(), fieldDTO.getLabel());
            // 如果不存在，则直接返回
            if (oldLabel == null) {
                continue;
            }
            // 如果存在，则报错
            throw exception(ErrorCodeConstants.FORM_FIELD_REPEAT, oldLabel, fieldDTO.getLabel(), fieldDTO.getVModel());
        }
    }

}
