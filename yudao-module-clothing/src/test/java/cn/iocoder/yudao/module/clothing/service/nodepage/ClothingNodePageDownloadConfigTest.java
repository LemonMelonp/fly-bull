package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.flowable.bpmn.model.*;
import org.flowable.engine.repository.Model;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageDownloadConfigTest {
    @InjectMocks private ClothingNodePageMenuService service;
    @Mock private MenuService menus;
    @Mock private PermissionService permissions;
    @Mock private BpmFormService forms;
    private AutoCloseable mocks;
    private Model model;
    private static final String FIELD = "416bb13d-94e0-49b2-b8bb-9ab5b8e97773";
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        model = mock(Model.class); when(model.getId()).thenReturn("model"); when(model.getKey()).thenReturn("clothing_new_product");
        when(menus.getMenuList()).thenReturn(List.of());
        when(menus.getMenu(1L)).thenReturn(new MenuDO().setId(1L).setType(1).setStatus(0));
        when(permissions.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(true);
    }
    @AfterEach void cleanup() throws Exception { mocks.close(); }
    private BpmnModel bpmn(String formKey) { return bpmn(formKey, "MINE"); }
    private BpmnModel bpmn(String formKey, String scope) {
        var config = ClothingNodePageConfigTest.config("download").setShowDownload(true)
                .setDownloadNodeKey("review").setDownloadField(FIELD).setDownloadScope(scope);
        var bpmn = ClothingNodePageConfigTest.model("work", config);
        var review = new UserTask(); review.setId("review"); review.setFormKey(formKey);
        bpmn.getMainProcess().addFlowElement(review);
        var target = (FlowNode) bpmn.getMainProcess().getFlowElement("work");
        if ("TASK".equals(scope))
            BpmnModelUtils.addCandidateElements(BpmTaskCandidateStrategyEnum.FORM_USER.getStrategy(), "publishAssignee", target);
        var flow = new SequenceFlow(); flow.setSourceFlowElement(review); target.getIncomingFlows().add(flow);
        return bpmn;
    }
    private BpmFormVersionDO form(String type) {
        return new BpmFormVersionDO().setId(12L).setFields(List.of(
                "{\"type\":\"collapse\",\"control\":[{\"rule\":[{\"type\":\"" + type + "\",\"field\":\"" + FIELD + "\"}]}]}"));
    }
    @Test void acceptsWholeTaskForExplicitFormUserSingleTask() {
        for (String type : List.of("ClothingRetouchSubmission", "ClothingAiImageReview")) {
            when(forms.validatePublishedFormVersion(12L)).thenReturn(form(type));
            assertDoesNotThrow(() -> service.validate(7L, model, bpmn("12", "TASK")));
        }
    }
    @Test void rejectsWholeTaskFromAnotherStageDispatch() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(dispatchForm());
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12", "TASK")));
    }
    @Test void rejectsWholeTaskForMultiInstanceOrMissingFormUserField() {
        var multi = bpmn("12", "TASK");
        ((UserTask) multi.getMainProcess().getFlowElement("work")).setLoopCharacteristics(new MultiInstanceLoopCharacteristics());
        assertThrows(ServiceException.class, () -> service.validate(7L, model, multi));
        var missing = bpmn("12", "TASK");
        missing.getMainProcess().getFlowElement("work").getExtensionElements().remove("candidateParam");
        assertThrows(ServiceException.class, () -> service.validate(7L, model, missing));
        var wrongStrategy = bpmn("12", "TASK");
        wrongStrategy.getMainProcess().getFlowElement("work").getExtensionElements().remove("candidateStrategy");
        assertThrows(ServiceException.class, () -> service.validate(7L, model, wrongStrategy));
        verifyNoInteractions(forms);
    }
    @Test void acceptsNestedAiReviewAndNumericUuidOnTheBoundVersionOnly() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(form("ClothingAiImageReview"));
        assertDoesNotThrow(() -> service.validate(7L, model, bpmn("12")));
        verify(forms).validatePublishedFormVersion(12L);
        verify(forms, never()).getPublishedFormVersion(anyLong());
        verify(menus, never()).createMenu(any());
    }
    @Test void acceptsDispatchComponentWithAnExplicitStyleInputSlot() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(dispatchForm());
        assertDoesNotThrow(() -> service.validate(7L, model, bpmn("12")));
    }
    @Test void acceptsOrSignReviewAndDispatchButNotProportionalDispatch() {
        var sourceModel = bpmn("12");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setCompletionCondition("${ nrOfCompletedInstances > 0 }");
        ((UserTask) sourceModel.getMainProcess().getFlowElement("review")).setLoopCharacteristics(loop);
        for (String type : List.of("ClothingAiImageReview", "ClothingRetouchSubmission")) {
            when(forms.validatePublishedFormVersion(12L)).thenReturn(form(type));
            assertDoesNotThrow(() -> service.validate(7L, model, sourceModel));
        }
        when(forms.validatePublishedFormVersion(12L)).thenReturn(dispatchForm());
        assertDoesNotThrow(() -> service.validate(7L, model, sourceModel));
        loop.setCompletionCondition("${nrOfCompletedInstances/nrOfInstances>=0.5}");
        assertThrows(ServiceException.class, () -> service.validate(7L, model, sourceModel));
        when(forms.validatePublishedFormVersion(12L)).thenReturn(form("ClothingAiImageReview"));
        loop.setCompletionCondition("${nrOfCompletedInstances/nrOfInstances>=0.5}");
        // 普通审核来源原本允许比例完成；本次只扩展分发，不能收紧原有下载能力。
        assertDoesNotThrow(() -> service.validate(7L, model, sourceModel));
    }
    @Test void rejectsDispatchWithoutStyleSlotOrWithParallelSource() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(form("ClothingTaskAssignment"));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12")));
        when(forms.validatePublishedFormVersion(12L)).thenReturn(dispatchForm());
        var sourceModel = bpmn("12");
        ((UserTask)sourceModel.getMainProcess().getFlowElement("review"))
                .setLoopCharacteristics(new MultiInstanceLoopCharacteristics());
        assertThrows(ServiceException.class, () -> service.validate(7L, model, sourceModel));
    }
    @Test void acceptsSequentialDispatchOnlyWhenTheWholeRoundCompletes() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(dispatchForm());
        var sourceModel = bpmn("12");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setSequential(true);
        ((UserTask) sourceModel.getMainProcess().getFlowElement("review")).setLoopCharacteristics(loop);
        for (String condition : new String[] {null, "", "${ nrOfCompletedInstances >= nrOfInstances }",
                "${nrOfCompletedInstances/nrOfInstances>=1}"}) {
            loop.setCompletionCondition(condition);
            assertDoesNotThrow(() -> service.validate(7L, model, sourceModel));
        }
        for (String condition : List.of("${nrOfCompletedInstances>0}", "${nrOfCompletedInstances/nrOfInstances>=0.5}")) {
            loop.setCompletionCondition(condition);
            assertThrows(ServiceException.class, () -> service.validate(7L, model, sourceModel));
        }
    }
    private BpmFormVersionDO dispatchForm() {
        return new BpmFormVersionDO().setId(12L).setFields(List.of(
                "{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                "{\"type\":\"ClothingTaskAssignment\",\"field\":\"" + FIELD
                        + "\",\"props\":{\"styleSourceField\":\"source\"}}"));
    }
    @Test void acceptsRetouchSubmissionCaseInsensitively() {
        when(forms.validatePublishedFormVersion(12L)).thenReturn(form("clothingretouchsubmission"));
        assertDoesNotThrow(() -> service.validate(7L, model, bpmn("12")));
    }
    @Test void rejectsMissingFieldOrUnsupportedComponentBeforePublishing() {
        for (String type : List.of("FormInputSlot", "ClothingAiImageGenerator", "input")) {
            when(forms.validatePublishedFormVersion(12L)).thenReturn(form(type));
            assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12")));
        }
        when(forms.validatePublishedFormVersion(12L)).thenReturn(new BpmFormVersionDO().setId(12L).setFields(List.of()));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12")));
        verify(menus, never()).createMenu(any());
    }
    @Test void rejectsUnboundOrInvalidVersionWithoutLookingUpAnotherVersion() {
        for (String key : new String[] { null, "", "form-name", "0", "-1" })
            assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn(key)));
        verifyNoInteractions(forms);
    }
    @Test void rejectsMissingOrUnpublishedBoundVersion() {
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12")));
        when(forms.validatePublishedFormVersion(12L)).thenThrow(new ServiceException(999, "版本未发布"));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn("12")));
    }
    @Test void downloadDisabledDoesNotRequireAnySourceForm() {
        var bpmn = ClothingNodePageConfigTest.model("work", ClothingNodePageConfigTest.config("download"));
        assertDoesNotThrow(() -> service.validate(7L, model, bpmn));
        verifyNoInteractions(forms);
    }
}
