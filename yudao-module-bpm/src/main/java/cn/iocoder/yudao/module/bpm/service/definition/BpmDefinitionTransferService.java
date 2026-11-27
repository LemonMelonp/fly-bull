package cn.iocoder.yudao.module.bpm.service.definition;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.common.util.validation.ValidationUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionPackageVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionPackageVO.FormSnapshot;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionImportResultVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionImportResultVO.FormMapping;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelFormTypeEnum;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmModelTypeEnum;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import static cn.iocoder.yudao.module.bpm.service.definition.BpmDefinitionPackageSupport.*;

/** 定义级迁移，不迁移运行实例；所有新对象都先落为草稿，整个导入在同一事务中完成。 */
@Service
public class BpmDefinitionTransferService {
    public static final String FORM = "BPM_FORM";
    public static final String MODEL = "BPM_MODEL";
    private static final int MAX_FORMS = 100;
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final List<String> WARNINGS = List.of(
            "仅迁移定义，不包含流程实例、审批记录、图片/视频文件和业务数据。",
            "字段标识、组件类型、校验、事件和表达式原样保留；仅导入可信来源的配置包。",
            "自定义组件代码、业务路由、接口、子流程及字典不会自动安装，请在目标环境核对。",
            "人员、角色、部门、岗位、分类及外部地址需重新核对；导入模型的管理人设为当前用户。",
            "每个被引用的源表单版本创建独立的新表单草稿（不恢复版本历史）；先检查并发布表单，再发布模型。");
    @Resource private BpmFormService formService;
    @Resource private BpmModelService modelService;

    @Transactional(readOnly = true)
    public BpmDefinitionPackageVO exportForm(Long id, Long versionId) {
        BpmFormDO form = formService.getForm(id);
        require(form != null, "表单不存在或无权访问");
        BpmFormVersionDO version = versionId == null ? formService.getCurrentFormVersion(id)
                : formService.getFormVersion(versionId);
        require(version != null && Objects.equals(version.getFormId(), id), "所选版本不属于此表单或已失效");
        BpmDefinitionPackageVO result = new BpmDefinitionPackageVO();
        result.setKind(FORM);
        appendForms(result, Set.of(version.getId()));
        return finishExport(result);
    }

    @Transactional(readOnly = true)
    public BpmDefinitionPackageVO exportModel(String id) {
        BpmDefinitionPackageVO result = new BpmDefinitionPackageVO();
        result.setKind(MODEL);
        result.setModel(modelService.exportModel(id));
        appendForms(result, modelReferences(result.getModel()));
        return finishExport(result);
    }

    private BpmDefinitionPackageVO finishExport(BpmDefinitionPackageVO result) {
        result.setWarnings(WARNINGS);
        validatePackage(result, result.getKind());
        return result;
    }

    private void appendForms(BpmDefinitionPackageVO result, Set<Long> versionIds) {
        Set<Long> visited = new LinkedHashSet<>();
        Deque<Long> pending = new ArrayDeque<>(versionIds);
        while (!pending.isEmpty()) {
            Long id = pending.removeFirst();
            if (!visited.add(id)) continue;
            require(visited.size() <= MAX_FORMS, "依赖表单版本超过 " + MAX_FORMS + " 个");
            BpmFormVersionDO version = formService.getFormVersion(id);
            require(version != null, "引用的表单版本 " + id + " 不存在或无权访问");
            BpmFormDO root = formService.getForm(version.getFormId());
            require(root != null, "引用的表单不存在或无权访问");
            BpmFormSaveReqVO form = new BpmFormSaveReqVO();
            form.setName(version.getFormName() == null ? root.getName() : version.getFormName());
            form.setRemark(root.getRemark());
            form.setStatus(root.getStatus());
            form.setConf(version.getConf());
            form.setFields(version.getFields());
            FormSnapshot snapshot = new FormSnapshot();
            snapshot.setSourceFormId(root.getId());
            snapshot.setSourceVersionId(id);
            snapshot.setSourceVersionNo(version.getVersionNo());
            snapshot.setSourceStatus(version.getStatus());
            snapshot.setForm(form);
            result.getForms().add(snapshot);
            pending.addAll(references(JsonUtils.toJsonString(form)));
        }
    }

