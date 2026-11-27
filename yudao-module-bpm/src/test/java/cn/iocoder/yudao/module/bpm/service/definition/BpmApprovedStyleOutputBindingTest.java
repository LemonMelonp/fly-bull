package cn.iocoder.yudao.module.bpm.service.definition;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import org.flowable.bpmn.model.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmApprovedStyleOutputBindingTest {
    private BpmModelServiceImpl service;
    private BpmnModel model;
    private UserTask review;
    private UserTask dispatch;
    private BpmFormVersionDO reviewForm;
    private BpmFormVersionDO dispatchForm;
    @BeforeEach void setup() {
        service = new BpmModelServiceImpl();
        BpmFormService forms = mock(BpmFormService.class);
        ReflectionTestUtils.setField(service, "bpmFormService", forms);
        model = new BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process(); process.setId("test"); model.addProcess(process);
        UserTask upload = node("upload", "100"); review = node("review", "101"); dispatch = node("dispatch", "102");
        process.addFlowElement(upload); process.addFlowElement(review); process.addFlowElement(dispatch);
        link(process, upload, review); link(process, review, dispatch);
        attr(review, ATTRIBUTE, "{\"enabled\":true,\"sourceField\":\"review_input\",\"title\":\"审核通过的款式数据\"}");
        attr(review, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(binding("review_input", "upload", 100L, "upload_styles"))));
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(binding("dispatch_input", "review", 101L, OUTPUT_FIELD))));
        BpmFormVersionDO uploadForm = new BpmFormVersionDO().setId(100L)
                .setFields(List.of("{\"type\":\"ClothingStyleImages\",\"field\":\"upload_styles\"}"));
        reviewForm = form(101L, "review_input", "OBJECT"); dispatchForm = form(102L, "dispatch_input", "OBJECT");
        when(forms.validatePublishedFormVersion(100L)).thenReturn(uploadForm);
        when(forms.validatePublishedFormVersion(101L)).thenReturn(reviewForm);
    }
    @Test void readonlyReviewInputCanPublishAnApprovedOutput() {
        assertDoesNotThrow(() -> validate(review, reviewForm));
        assertDoesNotThrow(() -> validate(dispatch, dispatchForm));
    }
    @Test void disabledReviewOutputCannotBeUsedByDownstream() {
        attr(review, ATTRIBUTE, "{\"enabled\":false}");
        assertThrows(ServiceException.class, () -> validate(dispatch, dispatchForm));
    }
    @Test void outputMustChooseAnExistingMappedObjectSlot() {
        assertThrows(ServiceException.class, () -> validate(review, form(101L, "other_input", "OBJECT")));
        assertThrows(ServiceException.class, () -> validate(review, form(101L, "review_input", "STRING")));
        attr(review, USER_TASK_FORM_INPUT_BINDINGS, "[]");
        assertThrows(ServiceException.class, () -> validate(review, reviewForm));
    }
    @Test void downstreamTypeAndPinnedFormVersionMustMatch() {
        assertThrows(ServiceException.class, () -> validate(dispatch, form(102L, "dispatch_input", "STRING")));
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(binding("dispatch_input", "review", 999L, OUTPUT_FIELD))));
        assertThrows(ServiceException.class, () -> validate(dispatch, dispatchForm));
    }
    @Test void selectingImageReviewCandidatesCannotExportThemAsApprovedStyles() {
        reviewForm.setFields(List.of(reviewForm.getFields().get(0), "{\"type\":\"ClothingAiImageReview\",\"field\":\"selection\"}"));
        assertThrows(ServiceException.class, () -> validate(review, reviewForm));
    }
    @Test void imageReviewComponentMapsToObjectSlotWithoutGenericApprovedOutput() {
        attr(review, ATTRIBUTE, "{\"enabled\":false}");
        reviewForm.setFields(List.of(reviewForm.getFields().get(0),
                "{\"type\":\"ClothingAiImageReview\",\"field\":\"selected_images\"}"));
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(
                binding("dispatch_input", "review", 101L, "selected_images"))));
        assertDoesNotThrow(() -> validate(review, reviewForm));
        assertDoesNotThrow(() -> validate(dispatch, dispatchForm));
        assertThrows(ServiceException.class, () -> validate(dispatch,
                form(102L, "dispatch_input", "STRING")));
        assertThrows(ServiceException.class, () -> validate(dispatch,
                form(102L, "dispatch_input", "IMAGE_LIST")));
    }
    @Test void reviewComponentBindingStillRequiresThePinnedVersionAndExistingField() {
        attr(review, ATTRIBUTE, "{\"enabled\":false}");
        reviewForm.setFields(List.of("{\"type\":\"ClothingAiImageReview\",\"field\":\"selected_images\"}"));
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(
                binding("dispatch_input", "review", 999L, "selected_images"))));
        assertThrows(ServiceException.class, () -> validate(dispatch, dispatchForm));
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(
                binding("dispatch_input", "review", 101L, "missing_field"))));
        assertThrows(ServiceException.class, () -> validate(dispatch, dispatchForm));
    }
    @Test void unchangedUploadMappingRemainsSupported() {
        attr(dispatch, USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(binding("dispatch_input", "upload", 100L, "upload_styles"))));
        assertDoesNotThrow(() -> validate(dispatch, dispatchForm));
    }
    @Test void systemReservedOutputFieldCannotBeAnEditableFormField() {
        assertThrows(ServiceException.class, () -> validate(dispatch,
                new BpmFormVersionDO().setFields(List.of("{\"type\":\"input\",\"field\":\"" + SNAPSHOT_VARIABLE + "\"}"))));
    }
    private void validate(UserTask node, BpmFormVersionDO form) { ReflectionTestUtils.invokeMethod(service, "validateInputSlotBindings", model, node, form); }
    private UserTask node(String id, String formKey) { UserTask node = new UserTask(); node.setId(id); node.setName(id); node.setFormKey(formKey); return node; }
    private void attr(UserTask node, String name, String value) {
        ExtensionAttribute attribute = new ExtensionAttribute(); attribute.setName(name); attribute.setNamespace(NAMESPACE); attribute.setValue(value);
        node.getAttributes().put(name, new ArrayList<>(List.of(attribute)));
    }
    private void link(org.flowable.bpmn.model.Process process, UserTask from, UserTask to) {
        SequenceFlow flow = new SequenceFlow(from.getId(), to.getId()); flow.setId(from.getId() + "_to_" + to.getId());
        flow.setSourceFlowElement(from); flow.setTargetFlowElement(to); from.getOutgoingFlows().add(flow); to.getIncomingFlows().add(flow); process.addFlowElement(flow);
    }
    private BpmFormVersionDO form(Long id, String field, String type) {
        return new BpmFormVersionDO().setId(id).setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"" + field + "\",\"props\":{\"dataType\":\"" + type + "\"}}"));
    }
    private BpmFormInputBinding binding(String target, String source, Long version, String field) {
        BpmFormInputBinding binding = new BpmFormInputBinding(); binding.setTargetField(target); binding.setSourceNodeKey(source);
        binding.setSourceFormVersionId(version); binding.setSourceField(field); binding.setSourceType(BpmFormInputBinding.SOURCE_NODE_COMPONENT);
        return binding;
    }
}
