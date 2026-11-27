package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.behavior.BpmActivityBehaviorFactory;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.candidate.BpmTaskCandidateInvoker;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.bpmn.model.*;
import org.flowable.engine.*;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真 Flowable + 本项目多实例行为；只替代外部用户/表单/批次存储，不连接业务数据库。 */
class BpmStyleAssignmentFlowableTest {
    private static ProcessEngine engine;
    private BpmStyleAssignmentService service;
    private BpmnModel model;
    private AtomicReference<BpmStyleAssignmentBatchDO> batch;
    private cn.iocoder.yudao.module.bpm.framework.flowable.core.listener.BpmTaskEventListener notificationListener;
    private BpmTaskService notificationService;
    private final List<Task> createdTasks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private String dispatchKey = "image_dispatch";
    private String generateKey = "model_image_generate";
    private String reviewKey = "model_image_review";
    @BeforeAll
    static void startEngine() {
        BpmTaskCandidateInvoker candidate = mock(BpmTaskCandidateInvoker.class);
        when(candidate.calculateUsersByTask(any(DelegateExecution.class))).thenAnswer(invocation -> {
            DelegateExecution execution = invocation.getArgument(0);
            Map<String, List<Long>> selected = FlowableUtils.getApproveUserSelectAssignees(execution.getVariables());
            if (selected != null && selected.containsKey(execution.getCurrentActivityId())) {
                return new LinkedHashSet<>(selected.get(execution.getCurrentActivityId()));
            }
            return Set.of(99L);
        });
        BpmActivityBehaviorFactory factory = new BpmActivityBehaviorFactory(); factory.setTaskCandidateInvoker(candidate);
        StandaloneInMemProcessEngineConfiguration config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:style_flow_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false); config.setActivityBehaviorFactory(factory);
        engine = config.buildProcessEngine();
    }
    @AfterAll static void stopEngine() { if (engine != null) engine.close(); }
    @BeforeEach
    void setup() {
        deployModel();
        notificationService = mock(BpmTaskService.class);
        doAnswer(invocation -> {
            createdTasks.add(invocation.getArgument(0));
            return null;
        }).when(notificationService).processTaskCreated(any(Task.class));
        notificationListener = new cn.iocoder.yudao.module.bpm.framework.flowable.core.listener.BpmTaskEventListener();
        ReflectionTestUtils.setField(notificationListener, "taskService", notificationService);
        engine.getRuntimeService().addEventListener(notificationListener,
            org.flowable.common.engine.api.delegate.event.FlowableEngineEventType.TASK_CREATED,
            org.flowable.common.engine.api.delegate.event.FlowableEngineEventType.TASK_ASSIGNED);
        service = new BpmStyleAssignmentService();
        BpmStyleAssignmentBatchMapper mapper = mock(BpmStyleAssignmentBatchMapper.class);
        batch = new AtomicReference<>();
        List<BpmStyleAssignmentBatchDO> rounds = new ArrayList<>();
        when(mapper.previousRound(any())).thenAnswer(i -> {
            BpmStyleAssignmentBatchDO current = i.getArgument(0);
            return rounds.stream().filter(row -> row.getId() < current.getId()
                            && row.getProcessInstanceId().equals(current.getProcessInstanceId())
                            && row.getSourceTaskId().equals(current.getSourceTaskId())
                            && row.getTargetNodeKey().equals(current.getTargetNodeKey()))
                    .max(Comparator.comparing(BpmStyleAssignmentBatchDO::getId)).orElse(null);
        });
        when(mapper.latest(anyString(), nullable(String.class), anyBoolean())).thenAnswer(i -> {
            BpmStyleAssignmentBatchDO current = batch.get();
            return current != null && current.getProcessInstanceId().equals(i.getArgument(0))
                    && (i.getArgument(1) == null || current.getTargetNodeKey().equals(i.getArgument(1))) ? current : null;
        });
        when(mapper.findBySourceTask(anyString(), anyString(), anyBoolean())).thenAnswer(i ->
                batch.get() != null && batch.get().getSourceTaskId().equals(i.getArgument(1)) ? batch.get() : null);
        when(mapper.latestPerNode(anyString(), anyBoolean())).thenAnswer(i -> batch.get() == null ? List.of() : List.of(batch.get()));
        when(mapper.insert(any(BpmStyleAssignmentBatchDO.class))).thenAnswer(i -> {
            BpmStyleAssignmentBatchDO next = i.getArgument(0); next.setId(batch.get() == null ? 1L : batch.get().getId() + 1);
            rounds.add(next);
            batch.set(next); return 1;
        });
        BpmFormService forms = mock(BpmFormService.class);
        when(forms.getFormVersion(101L)).thenReturn(new BpmFormVersionDO().setId(101L).setFields(List.of(
                "{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                "{\"type\":\"ClothingTaskAssignment\",\"field\":\"arbitrary_dispatch_uuid\",\"props\":{\"styleSourceField\":\"source\"}}")));
        when(forms.getFormVersion(102L)).thenReturn(new BpmFormVersionDO().setId(102L).setFields(List.of(
                "{\"type\":\"FormInputSlot\",\"field\":\"materials\"}",
                "{\"type\":\"ClothingAiImageGenerator\",\"field\":\"arbitrary_result_uuid\",\"props\":{\"materialSourceField\":\"materials\"}}")));
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        ReflectionTestUtils.setField(service, "formService", forms);
        ReflectionTestUtils.setField(service, "adminUserApi", mock(AdminUserApi.class));
        ReflectionTestUtils.setField(service, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(service, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(service, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(service, "repositoryService", engine.getRepositoryService());
    }
    @AfterEach void removeNotificationListener() {
        engine.getRuntimeService().removeEventListener(notificationListener);
    }

    private void deployModel() {
        model = new BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process();
        process.setId("clothing_new_product"); model.addProcess(process);
        StartEvent start = new StartEvent(); start.setId("start"); process.addFlowElement(start);
        UserTask dispatch = new UserTask(); dispatch.setId(dispatchKey); dispatch.setFormKey("101"); process.addFlowElement(dispatch);
        UserTask generate = new UserTask(); generate.setId(generateKey); generate.setFormKey("102");
        BpmnModelUtils.addCandidateElements(34, null, generate);
        MultiInstanceLoopCharacteristics loop = new MultiInstanceLoopCharacteristics();
        loop.setSequential(false); loop.setInputDataItem("unusedCollection"); loop.setElementVariable("unusedPerson");
        loop.setCompletionCondition("${ nrOfCompletedInstances >= nrOfInstances }"); generate.setLoopCharacteristics(loop);
        process.addFlowElement(generate);
        UserTask review = new UserTask(); review.setId(reviewKey); process.addFlowElement(review);
        EndEvent end = new EndEvent(); end.setId("end"); process.addFlowElement(end);
        List<FlowNode> nodes = List.of(start, dispatch, generate, review, end);
        for (int i = 1; i < nodes.size(); i++) {
            SequenceFlow flow = new SequenceFlow(nodes.get(i-1).getId(), nodes.get(i).getId()); flow.setId("f" + i);
            flow.setSourceFlowElement(nodes.get(i-1)); flow.setTargetFlowElement(nodes.get(i));
            nodes.get(i-1).getOutgoingFlows().add(flow); nodes.get(i).getIncomingFlows().add(flow); process.addFlowElement(flow);
        }
        engine.getRepositoryService().createDeployment().addBpmnModel("assignment.bpmn", model).deploy();
    }
    private List<Task> dispatch(String instanceId, long first, long second) {
        return dispatch(instanceId, first, second, "BY_STYLE");
    }
    private List<Task> dispatch(String instanceId, long first, long second, String mode) {
        Task current = engine.getTaskService().createTaskQuery().processInstanceId(instanceId).taskDefinitionKey(dispatchKey).singleResult();
        return dispatch(current, first, second, mode);
    }
    private List<Task> dispatch(Task current, long first, long second, String mode) {
        String instanceId = current.getProcessInstanceId();
        BpmTaskApproveReqVO request = new BpmTaskApproveReqVO().setVariables(Map.of("arbitrary_dispatch_uuid", Map.of(
                "mode", mode, "unifiedAssigneeId", first, "assignments", List.of(Map.of("itemId", "s1", "assigneeId", first),
                        Map.of("itemId", "s2", "assigneeId", second), Map.of("itemId", "s3", "assigneeId", first)))));
        service.beforeApprove(current, request, model, Map.of("source", Map.of("schemaVersion", 1, "styles", List.of(
                BpmStyleAssignmentServiceTest.source("s1"), BpmStyleAssignmentServiceTest.source("s2"), BpmStyleAssignmentServiceTest.source("s3")))));
        engine.getRuntimeService().setVariables(instanceId, request.getVariables());
        engine.getTaskService().setVariableLocal(current.getId(),
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS,
                cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum.APPROVE.getStatus());
        engine.getTaskService().complete(current.getId(), request.getVariables(), true); service.afterComplete(current);
        return engine.getTaskService().createTaskQuery().processInstanceId(instanceId).taskDefinitionKey(generateKey).orderByTaskAssignee().asc().list();
    }
    private void complete(Task task, String... styles) {
        Map<String, Object> value = BpmStyleAssignmentServiceTest.result(styles);
        ((List<Map<String, Object>>) value.get("styles")).forEach(row ->
                row.put("config", Map.of("prompt", "prompt-" + task.getId())));
        BpmTaskApproveReqVO request = new BpmTaskApproveReqVO().setVariables(Map.of("arbitrary_result_uuid", value));
        service.beforeApprove(task, request, model, Map.of());
        engine.getTaskService().complete(task.getId(), request.getVariables(), true);
    }

    @Test void wholeTransferKeepsTaskIdentityAuditAndReturnCount() {
        String instanceId = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        Task task = dispatch(instanceId, 1, 1).get(0);
        String taskId = task.getId();
        var records = new BpmTaskTransferRecordService();
        ReflectionTestUtils.setField(records, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(records, "historyService", engine.getHistoryService());
        engine.getTaskService().setVariableLocal(taskId, "notificationReturnCount", 3L);
        for (long from = 1; from <= 2; from++) {
            Task current = engine.getTaskService().createTaskQuery().taskId(taskId).singleResult();
            service.transferWholeTask(current, from + 1);
            records.record(current, new cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO().setId(from).setNickname("来源"),
                    new cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO().setId(from + 1).setNickname("目标"), "整任务转办");
            engine.getTaskService().setAssignee(taskId, String.valueOf(from + 1));
        }
        Task current = engine.getTaskService().createTaskQuery().taskId(taskId).singleResult();
        assertEquals("3", current.getAssignee());
        assertEquals(Map.of("3", taskId), batch.get().getTaskIdsJson());
        assertEquals(2, engine.getTaskService().getTaskComments(taskId, BpmTaskTransferRecordService.TYPE).size());
        assertEquals(3L, engine.getTaskService().getVariableLocal(taskId, "notificationReturnCount"));
        assertNull(engine.getRuntimeService().getVariable(instanceId, "notificationTransferFromUserId"));
        complete(current, "s1", "s2", "s3");
        Task review = engine.getTaskService().createTaskQuery().processInstanceId(instanceId).taskDefinitionKey(reviewKey).singleResult();
        assertNull(engine.getTaskService().getVariableLocal(review.getId(), "notificationTransferFromUserId"));
        assertNull(engine.getTaskService().getVariableLocal(review.getId(), "notificationReturnCount"));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void oneTodoPerHandlerAndReviewOnlyAfterAllResults(boolean dynamic) {
        if (dynamic) useDynamicNodes();
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> tasks = dispatch(id, 1, 2);
        assertEquals(List.of("1", "2"), tasks.stream().map(Task::getAssignee).toList());
        assertEquals(2, batch.get().getTaskIdsJson().size());
        assertMaterialScope(tasks.get(0), Set.of("s1", "s3"));
        assertMaterialScope(tasks.get(1), Set.of("s2"));
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.beforeApprove(tasks.get(0), new BpmTaskApproveReqVO().setVariables(
                        Map.of("arbitrary_result_uuid", BpmStyleAssignmentServiceTest.result("s1", "s2", "s3"))), model, Map.of()));
        assertTrue(batch.get().getResultsJson().isEmpty());
        complete(tasks.get(0), "s1", "s3");
        assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
        assertTrue(service.aggregate(id, generateKey).isEmpty());
        complete(tasks.get(1), "s2");
        assertEquals(1, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
        assertEquals(3, ((List<?>) ((Map<?, ?>) service.aggregate(id, generateKey).get("arbitrary_result_uuid")).get("styles")).size());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void wholeBatchReturnAndRedispatchDoesNotReuseOldSelectedUsers(boolean dynamic) {
        if (dynamic) useDynamicNodes();
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> old = dispatch(id, 1, 2);
        service.beforeReturn(old.get(0), dispatchKey);
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(id)
                .moveActivityIdsToSingleActivityId(List.of(generateKey), dispatchKey).changeState();
        List<Task> next = dispatch(id, 3, 3);
        assertEquals(1, next.size()); assertEquals("3", next.get(0).getAssignee());
        assertEquals(List.of(3L), FlowableUtils.getApproveUserSelectAssignees(engine.getRuntimeService().getVariables(id)).get(generateKey));
        assertTrue(batch.get().getResultsJson().isEmpty());
        assertNull(engine.getTaskService().createTaskQuery().taskId(old.get(0).getId()).singleResult());
        complete(next.get(0), "s1", "s2", "s3");
        assertEquals(1, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,1,2", "true,7,7", "true,1,2"})
    void reviewReturnsToPreviousExecutorWithFreshWholeRound(boolean dynamic, long first, long second) {
        if (dynamic) useDynamicNodes();
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> current = dispatch(id, first, second);
        for (Task initial : current) {
            assertNull(engine.getTaskService().getVariableLocal(initial.getId(), "notificationReturnSourceTaskId"));
        }
        var taskService = new BpmTaskServiceImpl();
        var outputs = mock(BpmApprovedStyleOutputService.class);
        ReflectionTestUtils.setField(taskService, "styleAssignmentService", service);
        ReflectionTestUtils.setField(taskService, "approvedStyleOutputService", outputs);
        ReflectionTestUtils.setField(taskService, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(taskService, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(taskService, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(taskService, "commentService",
                mock(cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService.class));
        for (int round = 0; round < 3; round++) {
            Task stale = current.get(0);
            if (first == second) complete(current.get(0), "s1", "s2", "s3");
            else {
                complete(current.get(0), "s1", "s3");
                assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
                complete(current.get(1), "s2");
            }
            Task review = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).singleResult();
            assertNotNull(review);
            // 正常重新提交生成的审核任务不能继承上一轮退回来源。
            assertNull(engine.getTaskService().getVariableLocal(review.getId(), "notificationReturnSourceTaskId"));
            assertNull(engine.getTaskService().getVariableLocal(review.getId(), "notificationReturnCount"));
            // 真实创建和 changeState 返工均必须经过生产 TASK_ASSIGNED 监听器。
            for (Task created : current) {
                verify(notificationService).processTaskAssigned(argThat(event -> created.getId().equals(event.getId())));
            }
            verify(notificationService).processTaskAssigned(argThat(event -> review.getId().equals(event.getId())));
            if (round == 2) break;
            var previous = batch.get();
            Map<String, Long> assignments = new LinkedHashMap<>(previous.getAssigneesJson());
            Set<String> oldIds = new HashSet<>(previous.getTaskIdsJson().values());
            service.validateReturnTarget(review, generateKey);
            // 不能让历史过程变量中的旧选人覆盖冻结分配。
            engine.getRuntimeService().setVariable(id, PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES,
                    Map.of(generateKey, List.of(999L)));
            taskService.returnTask(99L, model, review, model.getMainProcess().getFlowElement(generateKey),
                    new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                            .setId(review.getId()).setTargetTaskDefinitionKey(generateKey).setReason("<p>图片需要返工" + round + "</p>"));
            var next = batch.get();
            assertNotSame(previous, next);
            assertEquals("INVALID", previous.getStatus());
            assertEquals("ACTIVE", next.getStatus());
            assertEquals(previous.getSourceTaskId(), next.getSourceTaskId());
            assertEquals(review.getId(), next.getReworkSourceTaskId());
            assertNotEquals(previous.getReworkSourceTaskId(), next.getReworkSourceTaskId());
            assertEquals(assignments, next.getAssigneesJson());
            assertEquals(previous.getStylesJson(), next.getStylesJson());
            assertTrue(next.getResultsJson().isEmpty());
            assertTrue(Collections.disjoint(oldIds, next.getTaskIdsJson().values()));
            assertTrue(service.aggregate(id, generateKey).isEmpty());
            assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                    () -> service.beforeApprove(stale, new BpmTaskApproveReqVO().setVariables(
                            Map.of("arbitrary_result_uuid", BpmStyleAssignmentServiceTest.result("s1", "s3"))), model, Map.of()));
            current = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(generateKey)
                    .orderByTaskAssignee().asc().list();
            assertEquals(first == second ? 1 : 2, current.size());
            for (Task returned : current) {
                assertEquals((long) round + 1, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnCount"));
                // 重分配只触发通知事件，不能累加计数。
                engine.getTaskService().setAssignee(returned.getId(), returned.getAssignee());
                assertEquals(review.getId(), engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnSourceTaskId"));
                assertEquals(99L, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnerId"));
                assertEquals("图片需要返工" + round, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnReason"));
            }
            assertMaterialScope(current.get(0), first == second ? Set.of("s1", "s2", "s3") : Set.of("s1", "s3"));
            assertEquals(Map.of(generateKey, (long) round + 1), engine.getRuntimeService().getVariable(id,
                cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
            if (first != second) assertMaterialScope(current.get(1), Set.of("s2"));
            for (Task rework : current) {
                Map<String, Object> variables = new HashMap<>();
                var reworkForm = new BpmFormVersionDO().setId(102L).setFields(List.of(
                        "{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                        "{\"type\":\"ClothingAiImageGenerator\",\"field\":\"arbitrary_result_uuid\"}"));
                service.scopeForm(rework, reworkForm, variables, new HashMap<>());
                var restored = (Map<?, ?>) variables.get("arbitrary_result_uuid");
                assertNotNull(restored);
                var rows = (List<Map<String, Object>>) restored.get("styles");
                String oldTask = previous.getTaskIdsJson().get(rework.getAssignee());
                rows.forEach(row -> {
                    assertEquals("READY", row.get("status"));
                    assertEquals("prompt-" + oldTask, ((Map<?, ?>) row.get("config")).get("prompt"));
                    assertEquals(Long.valueOf(rework.getAssignee()), next.getAssigneesJson().get(row.get("sourceStyleId")));
                    assertFalse(((List<?>) row.get("batches")).isEmpty());
                });
                assertTrue(next.getResultsJson().isEmpty());
            }
        }
        verify(outputs, times(2)).invalidateFrom(id, generateKey, model);
        assertEquals("COMPLETED", batch.get().getStatus());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void returnedTaskMarkersRollbackWithRealEngineAndDoNotTouchAnotherInstance(boolean parallelTarget) {
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> makers = dispatch(id, 1, 2);
        complete(makers.get(0), "s1", "s3");
        complete(makers.get(1), "s2");
        Task review = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).singleResult();
        String other = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        Task otherTask = engine.getTaskService().createTaskQuery().processInstanceId(other).singleResult();
        var tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "styleAssignmentService", mock(BpmStyleAssignmentService.class));
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", mock(BpmApprovedStyleOutputService.class));
        ReflectionTestUtils.setField(tasks, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(tasks, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(tasks, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(tasks, "commentService", mock(cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService.class));
        String target = parallelTarget ? generateKey : dispatchKey;
        createdTasks.clear();
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> engine.getManagementService().executeCommand(context -> {
            tasks.returnTask(99L, model, review, model.getMainProcess().getFlowElement(target),
                    new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                            .setId(review.getId()).setTargetTaskDefinitionKey(target).setReason("回滚原因"));
            // 同 command 的 SQL 查询可能仍返回旧审核任务，必须核验创建事件中的真正目标实体。
            assertEquals(parallelTarget ? 2 : 1, createdTasks.size());
            for (Task returned : createdTasks) {
                assertEquals(id, returned.getProcessInstanceId());
                assertEquals(target, returned.getTaskDefinitionKey());
                assertNotEquals(review.getId(), returned.getId());
                assertEquals(review.getId(), engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnSourceTaskId"));
                assertEquals(99L, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnerId"));
                assertEquals("回滚原因", engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnReason"));
                assertEquals(1L, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnCount"));
            }
            throw new IllegalStateException("模拟外层业务失败");
        }));
        assertEquals("模拟外层业务失败", failure.getMessage());
        assertNull(engine.getRuntimeService().getVariable(id,
            cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
        assertNull(engine.getRuntimeService().getVariable(other,
            cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
        assertNotNull(engine.getTaskService().createTaskQuery().taskId(review.getId()).singleResult());
        assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(target).count());
        for (Task rolledBack : createdTasks) {
            assertNull(engine.getTaskService().createTaskQuery().taskId(rolledBack.getId()).singleResult());
            assertEquals(0, engine.getHistoryService().createHistoricVariableInstanceQuery()
                    .taskId(rolledBack.getId()).variableName("notificationReturnSourceTaskId").count());
        }
        assertNull(engine.getTaskService().getVariableLocal(otherTask.getId(), "notificationReturnSourceTaskId"));
        assertNull(engine.getRuntimeService().getVariable(id, "notificationReturnSourceTaskId"));
        // 同线程异常后再次正常创建同一目标，不能残留退回上下文。
        engine.getTaskService().complete(review.getId());
        String fresh = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        for (Task normal : dispatch(fresh, 1, 2)) {
            assertNull(engine.getTaskService().getVariableLocal(normal.getId(), "notificationReturnSourceTaskId"));
        }
    }

    @Test void ordinaryReturnCountsPersistPerInstanceAndTargetAcrossResubmission() {
        var tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "styleAssignmentService", mock(BpmStyleAssignmentService.class));
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", mock(BpmApprovedStyleOutputService.class));
        ReflectionTestUtils.setField(tasks, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(tasks, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(tasks, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(tasks, "commentService", mock(cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService.class));
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        String other = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        for (long round = 1; round <= 3; round++) {
            Task source = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
            engine.getTaskService().complete(source.getId());
            Task generate = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
            assertNull(engine.getTaskService().getVariableLocal(generate.getId(), "notificationReturnCount"));
            engine.getManagementService().executeCommand(context -> {
                tasks.returnTask(99L, model, generate, model.getMainProcess().getFlowElement(dispatchKey),
                    new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                        .setId(generate.getId()).setTargetTaskDefinitionKey(dispatchKey).setReason("普通退回"));
                return null;
            });
            Task returned = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
            engine.getTaskService().setAssignee(returned.getId(), "88");
            engine.getTaskService().setAssignee(returned.getId(), "99");
            assertEquals(round, engine.getTaskService().getVariableLocal(returned.getId(), "notificationReturnCount"));
            assertEquals(Map.of(dispatchKey, round), engine.getRuntimeService().getVariable(id,
                cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
        }
        // 同一实例另一个目标独立累计，不能按全流程历史任务粗略计数。
        Task dispatchTask = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        engine.getTaskService().complete(dispatchTask.getId());
        Task generate = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        engine.getTaskService().complete(generate.getId());
        Task review = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        engine.getManagementService().executeCommand(context -> {
            tasks.returnTask(99L, model, review, model.getMainProcess().getFlowElement(generateKey),
                new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                    .setId(review.getId()).setTargetTaskDefinitionKey(generateKey).setReason("另一个目标"));
            return null;
        });
        assertEquals(Map.of(dispatchKey, 3L, generateKey, 1L), engine.getRuntimeService().getVariable(id,
            cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
        assertNull(engine.getRuntimeService().getVariable(other,
            cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext.COUNTS_VARIABLE));
    }

    @Test void incompleteInvalidOrNonAdjacentBatchCannotBeReusedForReviewReturn() {
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> tasks = dispatch(id, 1, 2);
        complete(tasks.get(0), "s1", "s3"); complete(tasks.get(1), "s2");
        Task review = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).singleResult();
        var previous = batch.get();
        for (String status : List.of("ACTIVE", "INVALID")) {
            previous.setStatus(status);
            assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                    () -> service.beforeReturn(review, generateKey, model));
            assertSame(previous, batch.get());
        }
        previous.setStatus("COMPLETED");
        var saved = new LinkedHashMap<>(previous.getResultsJson());
        previous.getResultsJson().clear();
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.beforeReturn(review, generateKey, model));
        previous.setResultsJson(saved);
        UserTask target = (UserTask) model.getMainProcess().getFlowElement(generateKey);
        target.getOutgoingFlows().add(new SequenceFlow(generateKey, "other_branch"));
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.beforeReturn(review, generateKey, model));
        assertEquals("COMPLETED", previous.getStatus());
        assertSame(previous, batch.get());
    }

    @Test void disabledOriginalHandlerCannotStartAReworkRound() {
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> tasks = dispatch(id, 1, 2);
        complete(tasks.get(0), "s1", "s3"); complete(tasks.get(1), "s2");
        Task review = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).singleResult();
        var users = (AdminUserApi) ReflectionTestUtils.getField(service, "adminUserApi");
        doThrow(new cn.iocoder.yudao.framework.common.exception.ServiceException(999, "用户停用")).when(users).validateUserList(anyCollection());
        var previous = batch.get();
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.beforeReturn(review, generateKey, model));
        assertSame(previous, batch.get());
        assertEquals("COMPLETED", previous.getStatus());
        assertNotNull(engine.getTaskService().createTaskQuery().taskId(review.getId()).singleResult());
    }

    private void assertMaterialScope(Task task, Set<String> expected) {
        BpmFormService forms = (BpmFormService) ReflectionTestUtils.getField(service, "formService");
        BpmFormVersionDO form = new BpmFormVersionDO().setId(102L)
                .setFields(new ArrayList<>(forms.getFormVersion(102L).getFields()));
        Map<String, Object> variables = new HashMap<>(Map.of("stray", "secret", "arbitrary_result_uuid",
                BpmStyleAssignmentServiceTest.result("s1", "s2", "s3")));
        Map<String, Object> slots = new HashMap<>(Map.of("unrelated_slot", "secret"));
        service.scopeForm(task, form, variables, slots);
        assertEquals(Set.of("materials"), slots.keySet());
        List<?> own = (List<?>) ((Map<?, ?>) slots.get("materials")).get("styles");
        assertEquals(expected, own.stream().map(style -> ((Map<?, ?>) style).get("id")).collect(java.util.stream.Collectors.toSet()));
        assertFalse(variables.containsKey("stray"));
        if (batch.get().getReworkSourceTaskId().isBlank()) {
            assertFalse(variables.containsKey("arbitrary_result_uuid"));
        } else {
            List<?> restored = (List<?>) ((Map<?, ?>) variables.get("arbitrary_result_uuid")).get("styles");
            assertEquals(expected, restored.stream().map(style -> ((Map<?, ?>) style).get("sourceStyleId"))
                    .collect(java.util.stream.Collectors.toSet()));
        }
        assertTrue(form.getFields().get(1).contains("\"assignmentScoped\":true"));
    }

    private void useDynamicNodes() {
        dispatchKey = "Activity_dispatch_new";
        generateKey = "Activity_generate_new";
        reviewKey = "Activity_review_new";
        deployModel();
    }

    private String startDispatchRound(boolean sequential) {
        UserTask node = (UserTask) model.getMainProcess().getFlowElement(dispatchKey);
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setInputDataItem("dispatchUsers"); loop.setElementVariable("dispatchUser");
        loop.setSequential(sequential);
        loop.setCompletionCondition(sequential ? "${nrOfCompletedInstances>=nrOfInstances}" : "${nrOfCompletedInstances>0}");
        node.setLoopCharacteristics(loop);
        engine.getRepositoryService().createDeployment().addBpmnModel("dispatch-multi.bpmn", model).deploy();
        return engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product", Map.of(
                PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES, Map.of(dispatchKey, List.of(10L, 20L, 30L)))).getId();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void orSignWinnerCreatesOneBatchAndStalePeersCannotRedispatch(boolean dynamic) {
        if (dynamic) useDynamicNodes();
        String id = startDispatchRound(false);
        var peers = engine.getTaskService().createTaskQuery().processInstanceId(id).list();
        assertEquals(3, peers.size());
        Task winner = peers.stream().filter(task -> "20".equals(task.getAssignee())).findFirst().orElseThrow();
        var workers = dispatch(winner, 1, 2, "BY_STYLE");
        assertEquals(2, workers.size());
        assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(dispatchKey).count());
        assertEquals(winner.getId(), batch.get().getSourceTaskId());
        assertEquals(1L, batch.get().getId());
        for (Task peer : peers) {
            assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                    () -> dispatch(peer, 8, 9, "BY_STYLE"));
        }
        assertEquals(1L, batch.get().getId());
        assertEquals(Set.of(1L, 2L), new HashSet<>(batch.get().getAssigneesJson().values()));
        assertEquals(winner.getId(), service.getOrSignDispatchSource(workers.get(0), dispatchKey, model).getId());
        // 通过真实输入槽位入口验证，不能从自动取消同伴的局部变量取分配。
        var taskService = new BpmTaskServiceImpl();
        var models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(workers.get(0).getProcessDefinitionId())).thenReturn(model);
        ReflectionTestUtils.setField(taskService, "modelService", models);
        ReflectionTestUtils.setField(taskService, "styleAssignmentService", service);
        ReflectionTestUtils.setField(taskService, "approvedStyleOutputService", mock(BpmApprovedStyleOutputService.class));
        var binding = new BpmFormInputBinding();
        binding.setTargetField("materials"); binding.setSourceNodeKey(dispatchKey);
        binding.setSourceField("arbitrary_dispatch_uuid"); binding.setSourceFormVersionId(101L);
        Map<String, Object> inputs = ReflectionTestUtils.invokeMethod(taskService, "resolveInputSlotValues", workers.get(0), List.of(binding));
        assertEquals(engine.getHistoryService().createHistoricTaskInstanceQuery().taskId(winner.getId())
                .includeTaskLocalVariables().singleResult().getTaskLocalVariables().get("arbitrary_dispatch_uuid"), inputs.get("materials"));
        complete(workers.get(0), "s1", "s3");
        assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
        complete(workers.get(1), "s2");
        assertEquals(1, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
    }

    @Test void sequentialDispatchStillWaitsForAllApprovals() {
        String id = startDispatchRound(true);
        assertTrue(dispatch(id, 1, 2).isEmpty());
        assertNull(batch.get());
        assertTrue(dispatch(id, 3, 3).isEmpty());
        assertNull(batch.get());
        Task last = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        var workers = dispatch(id, 4, 5);
        assertEquals(2, workers.size());
        assertEquals(last.getId(), batch.get().getSourceTaskId());
        assertEquals(Set.of(4L, 5L), new HashSet<>(batch.get().getAssigneesJson().values()));
    }

    @Test void orSignReturnStartsFreshRoundAndDoesNotExposeOldResult() {
        String id = startDispatchRound(false);
        Task firstWinner = engine.getTaskService().createTaskQuery().processInstanceId(id).list().get(0);
        Task oldWorker = dispatch(firstWinner, 1, 1, "UNIFIED").get(0);
        service.beforeReturn(oldWorker, dispatchKey);
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.getOrSignDispatchSource(oldWorker, dispatchKey, model));
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(id)
                .moveActivityIdTo(generateKey, dispatchKey).changeState();
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.getOrSignDispatchSource(oldWorker, dispatchKey, model));
        var peers = engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(dispatchKey).list();
        assertEquals(3, peers.size());
        Task nextWinner = peers.stream().filter(task -> !task.getAssignee().equals(firstWinner.getAssignee())).findFirst().orElseThrow();
        Task newWorker = dispatch(nextWinner, 3, 3, "UNIFIED").get(0);
        assertEquals(2L, batch.get().getId());
        assertEquals(nextWinner.getId(), service.getOrSignDispatchSource(newWorker, dispatchKey, model).getId());
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.getOrSignDispatchSource(oldWorker, dispatchKey, model));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"UNIFIED", "BY_STYLE"})
    void allStylesAssignedToOnePersonCreateOnlyOneTodo(String mode) {
        useDynamicNodes();
        String id = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product").getId();
        List<Task> tasks = dispatch(id, 7, 7, mode);
        assertEquals(1, tasks.size());
        assertEquals("7", tasks.get(0).getAssignee());
        assertEquals(Set.of(7L), new HashSet<>(batch.get().getAssigneesJson().values()));
        assertEquals(generateKey, batch.get().getTargetNodeKey());
        assertTrue(service.isScoped(tasks.get(0)));
        assertMaterialScope(tasks.get(0), Set.of("s1", "s2", "s3"));
        complete(tasks.get(0), "s1", "s2", "s3");
        assertEquals(1, engine.getTaskService().createTaskQuery().processInstanceId(id).taskDefinitionKey(reviewKey).count());
        assertEquals(3, ((List<?>) ((Map<?, ?>) service.aggregate(id, generateKey).get("arbitrary_result_uuid")).get("styles")).size());
    }

}
