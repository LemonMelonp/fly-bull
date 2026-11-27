package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实引擎验证审核快照、轮次失效、全员通过门槛及运行时槽位读取。 */
class BpmApprovedStyleOutputServiceTest {
    private static ProcessEngine engine;
    private BpmApprovedStyleOutputService service;
    private BpmnModel model;
    private String instanceId;

    @BeforeAll static void startEngine() {
        StandaloneInMemProcessEngineConfiguration config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:approved_styles_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
    }
    @AfterAll static void closeEngine() { if (engine != null) engine.close(); }
    @BeforeEach void setup() {
        engine.getProcessEngineConfiguration().getClock().setCurrentTime(new Date());
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn" targetNamespace="tests">
                  <process id="approved_styles_test" isExecutable="true">
                    <startEvent id="start"/><sequenceFlow id="f1" sourceRef="start" targetRef="upload"/>
                    <userTask id="upload"/><sequenceFlow id="f2" sourceRef="upload" targetRef="custom_review"/>
                    <userTask id="custom_review" flowable:formKey="101"
                      flowable:approvedStyleOutput='{ "enabled": true, "sourceField": "review_input", "title": "审核通过的款式数据" }'/>
                    <sequenceFlow id="f3" sourceRef="custom_review" targetRef="custom_dispatch"/>
                    <userTask id="custom_dispatch"/><sequenceFlow id="f4" sourceRef="custom_dispatch" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """;
        String deployment = engine.getRepositoryService().createDeployment().addString("styles.bpmn20.xml", xml).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        model = engine.getRepositoryService().getBpmnModel(definition);
        instanceId = engine.getRuntimeService().startProcessInstanceById(definition).getId();
        engine.getTaskService().complete(task("upload").getId());
        service = new BpmApprovedStyleOutputService();
        ReflectionTestUtils.setField(service, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(service, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(service, "runtimeService", engine.getRuntimeService());
    }

    @Test void approvalExportsImmutableSnapshotNotLatestUploadVariables() {
        Map<String, Object> styles = styles("original");
        Task review = task("custom_review");
        Map<String, Object> snapshot = service.prepare(review, model, Map.of("review_input", styles));
        styles.put("styles", List.of(Map.of("id", "tampered")));
        service.save(review, snapshot);
        complete(review, BpmTaskStatusEnum.APPROVE);
        engine.getRuntimeService().setVariable(instanceId, "review_input", styles("new-upload"));
        assertEquals(styles("original"), service.resolve(task("custom_dispatch"), binding(), model));
        assertNull(engine.getRuntimeService().getVariable(instanceId, SNAPSHOT_VARIABLE));
    }

    private void startRetouchHistory(String component) {
        var upload = (org.flowable.bpmn.model.UserTask) model.getFlowElement("upload");
        upload.setFormKey("102");
        var review = (org.flowable.bpmn.model.UserTask) model.getFlowElement("custom_review");
        var attribute = new org.flowable.bpmn.model.ExtensionAttribute();
        attribute.setNamespace(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE);
        attribute.setName(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_FORM_INPUT_BINDINGS);
        attribute.setValue("[{\"targetField\":\"review_input\",\"sourceNodeKey\":\"upload\",\"sourceFormVersionId\":102,\"sourceField\":\"result\"}]");
        review.getAttributes().remove(attribute.getName());
        review.addAttribute(attribute);
        String deployment = engine.getRepositoryService().createDeployment().tenantId("10")
                .addBpmnModel("retouch.bpmn", model).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        instanceId = engine.getRuntimeService().startProcessInstanceById(definition).getId();
        engine.getTaskService().complete(task("upload").getId());
        ReflectionTestUtils.setField(service, "repositoryService", engine.getRepositoryService());
        BpmFormService forms = mock(BpmFormService.class);
        BpmFormVersionDO form = new BpmFormVersionDO();
        form.setFields(List.of("{\"field\":\"result\",\"type\":\"" + component + "\"}"));
        when(forms.getFormVersion(102L)).thenReturn(form);
        ReflectionTestUtils.setField(service, "formService", forms);
    }

    private void saveRetouch() {
        Task review = task("custom_review");
        service.save(review, service.prepare(review, model, Map.of("review_input", Map.of("items",
                List.of(Map.of("styleId", "s1", "styleName", "修图款", "retouchedImages", List.of("https://test/retouched.png")))))));
    }

    @Test void retouchHistoryRequiresCompletedApprovalAndTenantAndSurvivesProcessCompletion() {
        startRetouchHistory("ClothingRetouchSubmission");
        saveRetouch();
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
        complete(task("custom_review"), BpmTaskStatusEnum.APPROVE);
        assertEquals(1, service.approvedRetouchHistory(instanceId, 10L).size());
        assertTrue(service.approvedRetouchHistory(instanceId, 11L).isEmpty());
        engine.getTaskService().complete(task("custom_dispatch").getId());
        assertEquals(1, service.approvedRetouchHistory(instanceId, 10L).size());
    }

    @Test void retouchHistoryRejectsWrongActualComponentDespiteItemsShape() {
        startRetouchHistory("ClothingVideoSubmission");
        saveRetouch(); complete(task("custom_review"), BpmTaskStatusEnum.APPROVE);
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
    }

    @Test void retouchHistoryRejectsInvalidatedSnapshotEvenAfterProcessEnds() {
        startRetouchHistory("ClothingRetouchSubmission");
        saveRetouch(); complete(task("custom_review"), BpmTaskStatusEnum.APPROVE);
        service.invalidateFrom(instanceId, "upload", model);
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
        engine.getTaskService().complete(task("custom_dispatch").getId());
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
    }

    @Test void retouchHistoryRejectsUnapprovedAndMissingSnapshot() {
        startRetouchHistory("ClothingRetouchSubmission");
        saveRetouch(); complete(task("custom_review"), BpmTaskStatusEnum.REJECT);
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
        startRetouchHistory("ClothingRetouchSubmission");
        complete(task("custom_review"), BpmTaskStatusEnum.APPROVE);
        assertTrue(service.approvedRetouchHistory(instanceId, 10L).isEmpty());
    }

    @Test void pendingReviewCannotExportEvenIfSnapshotWasPrepared() {
        Task review = task("custom_review");
        service.save(review, service.prepare(review, model, Map.of("review_input", styles("s1"))));
        assertThrows(ServiceException.class, () -> service.resolve(review, binding(), model));
    }

    @Test void approvedLegacyTaskWithoutSnapshotNeverFallsBackToOriginalUpload() {
        complete(task("custom_review"), BpmTaskStatusEnum.APPROVE);
        engine.getRuntimeService().setVariable(instanceId, "review_input", styles("raw"));
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void returnToReviewOrUpstreamInvalidatesOldOutputAndReapprovalRestoresIt() {
        approve("old");
        Task dispatch = task("custom_dispatch");
        service.invalidateFrom(instanceId, "upload", model);
        assertThrows(ServiceException.class, () -> service.resolve(dispatch, binding(), model));
        advanceClock();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instanceId)
                .moveActivityIdTo("custom_dispatch", "custom_review").changeState();
        approve("new");
        assertEquals(styles("new"), service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void returningOnlyToDispatchDoesNotInvalidateUpstreamReview() {
        approve("s1");
        service.invalidateFrom(instanceId, "custom_dispatch", model);
        assertEquals(styles("s1"), service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void latestRejectedRoundNeverUsesAnEarlierApprovedRound() {
        approve("old");
        advanceClock();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instanceId)
                .moveActivityIdTo("custom_dispatch", "custom_review").changeState();
        complete(task("custom_review"), BpmTaskStatusEnum.REJECT);
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void parallelReviewRequiresEveryReviewerToFinish() {
        org.flowable.bpmn.model.UserTask reviewNode = (org.flowable.bpmn.model.UserTask) model.getFlowElement("custom_review");
        org.flowable.bpmn.model.MultiInstanceLoopCharacteristics loop = new org.flowable.bpmn.model.MultiInstanceLoopCharacteristics();
        loop.setSequential(false); loop.setLoopCardinality("2");
        reviewNode.setLoopCharacteristics(loop);
        String deployment = engine.getRepositoryService().createDeployment().addBpmnModel("parallel.bpmn", model).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        instanceId = engine.getRuntimeService().startProcessInstanceById(definition).getId();
        engine.getTaskService().complete(task("upload").getId());
        List<Task> reviews = engine.getTaskService().createTaskQuery().processInstanceId(instanceId)
                .taskDefinitionKey("custom_review").list();
        assertEquals(2, reviews.size());
        for (Task review : reviews) service.save(review, service.prepare(review, model, Map.of("review_input", styles("s1"))));
        complete(reviews.get(0), BpmTaskStatusEnum.APPROVE);
        assertThrows(ServiceException.class, () -> service.resolve(reviews.get(1), binding(), model));
        complete(reviews.get(1), BpmTaskStatusEnum.APPROVE);
        assertEquals(styles("s1"), service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void terminalRejectionInvalidatesAllConfiguredReviewOutputs() {
        approve("s1");
        service.invalidateAll(instanceId, model);
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void orSignSnapshotAndRuntimeBindingIgnoreAutomaticallyCancelledPeer() {
        startOrSignReview();
        Task winner = approveOrSign("approved");
        var attempts = engine.getHistoryService().createHistoricTaskInstanceQuery()
                .processInstanceId(instanceId).taskDefinitionKey("custom_review").includeTaskLocalVariables()
                .orderByHistoricTaskInstanceStartTime().desc().orderByHistoricTaskInstanceEndTime().desc().list();
        assertEquals(2, attempts.size());
        assertNotEquals(winner.getId(), attempts.get(0).getId());
        assertEquals("MI_END", attempts.get(0).getDeleteReason());
        assertEquals(BpmTaskStatusEnum.CANCEL.getStatus(),
                attempts.get(0).getTaskLocalVariables().get(BpmnVariableConstants.TASK_VARIABLE_STATUS));
        Task consumer = task("custom_dispatch");
        assertEquals(styles("approved"), service.resolve(consumer, binding(), model));
        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", service);
        BpmModelService models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(consumer.getProcessDefinitionId())).thenReturn(model);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        Map<String, Object> values = ReflectionTestUtils.invokeMethod(tasks, "resolveInputSlotValues", consumer, List.of(binding()));
        assertEquals(styles("approved"), values.get("assignment_input"));
    }

    @Test void orSignImageReviewUsesWinnerSelectionInsteadOfCancelledPeer() {
        startOrSignReview();
        configureReviewComponent();
        List<Task> reviews = reviewTasks();
        Task winner = reviews.get(reviews.size() - 1);
        engine.getTaskService().setVariableLocal(winner.getId(), "image_review", reviewValue());
        complete(winner, BpmTaskStatusEnum.APPROVE);
        assertEquals(reviewValue(), service.resolveReviewComponent(task("custom_dispatch"), reviewBinding(), model));
    }

    @Test void orSignReapprovalUsesNewWinnerWithoutReusingInvalidatedSnapshot() {
        startOrSignReview();
        Task original = approveOrSign("old");
        service.invalidateFrom(instanceId, "custom_review", model);
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
        returnToOrSignReview();
        Task winner = approveOrSign("new");
        assertNotEquals(original.getId(), winner.getId());
        assertEquals(styles("new"), service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void orSignRejectedNewRoundCannotReuseOldApproval() {
        startOrSignReview();
        approveOrSign("old");
        returnToOrSignReview();
        complete(reviewTasks().get(0), BpmTaskStatusEnum.REJECT);
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void orSignCancelledNewRoundCannotReuseOldApproval() {
        startOrSignReview();
        approveOrSign("old");
        returnToOrSignReview();
        for (Task review : reviewTasks()) {
            engine.getTaskService().setVariableLocal(review.getId(), BpmnVariableConstants.TASK_VARIABLE_STATUS,
                    BpmTaskStatusEnum.CANCEL.getStatus());
        }
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instanceId)
                .moveActivityIdTo("custom_review", "custom_dispatch").changeState();
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void orSignPendingNewRoundCannotReuseOldApproval() {
        startOrSignReview();
        approveOrSign("old");
        returnToOrSignReview();
        assertThrows(ServiceException.class, () -> service.resolve(reviewTasks().get(0), binding(), model));
    }

    @Test void orSignApprovalWithoutSnapshotCannotFallBackToRawUploads() {
        startOrSignReview();
        complete(reviewTasks().get(0), BpmTaskStatusEnum.APPROVE);
        engine.getRuntimeService().setVariable(instanceId, "review_input", styles("raw"));
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    private void startOrSignReview() {
        var review = (org.flowable.bpmn.model.UserTask) model.getFlowElement("custom_review");
        var loop = new org.flowable.bpmn.model.MultiInstanceLoopCharacteristics();
        loop.setSequential(false);
        loop.setLoopCardinality("2");
        loop.setCompletionCondition("${ nrOfCompletedInstances > 0 }");
        review.setLoopCharacteristics(loop);
        String deployment = engine.getRepositoryService().createDeployment().addBpmnModel("or-sign.bpmn", model).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        instanceId = engine.getRuntimeService().startProcessInstanceById(definition).getId();
        engine.getTaskService().complete(task("upload").getId());
    }

    private List<Task> reviewTasks() {
        return engine.getTaskService().createTaskQuery().processInstanceId(instanceId)
                .taskDefinitionKey("custom_review").orderByTaskId().asc().list();
    }

    private Task approveOrSign(String id) {
        List<Task> reviews = reviewTasks();
        Task winner = reviews.get(reviews.size() - 1);
        for (Task peer : reviews) {
            if (!winner.getId().equals(peer.getId())) {
                engine.getTaskService().setVariableLocal(peer.getId(), BpmnVariableConstants.TASK_VARIABLE_STATUS,
                        BpmTaskStatusEnum.CANCEL.getStatus());
            }
        }
        service.save(winner, service.prepare(winner, model, Map.of("review_input", styles(id))));
        complete(winner, BpmTaskStatusEnum.APPROVE);
        return winner;
    }

    private void returnToOrSignReview() {
        advanceClock();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instanceId)
                .moveActivityIdTo("custom_dispatch", "custom_review").changeState();
    }

    @Test void emptyOrDuplicateStyleIdsCannotBeApproved() {
        Task review = task("custom_review");
        assertThrows(ServiceException.class, () -> service.prepare(review, model, Map.of("review_input", Map.of("styles", List.of()))));
        assertThrows(ServiceException.class, () -> service.prepare(review, model, Map.of("review_input",
                Map.of("styles", List.of(Map.of("id", "s1"), Map.of("id", "s1"))))));
        assertThrows(ServiceException.class, () -> service.prepare(review, model, Map.of()));
    }

    @Test void runtimeBindingReadsApprovedSnapshotAndDisplaysReadonlyStyleImages() {
        approve("s1");
        Task consumer = task("custom_dispatch");
        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", service);
        BpmModelService models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(consumer.getProcessDefinitionId())).thenReturn(model);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        Map<String, Object> values = ReflectionTestUtils.invokeMethod(tasks, "resolveInputSlotValues", consumer, List.of(binding()));
        assertEquals(styles("s1"), values.get("assignment_input"));
        BpmFormService forms = mock(BpmFormService.class);
        when(forms.getFormVersionMap(any())).thenReturn(Map.of(101L, new BpmFormVersionDO().setId(101L)
                .setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"review_input\"}"))));
        ReflectionTestUtils.setField(tasks, "formService", forms);
        BpmFormVersionDO rendered = ReflectionTestUtils.invokeMethod(tasks, "materializeInputSlotFields",
                new BpmFormVersionDO().setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"assignment_input\",\"props\":{\"displayMode\":\"SOURCE_COMPONENT\"}}")), List.of(binding()), values);
        assertTrue(rendered.getFields().get(0).contains("ClothingStyleImages"));
        assertTrue(rendered.getFields().get(0).contains("\"disabled\":true"));
    }

    @Test void retouchApprovalExportsImmutableCompleteItemsAndRuntimeDisplaysReadonlySubmission() {
        Task review = task("custom_review");
        Map<String, Object> value = retouch("s1");
        service.save(review, service.prepare(review, model, Map.of("review_input", value)));
        value.put("items", List.of());
        complete(review, BpmTaskStatusEnum.APPROVE);
        engine.getRuntimeService().setVariable(instanceId, "review_input", retouch("tampered"));
        Task consumer = task("custom_dispatch");
        assertEquals(retouch("s1"), service.resolve(consumer, binding(), model));

        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", service);
        BpmModelService models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(consumer.getProcessDefinitionId())).thenReturn(model);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        Map<String, Object> values = ReflectionTestUtils.invokeMethod(tasks, "resolveInputSlotValues", consumer, List.of(binding()));
        assertEquals(retouch("s1"), values.get("assignment_input"));
        BpmFormService forms = mock(BpmFormService.class);
        when(forms.getFormVersionMap(any())).thenReturn(Map.of());
        ReflectionTestUtils.setField(tasks, "formService", forms);
        BpmFormVersionDO rendered = ReflectionTestUtils.invokeMethod(tasks, "materializeInputSlotFields",
                new BpmFormVersionDO().setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"assignment_input\",\"props\":{\"displayMode\":\"SOURCE_COMPONENT\"}}")),
                List.of(binding()), values);
        assertTrue(rendered.getFields().get(0).contains("ClothingRetouchSubmission"));
        assertTrue(rendered.getFields().get(0).contains("\"readonly\":true"));
        assertTrue(rendered.getFields().get(0).contains("\"defaultExpanded\":true"));
    }

    @Test void retouchSnapshotCannotBeReadBeforeApprovalOrAfterInvalidation() {
        Task review = task("custom_review");
        service.save(review, service.prepare(review, model, Map.of("review_input", retouch("s1"))));
        assertThrows(ServiceException.class, () -> service.resolve(review, binding(), model));
        complete(review, BpmTaskStatusEnum.APPROVE);
        assertEquals(retouch("s1"), service.resolve(task("custom_dispatch"), binding(), model));
        service.invalidateFrom(instanceId, "custom_review", model);
        assertThrows(ServiceException.class, () -> service.resolve(task("custom_dispatch"), binding(), model));
    }

    @Test void retouchOutputRejectsEmptyDuplicateAndIncompleteStyles() {
        Task review = task("custom_review");
        Map<String, Object> valid = retouch("s1");
        List<?> rows = (List<?>) valid.get("items");
        List<Object> invalid = List.of(
                Map.of("items", List.of()),
                Map.of("items", List.of(rows.get(0), rows.get(0))),
                Map.of("items", List.of("invalid")),
                Map.of("items", List.of(Map.of("styleId", "", "styleName", "款式", "retouchedImages", List.of("https://images/1")))),
                Map.of("items", List.of(Map.of("styleId", "s1", "styleName", " ", "retouchedImages", List.of("https://images/1")))),
                Map.of("items", List.of(Map.of("styleId", "s1", "styleName", "款式", "retouchedImages", List.of()))),
                Map.of("items", List.of(Map.of("styleId", "s1", "styleName", "款式", "retouchedImages", List.of("data:image/png;base64,1")))),
                Map.of("items", List.of(Map.of("styleId", "s1", "styleName", "款式", "retouchedImages", List.of("https://images/1", "https://images/1")))),
                Map.of("items", rows, "_uploading", true),
                Map.of("items", rows, "_validationError", "尚未完成"));
        for (Object value : invalid) {
            assertThrows(ServiceException.class, () -> service.prepare(review, model, Map.of("review_input", value)));
        }
    }

    private Map<String, Object> retouch(String id) {
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "items", List.of(Map.of(
                "styleId", id, "styleName", "款式 " + id, "retouchedImages", List.of("https://images/" + id)))));
    }

    @Test void reservedVariablesAreNotAcceptedFromClientOrShownAsFormValues() {
        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        Map<String, Object> filtered = ReflectionTestUtils.invokeMethod(tasks, "removeInputSlotVariables",
                mock(Task.class), Map.of(SNAPSHOT_VARIABLE, "fake", INVALID_TASKS_VARIABLE, "[]", "ordinary", 1));
        assertEquals(Map.of("ordinary", 1), filtered);
        assertTrue(FlowableUtils.filterTaskFormVariable(new HashMap<>(Map.of(SNAPSHOT_VARIABLE, "hidden"))).isEmpty());
        assertTrue(FlowableUtils.filterProcessInstanceFormVariable(new HashMap<>(Map.of(INVALID_TASKS_VARIABLE, "hidden"))).isEmpty());
    }

    @Test void completeReviewComponentExportsMaterialsAndOnlyConfirmedImagesThroughInputBinding() {
        configureReviewComponent();
        Task review = task("custom_review");
        Map<String, Object> value = reviewValue();
        engine.getTaskService().setVariableLocal(review.getId(), "image_review", value);
        complete(review, BpmTaskStatusEnum.APPROVE);
        engine.getRuntimeService().setVariable(instanceId, "image_review", styles("tampered-runtime"));
        Task consumer = task("custom_dispatch");
        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", service);
        BpmModelService models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(consumer.getProcessDefinitionId())).thenReturn(model);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        Map<String, Object> values = ReflectionTestUtils.invokeMethod(tasks, "resolveInputSlotValues", consumer, List.of(reviewBinding()));
        assertEquals(value, values.get("assignment_input"));
        BpmFormInputBinding wrongVersion = reviewBinding();
        wrongVersion.setSourceFormVersionId(999L);
        assertThrows(ServiceException.class, () -> service.resolveReviewComponent(consumer, wrongVersion, model));
    }

    @Test void returnedReviewComponentWithoutGenericOutputConfigurationIsStillInvalidated() {
        configureReviewComponent();
        BpmnModelUtils.getFlowElementById(model, "custom_review").getAttributes().remove("approvedStyleOutput");
        Task review = task("custom_review");
        assertFalse(service.hasOutput(review, model));
        engine.getTaskService().setVariableLocal(review.getId(), "image_review", reviewValue());
        complete(review, BpmTaskStatusEnum.APPROVE);
        Task consumer = task("custom_dispatch");
        assertEquals(reviewValue(), service.resolveReviewComponent(consumer, reviewBinding(), model));
        service.invalidateFrom(instanceId, "upload", model);
        assertThrows(ServiceException.class, () -> service.resolveReviewComponent(consumer, reviewBinding(), model));
    }

    @Test void reviewComponentCannotReadPendingLatestOrRejectedAttempts() {
        configureReviewComponent();
        Task review = task("custom_review");
        engine.getTaskService().setVariableLocal(review.getId(), "image_review", reviewValue());
        assertThrows(ServiceException.class, () -> service.resolveReviewComponent(review, reviewBinding(), model));
        complete(review, BpmTaskStatusEnum.APPROVE);
        advanceClock();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instanceId)
                .moveActivityIdTo("custom_dispatch", "custom_review").changeState();
        Task next = task("custom_review");
        engine.getTaskService().setVariableLocal(next.getId(), "image_review", reviewValue());
        complete(next, BpmTaskStatusEnum.REJECT);
        assertThrows(ServiceException.class, () -> service.resolveReviewComponent(task("custom_dispatch"), reviewBinding(), model));
    }

    @Test void reviewComponentCannotReadUnconfirmedSelectionEvenWhenTaskWasApproved() {
        configureReviewComponent();
        Task review = task("custom_review");
        Map<String, Object> value = new LinkedHashMap<>(reviewValue());
        Map<String, Object> style = new LinkedHashMap<>((Map<String, Object>) ((List<?>) value.get("styles")).get(0));
        style.put("status", "PENDING");
        value.put("styles", List.of(style));
        engine.getTaskService().setVariableLocal(review.getId(), "image_review", value);
        complete(review, BpmTaskStatusEnum.APPROVE);
        assertThrows(ServiceException.class, () -> service.resolveReviewComponent(task("custom_dispatch"), reviewBinding(), model));
    }

    private void configureReviewComponent() {
        BpmFormService forms = mock(BpmFormService.class);
        when(forms.getFormVersion(101L)).thenReturn(new BpmFormVersionDO().setId(101L).setFields(
                List.of("{\"type\":\"ClothingAiImageReview\",\"field\":\"image_review\"}")));
        ReflectionTestUtils.setField(service, "formService", forms);
        ReflectionTestUtils.setField(service, "aiImageReviewService", new BpmAiImageReviewService());
    }

    private Map<String, Object> reviewValue() {
        return Map.of("schemaVersion", 1, "styles", List.of(Map.of(
                "id", "generation-1", "sourceStyleId", "s1", "styleName", "款式1", "status", "CONFIRMED",
                "materials", Map.of("modelImages", List.of("https://images/original")),
                "candidates", List.of(Map.of("id", "r1", "url", "https://images/approved"), Map.of("id", "r2", "url", "https://images/rejected")),
                "selectedResultIds", List.of("r1"), "selectedImageUrls", List.of("https://images/approved"))));
    }

    private BpmFormInputBinding reviewBinding() {
        BpmFormInputBinding binding = binding();
        binding.setSourceField("image_review");
        return binding;
    }

    private void approve(String id) {
        Task review = task("custom_review");
        service.save(review, service.prepare(review, model, Map.of("review_input", styles(id))));
        complete(review, BpmTaskStatusEnum.APPROVE);
    }
    private void complete(Task task, BpmTaskStatusEnum status) {
        engine.getTaskService().setVariableLocal(task.getId(), BpmnVariableConstants.TASK_VARIABLE_STATUS, status.getStatus());
        engine.getTaskService().complete(task.getId());
    }
    private Task task(String key) { return engine.getTaskService().createTaskQuery().processInstanceId(instanceId).taskDefinitionKey(key).singleResult(); }
    private Map<String, Object> styles(String id) { return new LinkedHashMap<>(Map.of("schemaVersion", 1, "styles", List.of(Map.of("id", id, "styleName", id)))); }
    private void advanceClock() { engine.getProcessEngineConfiguration().getClock().setCurrentTime(new Date(System.currentTimeMillis() + 10000)); }
    private BpmFormInputBinding binding() {
        BpmFormInputBinding binding = new BpmFormInputBinding();
        binding.setTargetField("assignment_input"); binding.setTargetTitle("审核通过的款式"); binding.setTargetDataType("OBJECT");
        binding.setSourceType(BpmFormInputBinding.SOURCE_NODE_COMPONENT); binding.setSourceNodeKey("custom_review");
        binding.setSourceFormVersionId(101L); binding.setSourceField(OUTPUT_FIELD);
        return binding;
    }
}