    /** 不读取源环境数据库 ID。来源编号只是包内映射键，不能用于覆盖或绑定目标环境旧对象。 */
    @Transactional(rollbackFor = Exception.class)
    public BpmDefinitionImportResultVO importPackage(BpmDefinitionPackageVO input, String kind, Long userId) {
        validatePackage(input, kind);
        // 防止对调用者对象的副作用；输入中的 id/revision 会在创建前被丢弃。
        BpmDefinitionPackageVO data = JsonUtils.parseObject(JsonUtils.toJsonString(input), BpmDefinitionPackageVO.class);
        BpmDefinitionImportResultVO result = new BpmDefinitionImportResultVO();
        result.setWarnings(WARNINGS);
        Map<Long, Long> mapping = new LinkedHashMap<>();
        List<BpmFormSaveReqVO> newForms = new ArrayList<>();
        for (FormSnapshot snapshot : data.getForms()) {
            BpmFormSaveReqVO form = BeanUtils.toBean(snapshot.getForm(), BpmFormSaveReqVO.class);
            form.setId(null);
            form.setRevision(null);
            Long id = formService.createForm(form);
            BpmFormVersionDO draft = formService.getCurrentFormVersion(id);
            require(draft != null && Objects.equals(draft.getStatus(), 0), "新表单草稿创建失败");
            mapping.put(snapshot.getSourceVersionId(), draft.getId());
            FormMapping entry = new FormMapping();
            entry.setSourceVersionId(snapshot.getSourceVersionId());
            entry.setFormId(id);
            entry.setVersionId(draft.getId());
            entry.setName(form.getName());
            result.getForms().add(entry);
            form.setId(id);
            form.setRevision(0);
            newForms.add(form);
        }
        // 两阶段创建后再重写，允许表单相互引用；只更新本事务刚创建的草稿。
        for (BpmFormSaveReqVO form : newForms) {
            BpmFormSaveReqVO rewritten = JsonUtils.parseObject(rewriteJson(JsonUtils.toJsonString(form), mapping), BpmFormSaveReqVO.class);
            if (!Objects.equals(rewritten.getConf(), form.getConf()) || !Objects.equals(rewritten.getFields(), form.getFields())) {
                formService.updateForm(rewritten);
            }
        }
        if (MODEL.equals(kind)) {
            BpmModelSaveReqVO model = JsonUtils.parseObject(
                    rewriteJson(JsonUtils.toJsonString(data.getModel()), mapping), BpmModelSaveReqVO.class);
            model.setId(null);
            model.setManagerUserIds(Collections.singletonList(userId));
            if (Objects.equals(model.getFormType(), BpmModelFormTypeEnum.NORMAL.getType()) && model.getFormId() != null) {
                model.setFormId(mapping.get(model.getFormId()));
            }
            if (Objects.equals(model.getType(), BpmModelTypeEnum.BPMN.getType())) {
                model.setBpmnXml(rewriteXml(model.getBpmnXml(), mapping, model.getKey(), model.getName()));
            }
            ValidationUtils.validate(model);
            result.setModelId(modelService.importModel(model));
        }
        return result;
    }

    private void validatePackage(BpmDefinitionPackageVO data, String kind) {
        require(data != null && Objects.equals(data.getFormatVersion(), 1), "不支持的配置包版本");
        require(Objects.equals(kind, data.getKind()) && (FORM.equals(kind) || MODEL.equals(kind)), "配置包类型不正确");
        require(JsonUtils.toJsonString(data).getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_BYTES,
                "文件不能超过 10MB");
        require(data.getForms() != null && data.getForms().size() <= MAX_FORMS, "表单版本数量不能超过 100");
        require(!FORM.equals(kind) || (data.getModel() == null && !data.getForms().isEmpty()), "表单包缺少表单或混入模型");
        Set<Long> ids = new LinkedHashSet<>();
        Set<Long> needed = new LinkedHashSet<>();
        for (FormSnapshot snapshot : data.getForms()) {
            require(snapshot != null && snapshot.getSourceVersionId() != null && snapshot.getSourceVersionId() > 0,
                    "缺少有效的源版本编号");
            require(ids.add(snapshot.getSourceVersionId()), "源版本编号重复");
            BpmFormSaveReqVO form = snapshot.getForm();
            require(form != null, "缺少表单定义");
            ValidationUtils.validate(form);
            require(!form.getName().isBlank(), "表单名称不能为空");
            require(Objects.equals(form.getStatus(), 0) || Objects.equals(form.getStatus(), 1), "表单状态无效");
            require(parseJson(form.getConf()).isObject(), "表单配置必须是 JSON 对象");
            for (String field : form.getFields()) {
                require(field != null && parseJson(field).isObject(), "表单组件必须是 JSON 对象");
            }
            needed.addAll(references(JsonUtils.toJsonString(form)));
        }
        if (MODEL.equals(kind)) {
            require(data.getModel() != null, "缺少模型定义");
            BpmModelSaveReqVO model = data.getModel();
            require(model.getKey() != null && ValidationUtils.isXmlNCName(model.getKey()), "流程标识必须是合法 XML 标识");
            require(model.getName() != null && !model.getName().isBlank(), "流程名称不能为空");
            require(Objects.equals(model.getFormType(), 10) || Objects.equals(model.getFormType(), 20), "模型表单类型无效");
            needed.addAll(modelReferences(model));
        }
        needed.removeAll(ids);
        require(needed.isEmpty(), "缺少依赖表单版本快照：" + needed);
    }

    private Set<Long> modelReferences(BpmModelSaveReqVO model) {
        Set<Long> ids = references(JsonUtils.toJsonString(model));
        if (Objects.equals(model.getFormType(), BpmModelFormTypeEnum.NORMAL.getType()) && model.getFormId() != null) {
            ids.add(model.getFormId());
        }
        if (Objects.equals(model.getType(), BpmModelTypeEnum.BPMN.getType())) ids.addAll(xmlReferences(model.getBpmnXml()));
        else require(Objects.equals(model.getType(), BpmModelTypeEnum.SIMPLE.getType()) && model.getSimpleModel() != null,
                "模型类型无效或缺少设计数据");
        return ids;
    }
}
