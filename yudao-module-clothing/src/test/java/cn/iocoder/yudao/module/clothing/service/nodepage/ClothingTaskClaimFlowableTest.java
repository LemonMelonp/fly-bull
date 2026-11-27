package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import org.flowable.bpmn.model.*;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.engine.*;
import org.flowable.engine.delegate.event.AbstractFlowableEngineEventListener;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实引擎验证领取本地变量、多人隔离、流转、转办、退回及历史保留。 */
class ClothingTaskClaimFlowableTest {
    private static ProcessEngine engine;
    private ClothingTaskClaimService service;
    private ClothingTaskMapper mapper;
    private ClothingReturnClaimResolver resolver;
    private BpmStyleAssignmentBatchMapper batches;
    private boolean legacyCreation;
    private boolean failReturnedCreation;
    private AbstractFlowableEngineEventListener listener;
    private final List<String> deployments = new ArrayList<>();

    @BeforeAll static void startEngine() {
        var config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:task_claim_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
    }

    @AfterAll static void closeEngine() { if (engine != null) engine.close(); }

    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(1L);
        service = new ClothingTaskClaimService();
        mapper = mock(ClothingTaskMapper.class);
        ReflectionTestUtils.setField(service, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(service, "repositoryService", engine.getRepositoryService());
        ReflectionTestUtils.setField(service, "businessMapper", mapper);
        ReflectionTestUtils.setField(service, "styleAssignmentService", mock(BpmStyleAssignmentService.class));
        resolver = new ClothingReturnClaimResolver();
        batches = mock(BpmStyleAssignmentBatchMapper.class);
        ReflectionTestUtils.setField(resolver, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(resolver, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(resolver, "repositoryService", engine.getRepositoryService());
        ReflectionTestUtils.setField(resolver, "batchMapper", batches);
        ReflectionTestUtils.setField(service, "returnClaimResolver", resolver);
        listener = new AbstractFlowableEngineEventListener(Set.of(FlowableEngineEventType.TASK_CREATED)) {
            @Override protected void taskCreated(FlowableEngineEntityEvent event) {
                var task = (org.flowable.task.service.impl.persistence.entity.TaskEntity) event.getEntity();
                BpmTaskReturnContext.markCreatedTask(task);
                if (legacyCreation && "work".equals(task.getTaskDefinitionKey())) {
                    task.setVariablesLocal(Map.of(REQUIRED, true, ASSIGNED_AT, task.getCreateTime().getTime()));
                } else service.taskCreated(task);
                if (failReturnedCreation && task.getVariableLocal(ClothingReturnClaimResolver.AUTO_FROM) != null) {
                    assertTrue(claimed(engine.getTaskService().getVariablesLocal(task.getId()), task.getAssignee()));
                    throw new IllegalStateException("rollback after automatic claim");
                }
            }
        };
        engine.getRuntimeService().addEventListener(listener);
    }

    @AfterEach void cleanup() {
        engine.getRuntimeService().removeEventListener(listener);
        deployments.forEach(id -> engine.getRepositoryService().deleteDeployment(id, true));
        TenantContextHolder.clear();
    }

    private String deploy(boolean requireClaim) {
        return deploy(requireClaim, false);
    }

    private String deploy(boolean requireClaim, boolean sequential) {
        var page = ClothingNodePageConfigTest.config("work").setRequireClaim(requireClaim);
        BpmnModel model = ClothingNodePageConfigTest.model("work", page);
        var process = model.getMainProcess();
        UserTask work = (UserTask) process.getFlowElement("work");
        work.setAssignee("${worker}");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setInputDataItem("workers"); loop.setElementVariable("worker");
        loop.setSequential(sequential); work.setLoopCharacteristics(loop);
        StartEvent start = new StartEvent(); start.setId("start"); process.addFlowElement(start);
        UserTask review = new UserTask(); review.setId("review"); review.setAssignee("9"); process.addFlowElement(review);
        EndEvent end = new EndEvent(); end.setId("end"); process.addFlowElement(end);
        for (String[] path : List.of(new String[]{"start", "work"}, new String[]{"work", "review"}, new String[]{"review", "end"})) {
            SequenceFlow flow = new SequenceFlow(path[0], path[1]); flow.setId(path[0] + "_to_" + path[1]);
            process.addFlowElement(flow);
        }
        String deployment = engine.getRepositoryService().createDeployment().tenantId("1")
                .addBpmnModel("claim.bpmn20.xml", model).deploy().getId();
        deployments.add(deployment);
        return engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
    }

    private String start(String definition, List<String> workers) {
        String instance = engine.getRuntimeService().startProcessInstanceById(definition, Map.of("workers", workers)).getId();
        when(mapper.selectForUpdate(1L)).thenReturn(new ClothingTaskDO().setId(1L)
                .setProcessInstanceId(instance).setBusinessStatus("RUNNING").setFrozen(false));
        return instance;
    }

    private Task task(String instance, String node, String assignee) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey(node)
                .taskAssignee(assignee).includeTaskLocalVariables().singleResult();
    }

    private void claim(Task task) {
        service.claim(Long.valueOf(task.getAssignee()), 1L, task.getProcessInstanceId(), task.getTaskDefinitionKey(), task.getId());
    }

    @Test void separateClaimsPreserveParallelJoinAndAdvanceToReview() {
        String instance = start(deploy(true), List.of("7", "8"));
        Task first = task(instance, "work", "7"), second = task(instance, "work", "8");
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, first));
        claim(first); claim(first);
        assertDoesNotThrow(() -> service.requireClaimed(7L, first));
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, second));
        engine.getTaskService().complete(first.getId());
        assertNull(task(instance, "review", "9"));
        claim(second); engine.getTaskService().complete(second.getId());
        Task review = task(instance, "review", "9"); assertNotNull(review);
        assertDoesNotThrow(() -> service.requireClaimed(9L, review));
        var historic = engine.getHistoryService().createHistoricTaskInstanceQuery().taskId(first.getId())
                .includeTaskLocalVariables().singleResult();
        assertEquals("FINISHED", info(historic, List.of(), System.currentTimeMillis()).status());
        assertEquals("7", variables(historic).get(CLAIMED_BY));
        assertEquals(1, engine.getTaskService().getTaskComments(first.getId(), "TASK_CLAIM_V1").size());
        engine.getTaskService().complete(review.getId());
        assertNull(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).singleResult());
    }

    @Test void transferKeepsTaskIdentityButRequiresNewAssigneeToClaim() {
        String instance = start(deploy(true), List.of("7"));
        Task previous = task(instance, "work", "7"); claim(previous);
        service.resetForTransfer(previous, 8L); engine.getTaskService().setAssignee(previous.getId(), "8");
        Task current = task(instance, "work", "8"); assertEquals(previous.getId(), current.getId());
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, current));
        assertThrows(ServiceException.class, () -> claim(previous));
        claim(current); assertDoesNotThrow(() -> service.requireClaimed(8L, current));
        assertEquals(1, periods(engine.getTaskService().getVariablesLocal(current.getId())).size());
        engine.getTaskService().complete(current.getId()); assertNotNull(task(instance, "review", "9"));
    }

    private void returnToWork(String instance) {
        Task review = task(instance, "review", "9");
        engine.getTaskService().setVariableLocal(review.getId(), "returnTargetNodeKey", "work");
        try (var ignored = BpmTaskReturnContext.open(instance, "work",
                Map.of("notificationReturnSourceTaskId", review.getId()))) {
            engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                    .moveActivityIdTo("review", "work").changeState();
        }
    }

    @Test void returningToOriginalWorkerAutomaticallyClaimsNewRound() {
        String instance = start(deploy(true), List.of("7"));
        Task first = task(instance, "work", "7"); claim(first); engine.getTaskService().complete(first.getId());
        returnToWork(instance);
        Task returned = task(instance, "work", "7"); assertNotEquals(first.getId(), returned.getId());
        assertDoesNotThrow(() -> service.requireClaimed(7L, returned));
        assertEquals(first.getId(), variables(returned).get(ClothingReturnClaimResolver.AUTO_FROM));
        assertEquals(returned.getCreateTime().getTime(), variables(returned).get(CLAIMED_AT));
        assertTrue(service.requiresManualHandling(returned));
        assertEquals(0, info(returned, List.of(), System.currentTimeMillis()).waitingDuration());
        claim(returned);
        assertEquals(1, engine.getTaskService().getTaskComments(returned.getId(), "TASK_CLAIM_RETURN_V1").size());
        engine.getTaskService().complete(returned.getId());
        assertNotNull(task(instance, "review", "9"));
    }

    @Test void parallelWorkersEachInheritOnlyTheirOwnClaimAndMustAllComplete() {
        String instance = start(deploy(true), List.of("7", "8"));
        Map<String, String> oldIds = new HashMap<>();
        for (String user : List.of("7", "8")) {
            Task old = task(instance, "work", user); oldIds.put(user, old.getId()); claim(old);
            engine.getTaskService().complete(old.getId());
        }
        returnToWork(instance);
        for (String user : List.of("7", "8")) {
            Task current = task(instance, "work", user);
            service.requireClaimed(Long.valueOf(user), current);
            assertEquals(oldIds.get(user), variables(current).get(ClothingReturnClaimResolver.AUTO_FROM));
        }
        engine.getTaskService().complete(task(instance, "work", "7").getId());
        assertNull(task(instance, "review", "9"));
        engine.getTaskService().complete(task(instance, "work", "8").getId());
        assertNotNull(task(instance, "review", "9"));
    }

    @Test void sequentialReturnRetainsScopeForLaterWorkerButNotFutureVisits() {
        String instance = start(deploy(true, true), List.of("7", "8"));
        for (String user : List.of("7", "8")) {
            Task old = task(instance, "work", user); claim(old); engine.getTaskService().complete(old.getId());
        }
        returnToWork(instance);
        for (String user : List.of("7", "8")) {
            Task current = task(instance, "work", user);
            service.requireClaimed(Long.valueOf(user), current);
            engine.getTaskService().complete(current.getId());
        }
        // 无真实退回上下文的新一轮不能被上一次顺序任务的标记污染。
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveActivityIdTo("review", "work").changeState();
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task(instance, "work", "7")));
    }

    @Test void changedWorkerAndOlderNonAdjacentClaimDoNotInherit() {
        String instance = start(deploy(true), List.of("7"));
        Task first = task(instance, "work", "7"); claim(first); engine.getTaskService().complete(first.getId());
        engine.getRuntimeService().setVariable(instance, "workers", List.of("8"));
        returnToWork(instance);
        Task changed = task(instance, "work", "8");
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, changed));
        claim(changed); engine.getTaskService().complete(changed.getId());
        engine.getRuntimeService().setVariable(instance, "workers", List.of("7"));
        returnToWork(instance);
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task(instance, "work", "7")));
    }

    @Test void unclaimedPreviousTaskDoesNotGrantReturnClaim() {
        String instance = start(deploy(true), List.of("7"));
        engine.getTaskService().complete(task(instance, "work", "7").getId());
        returnToWork(instance);
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task(instance, "work", "7")));
    }

    @Test void legacyReturnedTaskIsShownAsClaimedWithoutGetWritesAndPersistedOnceWhenHandling() {
        legacyCreation = true;
        String instance = start(deploy(true), List.of("7"));
        Task first = task(instance, "work", "7"); claim(first); engine.getTaskService().complete(first.getId());
        returnToWork(instance);
        Task current = task(instance, "work", "7");
        var inherited = resolver.inherited(current, variables(current), false);
        assertEquals("CLAIMED", info(current, List.of(), System.currentTimeMillis(), inherited).status());
        service.checkClaimedForRead(7L, current);
        assertFalse(claimed(engine.getTaskService().getVariablesLocal(current.getId()), "7"));
        assertTrue(engine.getTaskService().getTaskComments(current.getId(), "TASK_CLAIM_RETURN_V1").isEmpty());
        service.requireClaimed(7L, current); service.requireClaimed(7L, current);
        assertEquals(1, engine.getTaskService().getTaskComments(current.getId(), "TASK_CLAIM_RETURN_V1").size());
        service.resetForTransfer(current, 8L); engine.getTaskService().setAssignee(current.getId(), "8");
        Task transferred = task(instance, "work", "8");
        assertTrue(resolver.inherited(transferred, variables(transferred), false).isEmpty());
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, transferred));
        // 转回原处理人仍属于转办，不能再使用退回资格。
        service.resetForTransfer(transferred, 7L); engine.getTaskService().setAssignee(current.getId(), "7");
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task(instance, "work", "7")));
    }

    @Test void legacySequentialReturnCanResumeLaterWorker() {
        legacyCreation = true;
        String instance = start(deploy(true, true), List.of("7", "8"));
        for (String user : List.of("7", "8")) {
            Task old = task(instance, "work", user); claim(old); engine.getTaskService().complete(old.getId());
        }
        returnToWork(instance);
        for (String user : List.of("7", "8")) {
            Task current = task(instance, "work", user);
            service.requireClaimed(Long.valueOf(user), current);
            engine.getTaskService().complete(current.getId());
        }
        assertNotNull(task(instance, "review", "9"));
    }

    @Test void returnFailureRollsBackTasksClaimsAndDoesNotLeakReturnContext() {
        String instance = start(deploy(true), List.of("7"));
        Task first = task(instance, "work", "7"); claim(first); engine.getTaskService().complete(first.getId());
        String reviewId = task(instance, "review", "9").getId();
        failReturnedCreation = true;
        assertThrows(IllegalStateException.class, () -> returnToWork(instance));
        failReturnedCreation = false;
        assertEquals(reviewId, task(instance, "review", "9").getId());
        assertNull(task(instance, "work", "7"));
        assertEquals(1, engine.getHistoryService().createHistoricTaskInstanceQuery()
                .processInstanceId(instance).taskDefinitionKey("work").count());
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveActivityIdTo("review", "work").changeState();
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task(instance, "work", "7")));
    }

    @Test void newPublishedVersionDoesNotChangeOldInstance() {
        String legacy = deploy(false), latest = deploy(true);
        String oldInstance = start(legacy, List.of("7"));
        Task old = task(oldInstance, "work", "7");
        assertFalse(required(variables(old)));
        assertDoesNotThrow(() -> service.requireClaimed(7L, old));
        engine.getTaskService().complete(old.getId()); assertNotNull(task(oldInstance, "review", "9"));
        String newInstance = start(latest, List.of("7"));
        Task current = task(newInstance, "work", "7"); assertTrue(required(variables(current)));
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, current));
    }
}
