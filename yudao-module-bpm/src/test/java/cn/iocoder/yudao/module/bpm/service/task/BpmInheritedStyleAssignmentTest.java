package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 用真实 Flowable 多实例任务验证：一次分发、审核后继承、同款同人、退回失效。 */
class BpmInheritedStyleAssignmentTest {
    private static ProcessEngine engine;
    private BpmStyleAssignmentService service;
    private final List<BpmStyleAssignmentBatchDO> batches = new ArrayList<>();
    private Map<Long, BpmFormVersionDO> forms;
    private AdminUserApi users;
    private BpmStyleAssignmentBatchMapper mapper;
    private BpmnModel model;
    private String instance;
    private String deployment;

    @BeforeAll static void startEngine() {
        var config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:inherited_styles_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
    }
    @AfterAll static void closeEngine() { if (engine != null) engine.close(); }
    @AfterEach void cleanup() { if (deployment != null) engine.getRepositoryService().deleteDeployment(deployment, true); }

    @BeforeEach void setup() {
        forms = new HashMap<>();
        forms.put(101L, form(101L, "ClothingTaskAssignment", "assignment", Map.of("styleSourceField", "source")));
        forms.put(102L, form(102L, "ClothingAiImageGenerator", "model_output", Map.of("materialSourceField", "source")));
        forms.put(103L, form(103L, "ClothingAiImageReview", "review_output", Map.of("resultSourceField", "source")));
        forms.put(104L, form(104L, "ClothingAiImageGenerator", "action_output",
                Map.of("materialSourceField", "source", "inheritStyleAssignees", true)));
        mapper = mock(BpmStyleAssignmentBatchMapper.class);
        when(mapper.latest(anyString(), anyString(), anyBoolean())).thenAnswer(inv -> latest(inv.getArgument(1)));
        when(mapper.latestPerNode(anyString(), anyBoolean())).thenAnswer(inv -> {
            Map<String, BpmStyleAssignmentBatchDO> latest = new LinkedHashMap<>();
            for (var batch : batches) latest.put(batch.getTargetNodeKey(), batch);
            return new ArrayList<>(latest.values());
        });
        when(mapper.findBySourceTask(anyString(), anyString(), anyBoolean())).thenAnswer(inv -> batches.stream()
                .filter(b -> b.getSourceTaskId().equals(inv.getArgument(1))).reduce((a, b) -> b).orElse(null));
        when(mapper.insert(any(BpmStyleAssignmentBatchDO.class))).thenAnswer(inv -> {
            BpmStyleAssignmentBatchDO batch = inv.getArgument(0);
            batch.setId((long) batches.size() + 1); batches.add(batch); return 1;
        });
        BpmFormService formService = mock(BpmFormService.class);
        when(formService.getFormVersion(anyLong())).thenAnswer(inv -> forms.get(inv.getArgument(0)));
        service = new BpmStyleAssignmentService();
        users = mock(AdminUserApi.class);
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        ReflectionTestUtils.setField(service, "formService", formService);
        ReflectionTestUtils.setField(service, "adminUserApi", users);
        ReflectionTestUtils.setField(service, "permissionApi", mock(PermissionApi.class));
        ReflectionTestUtils.setField(service, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(service, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(service, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(service, "repositoryService", engine.getRepositoryService());
        deploy(false);
    }

    private void deploy(boolean parallelReview) {
        deploy(parallelReview, false);
    }

    private void deploy(boolean parallelReview, boolean orReview) {
        if (deployment != null) engine.getRepositoryService().deleteDeployment(deployment, true);
        String reviewLoop = parallelReview ? loop("reviewers") : "";
        if (orReview) reviewLoop = reviewLoop.replace("nrOfCompletedInstances&gt;=nrOfInstances", "nrOfCompletedInstances &gt; 0");
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  xmlns:flowable="http://flowable.org/bpmn" targetNamespace="tests">
                  <process id="clothing_new_product" isExecutable="true">
                    <startEvent id="start"/><sequenceFlow id="f1" sourceRef="start" targetRef="dispatch"/>
                    <userTask id="dispatch" flowable:formKey="101"/>
                    <sequenceFlow id="f2" sourceRef="dispatch" targetRef="model_generate"/>
                    <userTask id="model_generate" flowable:formKey="102" flowable:candidateStrategy="34" flowable:assignee="${worker}">%s</userTask>
                    <sequenceFlow id="f3" sourceRef="model_generate" targetRef="model_review"/>
                    <userTask id="model_review" name="模特图审核" flowable:formKey="103" %s>%s</userTask>
                    <sequenceFlow id="f4" sourceRef="model_review" targetRef="action_generate"/>
                    <userTask id="action_generate" flowable:formKey="104" flowable:candidateStrategy="34" flowable:assignee="${worker}"
                      %s>%s</userTask>
                    <sequenceFlow id="f5" sourceRef="action_generate" targetRef="action_review"/>
                    <userTask id="action_review"/>
                    <sequenceFlow id="f6" sourceRef="action_review" targetRef="end"/><endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(loop(PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES + "['model_generate']"),
                binding("model_generate", 102, "model_output") + (parallelReview ? " flowable:assignee=\"${worker}\"" : ""), reviewLoop,
                binding("model_review", 103, "review_output"),
                loop(PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES + "['action_generate']"));
        deployment = engine.getRepositoryService().createDeployment().addString("inherited.bpmn20.xml", xml).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        model = engine.getRepositoryService().getBpmnModel(definition);
        instance = engine.getRuntimeService().startProcessInstanceById(definition, Map.of("reviewers", List.of(9, 10))).getId();
    }

    @Test void dispatchOnceKeepsStyleOwnersAndWaitsForReviewBeforeCreatingActionTasks() {
        dispatch(false);
        assertEquals(Set.of("1", "2"), owners("model_generate"));
        assertTrue(tasks("action_generate").isEmpty());
        completeModels();
        assertTrue(tasks("action_generate").isEmpty());
        assertNull(latest("action_generate"));
        Task review = tasks("model_review").get(0);
        var request = reviewedRequest();
        request.setNextAssignees(Map.of("action_generate", List.of(999L)));
        engine.getRuntimeService().setVariable(instance, PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES,
                Map.of("action_generate", List.of(888L)));
        service.prepareInheritedAssignments(review, request, model);
        assertEquals(List.of(1L, 2L), request.getNextAssignees().get("action_generate"));
        assertTrue(tasks("action_generate").isEmpty(), "审批通过前不可提前创建动作图待办");
        finish(review, request);
        assertEquals(Set.of("1", "2"), owners("action_generate"));
        var action = latest("action_generate");
        assertEquals(latest("model_generate").getAssigneesJson(), action.getAssigneesJson());
        assertEquals(review.getId(), action.getSourceTaskId());
        assertEquals(Set.of("s1", "s2", "s3"), action.getAssigneesJson().keySet());
        for (var style : action.getStylesJson()) {
            String id = (String) style.get("id");
            assertEquals(List.of("https://results/" + id), style.get("selectedImageUrls"));
            assertEquals(List.of("https://images/" + id), ((Map<?, ?>) style.get("materials")).get("modelImages"));
        }
        Task own = ownerTask("action_generate", "1");
        Map<String, Object> variables = new HashMap<>(Map.of("model_output", "foreign", "action_output", "stale"));
        Map<String, Object> slots = new HashMap<>(Map.of("source", "foreign"));
        service.scopeForm(own, forms.get(104L), variables, slots);
        assertEquals(List.of("s1", "s3"), rows(slots.get("source")).stream().map(r -> r.get("id")).toList());
        assertFalse(variables.containsKey("model_output"));
        assertFalse(variables.containsKey("action_output"));
        assertThrows(ServiceException.class, () -> service.beforeApprove(own,
                req("action_output", BpmStyleAssignmentServiceTest.result("s2")), model, Map.of()));
        completeGeneration("action_generate", "action_output", "1", "s1", "s3");
        assertTrue(tasks("action_review").isEmpty());
        completeGeneration("action_generate", "action_output", "2", "s2");
        assertEquals(1, tasks("action_review").size());
        assertEquals(3, rows(service.aggregate(instance, "action_generate").get("action_output")).size());
    }

    @Test void unifiedAssignmentProducesOneTaskForTheSamePersonInBothStages() {
        dispatch(true);
        assertEquals(Set.of("1"), owners("model_generate"));
        completeGeneration("model_generate", "model_output", "1", "s1", "s2", "s3");
        approveReview();
        assertEquals(Set.of("1"), owners("action_generate"));
        assertEquals(Map.of("s1", 1L, "s2", 1L, "s3", 1L), latest("action_generate").getAssigneesJson());
    }

    @Test void switchOffLeavesExistingWorkflowUnchanged() {
        forms.put(104L, form(104L, "ClothingAiImageGenerator", "action_output", Map.of("materialSourceField", "source")));
        dispatch(false); completeModels();
        var request = reviewedRequest();
        service.prepareInheritedAssignments(tasks("model_review").get(0), request, model);
        assertNull(latest("action_generate"));
        assertNull(request.getNextAssignees());
    }

    @Test void incompleteOrInvalidSourceCannotBeInherited() {
        dispatch(false); completeModels();
        Task review = tasks("model_review").get(0);
        var request = reviewedRequest();
        for (String status : List.of("ACTIVE", "INVALID")) {
            latest("model_generate").setStatus(status);
            assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(review, request, model));
            assertNull(latest("action_generate"));
        }
    }

    @Test void missingForeignDuplicateAndUnconfirmedStylesAreRejected() {
        dispatch(false); completeModels();
        var source = latest("model_generate");
        var styles = BpmStyleAssignmentService.canonicalSources(rows(reviewedRequest().getVariables().get("review_output")));
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.inheritedAssignees(source, styles.subList(0, 2)));
        var duplicate = new ArrayList<>(styles); duplicate.set(2, duplicate.get(0));
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.inheritedAssignees(source, duplicate));
        styles.get(0).put("id", "other-style");
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.inheritedAssignees(source, styles));
        styles.get(0).put("id", "s1"); styles.get(0).put("status", "DRAFT");
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.inheritedAssignees(source, styles));
    }

    @Test void wrongMappingOrVersionIsRejectedAndDoesNotCreateBatch() {
        dispatch(false); completeModels();
        UserTask target = (UserTask) model.getMainProcess().getFlowElement("action_generate");
        var attribute = target.getAttributes().get(USER_TASK_FORM_INPUT_BINDINGS).get(0);
        String valid = attribute.getValue();
        attribute.setValue(valid.replace("103", "999"));
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(tasks("model_review").get(0), reviewedRequest(), model));
        target.getAttributes().remove(USER_TASK_FORM_INPUT_BINDINGS);
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(tasks("model_review").get(0), reviewedRequest(), model));
        assertNull(latest("action_generate"));
    }

    @Test void disabledOwnerIsValidatedAgainBeforeActionTasksAreCreated() {
        dispatch(false); completeModels();
        doThrow(new IllegalStateException("disabled owner")).when(users).validateUserList(anyCollection());
        assertThrows(IllegalStateException.class, () -> service.prepareInheritedAssignments(tasks("model_review").get(0), reviewedRequest(), model));
        assertNull(latest("action_generate"));
    }

    @Test void parallelReviewCreatesActionBatchOnlyAfterLastReviewerCompletes() {
        deploy(true); dispatch(false); completeModels();
        assertEquals(2, tasks("model_review").size());
        approveReview();
        assertNull(latest("action_generate"));
        assertTrue(tasks("action_generate").isEmpty());
        approveReview();
        assertEquals(Set.of("1", "2"), owners("action_generate"));
        assertEquals(2, batches.size());
    }

    @Test void firstOrReviewerCanApproveAndActionGenerationStillWaitsForAllOwners() {
        assertOrReviewAdvances("9");
    }

    @Test void secondOrReviewerCanApproveAndActionGenerationStillWaitsForAllOwners() {
        assertOrReviewAdvances("10");
    }

    private void assertOrReviewAdvances(String reviewer) {
        deploy(true, true); dispatch(false); completeModels();
        Task winner = ownerTask("model_review", reviewer);
        Task peer = tasks("model_review").stream().filter(task -> !task.getId().equals(winner.getId())).findFirst().orElseThrow();
        var request = reviewedRequest();
        service.prepareInheritedAssignments(winner, request, model);
        assertEquals(winner.getId(), latest("action_generate").getSourceTaskId());
        assertTrue(tasks("action_generate").isEmpty(), "审核完成前只准备批次，不提前创建待办");
        finish(winner, request);
        assertTrue(tasks("model_review").isEmpty());
        assertEquals("MI_END", engine.getHistoryService().createHistoricTaskInstanceQuery().taskId(peer.getId()).singleResult().getDeleteReason());
        assertEquals(Set.of("1", "2"), owners("action_generate"));
        assertEquals(latest("model_generate").getAssigneesJson(), latest("action_generate").getAssigneesJson());
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(peer, reviewedRequest(), model));
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(winner, reviewedRequest(), model));
        assertEquals(2, batches.size(), "已完成或取消的审核请求不能重复建立下游批次");
        completeGeneration("action_generate", "action_output", "1", "s1", "s3");
        assertTrue(tasks("action_review").isEmpty());
        completeGeneration("action_generate", "action_output", "2", "s2");
        assertEquals(1, tasks("action_review").size());
    }

    @Test void orReviewReturnRebuildsBatchAndKeepsOriginalOwners() {
        deploy(true, true); dispatch(false); completeModels(); approveReview();
        var old = latest("action_generate");
        Task oldTask = ownerTask("action_generate", "1");
        service.beforeReturn(oldTask, "model_review", model);
        assertEquals("INVALID", old.getStatus());
        List<String> executions = tasks("action_generate").stream().map(Task::getExecutionId).toList();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveExecutionsToSingleActivityId(executions, "model_review").changeState();
        Task winner = ownerTask("model_review", "10");
        var request = reviewedRequest();
        service.prepareInheritedAssignments(winner, request, model);
        finish(winner, request);
        assertTrue(tasks("model_review").isEmpty());
        assertNotEquals(old.getId(), latest("action_generate").getId());
        assertEquals(winner.getId(), latest("action_generate").getSourceTaskId());
        assertEquals(old.getAssigneesJson(), latest("action_generate").getAssigneesJson());
        assertEquals(3, batches.size());
        assertEquals(Set.of("1", "2"), owners("action_generate"));
        assertThrows(ServiceException.class, () -> service.scopeAction(oldTask, forms.get(104L), Map.of()));
    }

    @Test void cancelledOrPeerIsRecheckedAfterAcquiringSourceBatchLock() {
        deploy(true, true); dispatch(false); completeModels();
        Task winner = ownerTask("model_review", "9");
        Task peer = ownerTask("model_review", "10");
        var winnerRequest = reviewedRequest();
        var peerRequest = reviewedRequest();
        service.prepareInheritedAssignments(winner, winnerRequest, model);
        var batch = latest("action_generate");
        // 模拟另一个请求等到源批次锁时，先通过者已提交并由引擎取消同伴待办。
        doAnswer(inv -> {
            finish(winner, winnerRequest);
            return latest("model_generate");
        }).when(mapper).latest(instance, "model_generate", true);
        ServiceException error = assertThrows(ServiceException.class,
                () -> service.prepareInheritedAssignments(peer, peerRequest, model));
        assertTrue(error.getMessage().contains("已处理或取消"));
        assertEquals(2, batches.size());
        assertSame(batch, latest("action_generate"));
        assertEquals("ACTIVE", batch.getStatus());
        assertEquals(Set.of("1", "2"), owners("action_generate"));
    }

    @Test void publicationAcceptsSingleAllAndOrReviewsWithoutCreatingRuntimeBatches() {
        assertDoesNotThrow(() -> validatePublishedModel("clothing_new_product"));
        deploy(true);
        assertDoesNotThrow(() -> validatePublishedModel("clothing_new_product"));
        deploy(true, true);
        assertDoesNotThrow(() -> validatePublishedModel("clothing_new_product"));
        assertTrue(batches.isEmpty());
        verifyNoInteractions(users);
    }

    @Test void publicationRejectsUnsupportedReviewModesWithNodeName() {
        UserTask review = (UserTask) model.getMainProcess().getFlowElement("model_review");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setSequential(true); review.setLoopCharacteristics(loop);
        ServiceException error = assertThrows(ServiceException.class,
                () -> validatePublishedModel("clothing_new_product"));
        assertTrue(error.getMessage().contains("模特图审核"));
        loop.setSequential(false);
        loop.setCompletionCondition("${nrOfCompletedInstances/nrOfInstances>=0.5}");
        assertThrows(ServiceException.class, () -> validatePublishedModel("clothing_new_product"));
        assertTrue(batches.isEmpty());
    }

    @Test void publicationKeepsOtherProcessesAndDisabledInheritanceUnchanged() {
        UserTask review = (UserTask) model.getMainProcess().getFlowElement("model_review");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setSequential(true); review.setLoopCharacteristics(loop);
        assertDoesNotThrow(() -> validatePublishedModel("other_process"));
        forms.put(104L, form(104L, "ClothingAiImageGenerator", "action_output", Map.of("materialSourceField", "source")));
        assertDoesNotThrow(() -> validatePublishedModel("clothing_new_product"));
    }

    @Test void publicationStillRejectsOrSignForPerStyleGenerationTasks() {
        UserTask target = (UserTask) model.getMainProcess().getFlowElement("action_generate");
        target.getLoopCharacteristics().setCompletionCondition("${nrOfCompletedInstances>0}");
        assertThrows(ServiceException.class, () -> validatePublishedModel("clothing_new_product"));
    }

    private void validatePublishedModel(String key) {
        var savedModel = engine.getRepositoryService().newModel();
        savedModel.setKey(key);
        service.validate(1L, savedModel, model);
    }

    @Test void sequentialReviewAndEarlyCompletionAreRejected() {
        dispatch(false); completeModels();
        UserTask review = (UserTask) model.getMainProcess().getFlowElement("model_review");
        var loop = new MultiInstanceLoopCharacteristics(); loop.setSequential(true); review.setLoopCharacteristics(loop);
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(tasks("model_review").get(0), reviewedRequest(), model));
        loop.setSequential(false); loop.setCompletionCondition("${nrOfCompletedInstances>=1}");
        assertThrows(ServiceException.class, () -> service.prepareInheritedAssignments(tasks("model_review").get(0), reviewedRequest(), model));
        assertNull(latest("action_generate"));
    }

    @Test void returningToReviewInvalidatesOnlyActionBatchAndReapprovalRebuildsTaskScope() {
        dispatch(false); completeModels(); approveReview();
        var old = latest("action_generate");
        Task oldTask = ownerTask("action_generate", "1");
        service.beforeReturn(oldTask, "model_review", model);
        assertEquals("INVALID", old.getStatus());
        assertEquals("COMPLETED", latest("model_generate").getStatus());
        List<String> executions = tasks("action_generate").stream().map(Task::getExecutionId).toList();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveExecutionsToSingleActivityId(executions, "model_review").changeState();
        approveReview();
        assertEquals(3, batches.size());
        assertNotEquals(old.getId(), latest("action_generate").getId());
        assertEquals(old.getAssigneesJson(), latest("action_generate").getAssigneesJson());
        assertEquals(Set.of("1", "2"), owners("action_generate"));
        assertThrows(ServiceException.class, () -> service.scopeAction(oldTask, forms.get(104L), Map.of()));
    }

    @Test void returningToDispatchInvalidatesBothGenerationStages() {
        dispatch(false); completeModels(); approveReview();
        completeGeneration("action_generate", "action_output", "1", "s1", "s3");
        completeGeneration("action_generate", "action_output", "2", "s2");
        service.beforeReturn(tasks("action_review").get(0), "dispatch", model);
        assertTrue(batches.stream().allMatch(b -> "INVALID".equals(b.getStatus())));
    }

    private void dispatch(boolean unified) {
        Map<String, Object> assignment = unified ? Map.of("mode", "UNIFIED", "unifiedAssigneeId", 1, "assignments", List.of(
                Map.of("itemId", "s1"), Map.of("itemId", "s2"), Map.of("itemId", "s3")))
                : Map.of("mode", "BY_STYLE", "assignments", List.of(
                        Map.of("itemId", "s1", "assigneeId", 1), Map.of("itemId", "s2", "assigneeId", 2),
                        Map.of("itemId", "s3", "assigneeId", 1)));
        Task task = tasks("dispatch").get(0);
        var request = req("assignment", assignment);
        service.beforeApprove(task, request, model, Map.of("source", Map.of("styles", List.of(
                BpmStyleAssignmentServiceTest.source("s1"), BpmStyleAssignmentServiceTest.source("s2"), BpmStyleAssignmentServiceTest.source("s3")))));
        finish(task, request);
    }
    private void completeModels() {
        completeGeneration("model_generate", "model_output", "1", "s1", "s3");
        assertTrue(tasks("model_review").isEmpty());
        completeGeneration("model_generate", "model_output", "2", "s2");
    }
    private void completeGeneration(String node, String field, String owner, String... styles) {
        Task task = ownerTask(node, owner);
        var request = req(field, BpmStyleAssignmentServiceTest.result(styles));
        service.beforeApprove(task, request, model, Map.of());
        finish(task, request);
    }
    private void approveReview() {
        Task review = tasks("model_review").get(0);
        var request = reviewedRequest();
        service.prepareInheritedAssignments(review, request, model);
        finish(review, request);
    }
    private BpmTaskApproveReqVO reviewedRequest() {
        Object value = service.aggregate(instance, "model_generate").get("model_output");
        List<Map<String, Object>> styles = rows(value).stream().map(row -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", row.get("id")); result.put("sourceStyleId", row.get("sourceStyleId"));
            result.put("status", "CONFIRMED"); result.put("selectedResultIds", List.of("r-" + row.get("sourceStyleId")));
            return result;
        }).toList();
        var request = req("review_output", Map.of("schemaVersion", 1, "styles", styles));
        new BpmAiImageReviewService().validate(forms.get(103L), request, Map.of("source", value));
        return request;
    }
    private void finish(Task task, BpmTaskApproveReqVO request) {
        Map<String, Object> process = new HashMap<>(engine.getRuntimeService().getVariables(instance));
        process.putAll(request.getVariables());
        service.scopeProcessVariables(task, process);
        engine.getRuntimeService().setVariables(instance, process);
        engine.getTaskService().complete(task.getId(), request.getVariables(), true);
        service.afterComplete(task);
    }
    private List<Task> tasks(String node) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey(node).list();
    }
    private Set<String> owners(String node) {
        Set<String> result = new HashSet<>(); tasks(node).forEach(task -> result.add(task.getAssignee())); return result;
    }
    private Task ownerTask(String node, String owner) {
        return tasks(node).stream().filter(task -> owner.equals(task.getAssignee())).findFirst().orElseThrow();
    }
    private BpmStyleAssignmentBatchDO latest(String node) {
        return batches.stream().filter(b -> node.equals(b.getTargetNodeKey())).reduce((a, b) -> b).orElse(null);
    }
    @SuppressWarnings("unchecked") private static List<Map<String, Object>> rows(Object value) {
        return (List<Map<String, Object>>) ((Map<?, ?>) value).get("styles");
    }
    private static BpmTaskApproveReqVO req(String field, Object value) {
        return new BpmTaskApproveReqVO().setVariables(new HashMap<>(Map.of(field, value)));
    }
    private static BpmFormVersionDO form(long id, String type, String field, Map<String, Object> props) {
        return new BpmFormVersionDO().setId(id).setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "FormInputSlot", "field", "source")),
                JsonUtils.toJsonString(Map.of("type", type, "field", field, "props", props))));
    }
    private static String loop(String collection) {
        return """
                <multiInstanceLoopCharacteristics isSequential="false" flowable:collection="${%s}" flowable:elementVariable="worker">
                  <completionCondition>${nrOfCompletedInstances&gt;=nrOfInstances}</completionCondition>
                </multiInstanceLoopCharacteristics>
                """.formatted(collection);
    }
    private static String binding(String node, long form, String field) {
        return "flowable:inputBindings='" + JsonUtils.toJsonString(List.of(Map.of("targetField", "source",
                "sourceType", "NODE_COMPONENT", "sourceNodeKey", node, "sourceFormVersionId", form, "sourceField", field))) + "'";
    }
}
