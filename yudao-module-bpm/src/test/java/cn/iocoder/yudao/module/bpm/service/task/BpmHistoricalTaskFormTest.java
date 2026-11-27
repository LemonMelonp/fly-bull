package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionStateRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.UserTask;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_FORM_HISTORY;
import static cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmHistoricalTaskFormTest {
    private BpmTaskServiceImpl service;
    private BpmFormService forms;
    private BpmTaskActionService actions;
    private BpmStyleAssignmentService assignments;
    private BpmnModel model;
    private BpmFormInputBinding binding;
    private HistoricTaskInstance viewed;
    private HistoricTaskInstance source;
    private BpmTaskRespVO response;

    @BeforeEach
    void setup() {
        service = new BpmTaskServiceImpl();
        forms = mock(BpmFormService.class);
        actions = mock(BpmTaskActionService.class);
        assignments = mock(BpmStyleAssignmentService.class);
        when(assignments.aggregateHistoric(any(), anyList(), any())).thenReturn(null);
        var definitions = mock(BpmProcessDefinitionService.class);
        ReflectionTestUtils.setField(service, "formService", forms);
        ReflectionTestUtils.setField(service, "bpmProcessDefinitionService", definitions);
        ReflectionTestUtils.setField(service, "taskActionService", actions);
        ReflectionTestUtils.setField(service, "styleAssignmentService", assignments);
        model = new BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        process.setId("process");
        model.addProcess(process);
        when(definitions.getProcessDefinitionBpmnModel("definition")).thenReturn(model);
        when(forms.getFormVersionMap(anyCollection())).thenReturn(Map.of(101L,
                new BpmFormVersionDO().setId(101L).setFields(List.of(
                        "{\"type\":\"UploadImgs\",\"field\":\"images\",\"props\":{\"limit\":10}}"))));
        viewed = task("viewed", "review", "102", 2000, 3000, Map.of("note", "saved"));
        source = task("source", "output", "101", 1000, 2000, Map.of("images", List.of("original.png")));
        binding = new BpmFormInputBinding();
        binding.setTargetField("input");
        binding.setSourceNodeKey("output");
        binding.setSourceFormVersionId(101L);
        binding.setSourceField("images");
        bind("review", binding);
        response = new BpmTaskRespVO().setId("viewed")
                .setFormFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"input\",\"title\":\"reference\"}"))
                .setFormVariables(new HashMap<>(Map.of("note", "saved")));
    }

    @Test
    void freezesVisibleInputSlotsAndUnfinishedReviewWithoutSubmittingBusinessVariables() {
        service = spy(service);
        var running = mock(org.flowable.task.api.Task.class);
        when(running.getId()).thenReturn("viewed");
        when(running.getProcessInstanceId()).thenReturn("process");
        when(running.getTaskDefinitionKey()).thenReturn("review");
        when(running.getFormKey()).thenReturn("102");
        var engineTasks = mock(org.flowable.engine.TaskService.class);
        ReflectionTestUtils.setField(service, "taskService", engineTasks);
        doReturn(running).when(service).validateTask(7L, "viewed");
        response.setFormFields(List.of(
                "{\"type\":\"UploadImgs\",\"field\":\"input\"}",
                "{\"type\":\"ClothingAiImageReview\",\"field\":\"reviewResult\"}"));
        response.setInputSlotValues(Map.of("input", List.of("reviewed.png")));
        response.getFormVariables().put("input", List.of("reviewed.png"));
        doReturn(response).when(service).getTodoTask(7L, "viewed", "process");
        String richReason = "<p><strong>重新调整</strong><img src=\"https://example.com/note.png\"></p>";
        var review = Map.of("styles", List.of(Map.of("id", "style-1", "status", "PENDING")));
        service.saveTaskFormHistory(7L, "viewed", Map.of("reviewResult", review,
                "input", List.of("forged.png"), "unrelated", "ignored", SNAPSHOT_VARIABLE, "forged"), richReason);
        var capture = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(engineTasks).setVariableLocal(eq("viewed"), eq(TASK_FORM_HISTORY), capture.capture());
        Map<?, ?> frozen = JsonUtils.parseObject((String) capture.getValue(), Map.class);
        Map<?, ?> values = (Map<?, ?>) frozen.get("variables");
        assertEquals(List.of("reviewed.png"), values.get("input"));
        assertEquals(review, values.get("reviewResult"));
        assertFalse(values.containsKey("unrelated"));
        assertFalse(values.containsKey(SNAPSHOT_VARIABLE));
        when(viewed.getTaskLocalVariables()).thenReturn(Map.of(TASK_FORM_HISTORY, capture.getValue()));
        response.setReason("退回原因");
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(richReason, response.getFormHistoryReason());
        assertEquals("退回原因", response.getReason());
        assertEquals(values, response.getFormVariables());
        verifyNoMoreInteractions(engineTasks);
        verifyNoInteractions(actions, assignments);
    }

    @Test
    void restoresFrozenHistoryWithoutBindingsAndDoesNotReadChangedUpstream() {
        model.getMainProcess().removeFlowElement("review");
        when(viewed.getTaskLocalVariables()).thenReturn(Map.of(TASK_FORM_HISTORY, historySnapshot("viewed", "102")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(List.of("reviewed.png"), response.getFormVariables().get("input"));
        assertEquals("<p><b>历史意见</b></p>", response.getFormHistoryReason());
        verifyNoInteractions(forms, actions, assignments);
    }

    @Test
    void ignoresHistoryFromAnotherTaskOrFormVersion() {
        when(viewed.getTaskLocalVariables()).thenReturn(Map.of(TASK_FORM_HISTORY, historySnapshot("another", "102")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(List.of("original.png"), response.getFormVariables().get("input"));
        assertNull(response.getFormHistoryReason());
        when(viewed.getTaskLocalVariables()).thenReturn(Map.of(TASK_FORM_HISTORY, historySnapshot("viewed", "999")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertNull(response.getFormHistoryReason());
    }

    @Test
    void historyStorageIsHiddenFromNormalTaskAndProcessFormVariables() {
        var variables = new HashMap<String, Object>(Map.of(TASK_FORM_HISTORY, "private", "field", "visible"));
        assertEquals(Map.of("field", "visible"), cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils
                .filterTaskFormVariable(new HashMap<>(variables)));
        assertEquals(Map.of("field", "visible"), cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils
                .filterProcessInstanceFormVariable(new HashMap<>(variables)));
    }

    private String historySnapshot(String id, String formKey) {
        return JsonUtils.toJsonString(Map.of("taskId", id, "processInstanceId", "process", "nodeKey", "review",
                "formKey", formKey, "fields", response.getFormFields(), "variables", Map.of("input", List.of("reviewed.png")),
                "slots", Map.of("input", List.of("reviewed.png")), "reason", "<p><b>历史意见</b></p>"));
    }

    @Test
    void restoresComponentAndDoesNotReadFutureRoundOrAnotherProcess() {
        var future = task("future", "output", "101", 4000, 5000, Map.of("images", List.of("future.png")));
        var otherProcess = task("other", "output", "101", 2200, 2500, Map.of("images", List.of("other.png")));
        when(otherProcess.getProcessInstanceId()).thenReturn("another-process");
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed, future, otherProcess));
        Map<?, ?> rule = JsonUtils.parseObject(response.getFormFields().get(0), Map.class);
        assertEquals("UploadImgs", rule.get("type"));
        assertEquals("input", rule.get("field"));
        assertEquals(true, ((Map<?, ?>) rule.get("props")).get("disabled"));
        assertEquals(true, ((Map<?, ?>) rule.get("props")).get("readonly"));
        assertEquals(List.of("original.png"), response.getFormVariables().get("input"));
        assertEquals("saved", response.getFormVariables().get("note"));
        verifyNoInteractions(actions);
    }

    @Test
    void prefersTheViewedTasksOwnApprovedSnapshot() {
        String snapshot = snapshot(viewed, "input", Map.of("styles", List.of(Map.of("id", "frozen"))));
        when(viewed.getTaskLocalVariables()).thenReturn(Map.of(SNAPSHOT_VARIABLE, snapshot));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(Map.of("styles", List.of(Map.of("id", "frozen"))), response.getInputSlotValues().get("input"));
        verify(assignments, never()).aggregateHistoric(any(), anyList(), any());
        verifyNoInteractions(actions);
    }

    @Test
    void preservesLegacySavedSlotValuesIncludingExplicitNull() {
        Map<String, Object> locals = new HashMap<>();
        locals.put("input", null);
        when(viewed.getTaskLocalVariables()).thenReturn(locals);
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertTrue(response.getInputSlotValues().containsKey("input"));
        assertNull(response.getInputSlotValues().get("input"));
        verify(assignments, never()).aggregateHistoric(any(), anyList(), any());
        verifyNoInteractions(actions);
    }

    @Test
    void restoresAnArchivedApprovedOutputWithItsOriginalComponent() {
        binding.setSourceField(OUTPUT_FIELD);
        bind("review", binding);
        var value = Map.of("items", List.of(Map.of("styleId", "s1", "retouchedImages", List.of("old.png"))));
        String snapshot = snapshot(source, "images", value);
        when(source.getTaskLocalVariables()).thenReturn(Map.of(SNAPSHOT_VARIABLE, snapshot));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(value, response.getInputSlotValues().get("input"));
        assertEquals("ClothingRetouchSubmission", JsonUtils.parseObject(response.getFormFields().get(0), Map.class).get("type"));
    }

    @Test
    void restoresActionOutputByHistoricalTaskIdWithoutInjectingRuntimeActions() {
        binding.setSourceType(BpmFormInputBinding.SOURCE_NODE_ACTION_OUTPUT);
        binding.setSourceActionKey("generate");
        binding.setSourceOutputKey("images");
        binding.setTargetDataType("IMAGE_LIST");
        bind("review", binding);
        when(actions.getState("source", "generate")).thenReturn(new BpmTaskActionStateRespVO()
                .setOutputs(Map.of("images", List.of("historic-result.png"))));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(List.of("historic-result.png"), response.getFormVariables().get("input"));
        assertEquals("UploadImgs", JsonUtils.parseObject(response.getFormFields().get(0), Map.class).get("type"));
        verify(actions).getState("source", "generate");
        verifyNoMoreInteractions(actions);
        assertFalse(response.getFormFields().get(0).contains("taskId"));
    }

    @Test
    void restoresCurrentActionOutputFromTheViewedTaskNotNextTodo() {
        binding.setSourceType(BpmFormInputBinding.SOURCE_CURRENT_ACTION_OUTPUT);
        binding.setSourceFormVersionId(102L);
        binding.setSourceNodeKey("review");
        binding.setSourceActionKey("generate");
        binding.setSourceOutputKey("result");
        bind("review", binding);
        when(actions.getState("viewed", "generate")).thenReturn(new BpmTaskActionStateRespVO()
                .setOutputs(Map.of("result", "historic-result")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals("historic-result", response.getFormVariables().get("input"));
        verify(actions).getState("viewed", "generate");
    }

    @Test
    void cannotFallBackToAnOlderFormVersionAfterTheSourceVersionChanged() {
        var changed = task("changed", "output", "103", 2100, 2500, Map.of("images", List.of("wrong-version.png")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, changed, viewed));
        assertNull(response.getInputSlotValues().get("input"));
    }

    @Test
    void restoresReferencesThroughAnIntermediateHistoricalInputSlot() {
        var upstream = task("upload", "upload", "99", 100, 900, Map.of("uploaded", List.of("original.png")));
        when(source.getTaskLocalVariables()).thenReturn(Map.of());
        var upstreamBinding = new BpmFormInputBinding();
        upstreamBinding.setTargetField("images");
        upstreamBinding.setSourceNodeKey("upload");
        upstreamBinding.setSourceFormVersionId(99L);
        upstreamBinding.setSourceField("uploaded");
        bind("output", upstreamBinding);
        service.populateHistoricTaskForm(viewed, response, List.of(upstream, source, viewed));
        assertEquals(List.of("original.png"), response.getInputSlotValues().get("input"));
    }

    @Test
    void usesHistoricalMultiAssigneeAggregateInsteadOfTheLastPersonsLocalResult() {
        when(assignments.aggregateHistoric(source, List.of(source, viewed), viewed.getEndTime()))
                .thenReturn(Map.of("images", List.of("person-1.png", "person-2.png")));
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertEquals(List.of("person-1.png", "person-2.png"), response.getInputSlotValues().get("input"));
    }

    @Test
    void prefersApprovedSourceOverLaterCancelledOrSignTask() {
        when(source.getTaskLocalVariables()).thenReturn(Map.of("images", List.of("approved.png"),
                TASK_VARIABLE_STATUS, BpmTaskStatusEnum.APPROVE.getStatus()));
        var cancelled = task("cancelled", "output", "101", 1500, 2200,
                Map.of("images", List.of("unapproved.png"), TASK_VARIABLE_STATUS, BpmTaskStatusEnum.CANCEL.getStatus()));
        service.populateHistoricTaskForm(viewed, response, List.of(source, cancelled, viewed));
        assertEquals(List.of("approved.png"), response.getInputSlotValues().get("input"));
    }

    @Test
    void scopesHistoricalInputsUsingTheOriginalTasksBatch() {
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        verify(assignments).scopeHistoricForm(eq(viewed), any(BpmFormVersionDO.class),
                same(response.getFormVariables()), same(response.getInputSlotValues()));
    }

    @Test
    void leavesRunningTaskFormsUntouched() {
        when(viewed.getEndTime()).thenReturn(null);
        service.populateHistoricTaskForm(viewed, response, List.of(source, viewed));
        assertTrue(response.getFormFields().get(0).contains("FormInputSlot"));
        assertNull(response.getInputSlotValues());
        verifyNoInteractions(forms, actions, assignments);
    }

    private HistoricTaskInstance task(String id, String node, String formKey, long start, long end,
                                      Map<String, Object> values) {
        var task = mock(HistoricTaskInstance.class);
        when(task.getId()).thenReturn(id);
        when(task.getProcessInstanceId()).thenReturn("process");
        when(task.getProcessDefinitionId()).thenReturn("definition");
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getFormKey()).thenReturn(formKey);
        when(task.getCreateTime()).thenReturn(new Date(start));
        when(task.getEndTime()).thenReturn(new Date(end));
        when(task.getTaskLocalVariables()).thenReturn(values);
        return task;
    }

    private void bind(String nodeKey, BpmFormInputBinding binding) {
        model.getMainProcess().removeFlowElement(nodeKey);
        var node = new UserTask();
        node.setId(nodeKey);
        var attribute = new ExtensionAttribute(USER_TASK_FORM_INPUT_BINDINGS, JsonUtils.toJsonString(List.of(binding)));
        attribute.setNamespace(NAMESPACE);
        node.addAttribute(attribute);
        model.getMainProcess().addFlowElement(node);
    }

    private String snapshot(HistoricTaskInstance task, String sourceField, Object value) {
        return JsonUtils.toJsonString(Map.of("taskId", task.getId(), "nodeKey", task.getTaskDefinitionKey(),
                "formKey", task.getFormKey(), "sourceField", sourceField, "value", value));
    }
}
