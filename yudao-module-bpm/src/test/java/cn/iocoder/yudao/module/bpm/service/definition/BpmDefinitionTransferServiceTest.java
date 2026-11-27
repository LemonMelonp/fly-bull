package cn.iocoder.yudao.module.bpm.service.definition;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.test.core.ut.BaseMockitoUnitTest;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionPackageVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer.BpmDefinitionPackageVO.FormSnapshot;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmDefinitionTransferServiceTest extends BaseMockitoUnitTest {
    @InjectMocks private BpmDefinitionTransferService service;
    @Mock private BpmFormService forms;
    @Mock private BpmModelService models;

    private static FormSnapshot snapshot(long versionId) {
        BpmFormSaveReqVO form = new BpmFormSaveReqVO();
        form.setName("审核表单"); form.setConf("{}"); form.setFields(List.of()); form.setStatus(0);
        FormSnapshot snapshot = new FormSnapshot();
        snapshot.setSourceFormId(1L); snapshot.setSourceVersionId(versionId); snapshot.setForm(form);
        return snapshot;
    }
    private static BpmDefinitionPackageVO packet(String kind, FormSnapshot... snapshots) {
        BpmDefinitionPackageVO data = new BpmDefinitionPackageVO();
        data.setKind(kind); data.setForms(Arrays.asList(snapshots)); return data;
    }
    private void newDraft(long id, long versionId) {
        BpmFormVersionDO draft = new BpmFormVersionDO();
        draft.setId(versionId); draft.setFormId(id); draft.setStatus(0);
        when(forms.getCurrentFormVersion(id)).thenReturn(draft);
    }

    @Test void importModelMapsExactVersionsAndNeverPublishes() {
        FormSnapshot first = snapshot(11), second = snapshot(12);
        first.getForm().setId(999L); first.getForm().setRevision(99);
        first.getForm().setFields(List.of("{\"type\":\"inputSlot\",\"props\":{\"sourceFormVersionId\":12,\"field\":\"stable_field\"}}"));
        var data = packet("BPM_MODEL", first, second);
        BpmModelSaveReqVO model = new BpmModelSaveReqVO();
        model.setId("old_id"); model.setKey("new_key"); model.setName("新流程");
        model.setType(10); model.setFormType(10); model.setFormId(11L); model.setVisible(true);
        model.setManagerUserIds(List.of(777L)); model.setBpmnXml(BpmDefinitionPackageSupportTest.XML);
        data.setModel(model);
        // 创建参数必须移除输入 id/revision，之后服务才会添加新主键进行第二阶段更新。
        when(forms.createForm(any())).thenAnswer(invocation -> {
            BpmFormSaveReqVO request = invocation.getArgument(0);
            assertNull(request.getId()); assertNull(request.getRevision());
            return request.getFields().isEmpty() ? 102L : 101L;
        });
        newDraft(101, 1001); newDraft(102, 1002);
        when(models.importModel(any())).thenReturn("new_model");
        var result = service.importPackage(data, "BPM_MODEL", 888L);
        assertEquals("new_model", result.getModelId()); assertEquals(2, result.getForms().size());
        ArgumentCaptor<BpmModelSaveReqVO> savedModel = ArgumentCaptor.forClass(BpmModelSaveReqVO.class);
        verify(models).importModel(savedModel.capture());
        assertNull(savedModel.getValue().getId()); assertEquals(1001L, savedModel.getValue().getFormId());
        assertEquals(List.of(888L), savedModel.getValue().getManagerUserIds());
        assertEquals(Set.of(1001L, 1002L), BpmDefinitionPackageSupport.xmlReferences(savedModel.getValue().getBpmnXml()));
        ArgumentCaptor<BpmFormSaveReqVO> updated = ArgumentCaptor.forClass(BpmFormSaveReqVO.class);
        verify(forms).updateForm(updated.capture());
        assertEquals(101L, updated.getValue().getId()); assertEquals(0, updated.getValue().getRevision());
        assertTrue(updated.getValue().getFields().get(0).contains("1002"));
        assertTrue(updated.getValue().getFields().get(0).contains("stable_field"));
        assertEquals(999L, first.getForm().getId()); assertEquals(11L, data.getModel().getFormId());
        verifyNoMoreInteractions(models);
        verify(forms, times(2)).createForm(any()); verify(forms).getCurrentFormVersion(101L);
        verify(forms).getCurrentFormVersion(102L); verifyNoMoreInteractions(forms);
    }

    @Test void badPackagesFailBeforeAnyWrite() {
        var data = packet("BPM_FORM", snapshot(11), snapshot(11));
        assertThrows(ServiceException.class, () -> service.importPackage(data, "BPM_FORM", 1L));
        data.setForms(List.of(snapshot(11)));
        data.getForms().get(0).getForm().setConf("{\"formVersionId\":12}");
        assertThrows(ServiceException.class, () -> service.importPackage(data, "BPM_FORM", 1L));
        data.getForms().get(0).getForm().setConf("broken");
        assertThrows(ServiceException.class, () -> service.importPackage(data, "BPM_FORM", 1L));
        data.setFormatVersion(99);
        assertThrows(ServiceException.class, () -> service.importPackage(data, "BPM_FORM", 1L));
        verifyNoInteractions(forms, models);
    }

    @Test void standaloneOpinionOnlyFormIsValidDraft() {
        var data = packet("BPM_FORM", snapshot(11));
        when(forms.createForm(any())).thenReturn(101L); newDraft(101, 1001);
        var result = service.importPackage(data, "BPM_FORM", 1L);
        assertNull(result.getModelId()); assertEquals(1001L, result.getForms().get(0).getVersionId());
        verifyNoInteractions(models); verify(forms, never()).updateForm(any());
    }

    @Test void exportUsesSelectedHistoricalSnapshotAndIncludesDependencies() {
        var root = new BpmFormDO(); root.setId(1L); root.setName("当前名称"); root.setStatus(0);
        when(forms.getForm(1L)).thenReturn(root);
        var historical = new BpmFormVersionDO(); historical.setId(11L); historical.setFormId(1L);
        historical.setFormName("历史名称"); historical.setVersionNo(1); historical.setStatus(1);
        historical.setConf("{}"); historical.setFields(List.of("{\"type\":\"inputSlot\",\"props\":{\"sourceFormVersionId\":12}}"));
        var dependency = new BpmFormVersionDO(); dependency.setId(12L); dependency.setFormId(1L);
        dependency.setFormName("另一历史版本"); dependency.setVersionNo(2); dependency.setStatus(1);
        dependency.setConf("{}"); dependency.setFields(List.of());
        when(forms.getFormVersion(11L)).thenReturn(historical); when(forms.getFormVersion(12L)).thenReturn(dependency);
        var result = service.exportForm(1L, 11L);
        assertEquals(2, result.getForms().size());
        assertEquals("历史名称", result.getForms().get(0).getForm().getName());
        assertEquals(11L, result.getForms().get(0).getSourceVersionId());
        verify(forms, never()).getCurrentFormVersion(any());
        historical.setFormId(2L);
        assertThrows(ServiceException.class, () -> service.exportForm(1L, 11L));
    }

    @Test void cyclicFormReferencesAreRewrittenAfterBothDraftsExist() {
        var first = snapshot(11); var second = snapshot(12);
        first.getForm().setConf("{\"sourceFormVersionId\":12}");
        second.getForm().setConf("{\"sourceFormVersionId\":11}");
        when(forms.createForm(any())).thenReturn(101L, 102L);
        newDraft(101, 1001); newDraft(102, 1002);
        service.importPackage(packet("BPM_FORM", first, second), "BPM_FORM", 1L);
        ArgumentCaptor<BpmFormSaveReqVO> updates = ArgumentCaptor.forClass(BpmFormSaveReqVO.class);
        verify(forms, times(2)).updateForm(updates.capture());
        assertTrue(updates.getAllValues().get(0).getConf().contains("1002"));
        assertTrue(updates.getAllValues().get(1).getConf().contains("1001"));
        verifyNoInteractions(models);
    }

    @Test void simpleModelWithCustomBusinessFormNeedsNoDynamicFormSnapshot() {
        var model = new BpmModelSaveReqVO();
        model.setKey("simple_launch"); model.setName("业务上新");
        model.setType(20); model.setFormType(20); model.setVisible(true);
        var node = new cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.simple.BpmSimpleModelNodeVO();
        node.setId("start");
        node.setType(cn.iocoder.yudao.module.bpm.enums.definition.BpmSimpleModelNodeTypeEnum.START_NODE.getType());
        model.setSimpleModel(node);
        var data = packet("BPM_MODEL"); data.setModel(model);
        when(models.importModel(any())).thenReturn("simple_model");
        assertEquals("simple_model", service.importPackage(data, "BPM_MODEL", 1L).getModelId());
        verifyNoInteractions(forms);
    }
}
