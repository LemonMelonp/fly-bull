package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import org.flowable.bpmn.model.*;
import org.junit.jupiter.api.*;
import java.util.List;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingNodePageDirectHandleValidatorTest {
    private BpmnModel model;
    private UserTask node;
    private BpmFormService forms;
    @BeforeEach void setup() {
        model = ClothingNodePageConfigTest.model("work", ClothingNodePageConfigTest.config("work").setHandleMode("DIRECT"));
        node = (UserTask) model.getFlowElement("work");
        forms = mock(BpmFormService.class);
    }
    private void validate() { ClothingNodePageDirectHandleValidator.validate(model, "work", forms); }
    private void attribute(String name, String value) {
        ExtensionAttribute attribute = new ExtensionAttribute(); attribute.setName(name);
        attribute.setNamespace(NAMESPACE); attribute.setNamespacePrefix("flowable"); attribute.setValue(value);
        node.addAttribute(attribute);
    }
    @Test void allowsNoFormAndDefaultApproveButton() {
        assertDoesNotThrow(this::validate); verifyNoInteractions(forms);
    }
    @Test void allowsPublishedEmptyForm() {
        node.setFormKey("12");
        when(forms.validatePublishedFormVersion(12L)).thenReturn(new BpmFormVersionDO().setFields(List.of()));
        assertDoesNotThrow(this::validate); verify(forms).validatePublishedFormVersion(12L);
    }
    @Test void rejectsOpinionAndSignature() {
        BpmnModelUtils.addReasonRequire(true, node);
        assertThrows(ServiceException.class, this::validate);
        node.getExtensionElements().remove(REASON_REQUIRE);
        BpmnModelUtils.addSignEnable(true, node);
        assertThrows(ServiceException.class, this::validate);
    }
    @Test void rejectsDisabledApproveButton() {
        ExtensionElement button = new ExtensionElement(); button.setName(BUTTON_SETTING_ELEMENT);
        ExtensionAttribute id = new ExtensionAttribute(); id.setName(BUTTON_SETTING_ELEMENT_ID_ATTRIBUTE); id.setValue("1");
        ExtensionAttribute enabled = new ExtensionAttribute(); enabled.setName(BUTTON_SETTING_ELEMENT_ENABLE_ATTRIBUTE); enabled.setValue("false");
        button.addAttribute(id); button.addAttribute(enabled); node.addExtensionElement(button);
        assertThrows(ServiceException.class, this::validate);
    }
    @Test void rejectsNonemptyFormEvenWhenFieldIsNotRequired() {
        node.setFormKey("12");
        when(forms.validatePublishedFormVersion(12L)).thenReturn(new BpmFormVersionDO().setFields(List.of("{\"type\":\"input\",\"field\":\"name\"}")));
        assertThrows(ServiceException.class, this::validate);
    }
    @Test void rejectsUnpublishedOrInvalidFormReference() {
        node.setFormKey("draft-form"); assertThrows(ServiceException.class, this::validate);
        node.setFormKey("0"); assertThrows(ServiceException.class, this::validate);
        node.setFormKey("12"); assertThrows(ServiceException.class, this::validate);
    }
    @Test void rejectsInputSlotsAndApprovedOutputs() {
        attribute(USER_TASK_FORM_INPUT_BINDINGS, "{\"slot\":{\"sourceNodeId\":\"upstream\"}}");
        assertThrows(ServiceException.class, this::validate);
        node.getAttributes().clear();
        attribute(BpmApprovedStyleOutput.ATTRIBUTE, "{\"enabled\":true,\"sourceField\":\"slot\",\"title\":\"成果\"}");
        assertThrows(ServiceException.class, this::validate);
    }
    @Test void rejectsNextManualAssignmentIncludingThroughGateway() {
        ExclusiveGateway gateway = new ExclusiveGateway(); gateway.setId("gateway");
        UserTask next = new UserTask(); next.setId("next"); next.setName("下一任务");
        model.getMainProcess().addFlowElement(gateway); model.getMainProcess().addFlowElement(next);
        connect(node, gateway, "one"); connect(gateway, next, "two");
        for (var strategy : List.of(BpmTaskCandidateStrategyEnum.APPROVE_USER_SELECT, BpmTaskCandidateStrategyEnum.START_USER_SELECT)) {
            next.getExtensionElements().clear(); BpmnModelUtils.addCandidateElements(strategy.getStrategy(), "", next);
            assertThrows(ServiceException.class, this::validate);
        }
    }
    @Test void rejectsMissingNodeOrDefinition() {
        assertThrows(ServiceException.class, () -> ClothingNodePageDirectHandleValidator.validate(null, "work", forms));
        assertThrows(ServiceException.class, () -> ClothingNodePageDirectHandleValidator.validate(model, "missing", forms));
    }
    private void connect(FlowNode source, FlowNode target, String id) {
        SequenceFlow flow = new SequenceFlow(); flow.setId(id); flow.setSourceRef(source.getId()); flow.setTargetRef(target.getId());
        flow.setSourceFlowElement(source); flow.setTargetFlowElement(target);
        source.getOutgoingFlows().add(flow); target.getIncomingFlows().add(flow); model.getMainProcess().addFlowElement(flow);
    }
}
