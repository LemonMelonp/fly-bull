package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.behavior.BpmActivityBehaviorFactory;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.candidate.BpmTaskCandidateInvoker;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.candidate.strategy.form.BpmTaskCandidateFormUserStrategy;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.bpmn.model.*;
import org.flowable.engine.*;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.TASK_FORM_USER_INVALID;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 独立表单字段指派：稳定 field、真实用户 ID，以及变量写入后的真实 Flowable 任务分配。 */
class BpmFormUserAssignmentServiceTest {
    private static final String FIELD = "arbitrary_dispatch_user_uuid";
    private static ProcessEngine engine;
    private BpmFormUserAssignmentService service;
    private AdminUserApi users;
    private BpmnModel model;
    private BpmFormVersionDO form;
    private Task task;

    @BeforeAll
    static void startEngine() {
        BpmTaskCandidateFormUserStrategy strategy = new BpmTaskCandidateFormUserStrategy();
        BpmTaskCandidateInvoker invoker = mock(BpmTaskCandidateInvoker.class);
        when(invoker.calculateUsersByTask(any(DelegateExecution.class))).thenAnswer(invocation -> {
            DelegateExecution execution = invocation.getArgument(0);
            return "dispatch".equals(execution.getCurrentActivityId()) ? Set.of(99L)
                    : strategy.calculateUsersByTask(execution, FIELD);
        });
        BpmActivityBehaviorFactory factory = new BpmActivityBehaviorFactory();
        factory.setTaskCandidateInvoker(invoker);
        StandaloneInMemProcessEngineConfiguration config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:form_user_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        config.setActivityBehaviorFactory(factory);
        engine = config.buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        if (engine != null) engine.close();
    }

    @BeforeEach
    void setup() {
        service = new BpmFormUserAssignmentService();
        users = mock(AdminUserApi.class);
        ReflectionTestUtils.setField(service, "adminUserApi", users);
        form = new BpmFormVersionDO().setId(101L).setFields(List.of(
                "{\"type\":\"row\",\"children\":[{\"type\":\"UserSelect\",\"field\":\"" + FIELD
                        + "\",\"title\":\"任意名称\",\"$required\":true}]}"));
        model = new BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process();
        process.setId("form_user_dispatch");
        model.addProcess(process);
        StartEvent start = new StartEvent(); start.setId("start"); process.addFlowElement(start);
        UserTask dispatch = new UserTask(); dispatch.setId("dispatch"); dispatch.setFormKey("101");
        process.addFlowElement(dispatch);
        UserTask publish = new UserTask(); publish.setId("publish"); process.addFlowElement(publish);
        BpmnModelUtils.addCandidateElements(FORM_USER.getStrategy(), FIELD, publish);
        EndEvent end = new EndEvent(); end.setId("end"); process.addFlowElement(end);
        connect(start, dispatch); connect(dispatch, publish); connect(publish, end);
        task = mock(Task.class);
        when(task.getTaskDefinitionKey()).thenReturn("dispatch");
    }

    private void connect(FlowNode from, FlowNode to) {
        SequenceFlow flow = new SequenceFlow(from.getId(), to.getId());
        flow.setId(from.getId() + "_to_" + to.getId());
        from.getOutgoingFlows().add(flow); to.getIncomingFlows().add(flow);
        model.getMainProcess().addFlowElement(flow);
    }

    private Map<String, Object> prepare(Map<String, Object> submitted) {
        return service.prepareVariables(task, form, model, Map.of(FIELD, 88L), submitted);
    }

    @Test
    void normalizesSingleIdWithoutChangingOtherFieldsOrRequestMap() {
        Map<String, Object> request = Map.of(FIELD, "7", "note", "keep");
        Map<String, Object> result = prepare(request);
        assertEquals(7L, result.get(FIELD)); assertEquals("keep", result.get("note"));
        assertEquals("7", request.get(FIELD));
        verify(users).validateUserList(Set.of(7L));
    }

    @Test
    void missingCurrentSelectionMustNotReuseHistoricalAssignee() {
        for (Map<String, Object> submitted : Arrays.asList(null, Map.<String, Object>of(),
                Collections.singletonMap(FIELD, null), Map.<String, Object>of(FIELD, List.of()))) {
            ServiceException error = assertThrows(ServiceException.class, () -> prepare(submitted));
            assertEquals(TASK_FORM_USER_INVALID.getCode(), error.getCode());
            assertTrue(error.getMessage().contains("请选择处理人"));
        }
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "nickname", "NaN", "0", "-1", "1.2", "true", "1,2", "9223372036854775808"})
    void rejectsMalformedIds(String value) {
        assertThrows(ServiceException.class, () -> prepare(Map.of(FIELD, value)));
        verifyNoInteractions(users);
    }

    @Test
    void rejectsObjectsBooleansAndDecimals() {
        for (Object value : List.of(Map.of("id", 7), true, 1.2)) {
            assertThrows(ServiceException.class, () -> prepare(Map.of(FIELD, value)));
        }
    }

    @Test
    void rejectsMultipleUsersInSingleSelect() {
        assertThrows(ServiceException.class, () -> prepare(Map.of(FIELD, List.of(7, 8))));
    }

    @Test
    void supportsMultiSelectAndDeduplicatesRealIds() {
        useMultiple();
        assertEquals(List.of(7L, 8L), prepare(Map.of(FIELD, List.of("7", 8, 7L))).get(FIELD));
        verify(users).validateUserList(new LinkedHashSet<>(List.of(7L, 8L)));
    }

    @Test
    void invalidOrDisabledUserStopsApproval() {
        ServiceException disabled = new ServiceException(123, "用户已停用");
        doThrow(disabled).when(users).validateUserList(Set.of(7L));
        assertSame(disabled, assertThrows(ServiceException.class, () -> prepare(Map.of(FIELD, 7))));
    }

    @Test
    void doesNotInferSelfSelectedAssigneesOrOrdinarySelectorsByTitle() {
        configurePublish(APPROVE_USER_SELECT.getStrategy(), null);
        assertEquals(Map.of(), prepare(Map.of()));
        configurePublish(FORM_USER.getStrategy(), FIELD);
        form.setFields(List.of("{\"type\":\"select\",\"title\":\"处理人\",\"field\":\"" + FIELD + "\"}"));
        assertEquals(Map.of(), prepare(Map.of()));
        verifyNoInteractions(users);
    }

    @Test
    void preservesEarlierUserFieldsAndUnboundMainFormBehavior() {
        configurePublish(FORM_USER.getStrategy(), "earlierField");
        assertEquals(Map.of(), prepare(Map.of()));
        ((UserTask) model.getFlowElement("dispatch")).setFormKey(null);
        assertSame(Map.of(), prepare(Map.of()));
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "3"})
    void readOnlyOrHiddenFieldsDoNotRequireReselection(String permission) {
        BpmnModelUtils.addFormFieldsPermission(List.of(Map.of("field", FIELD, "permission", permission)),
                model.getFlowElement("dispatch"));
        assertEquals(Map.of(), prepare(Map.of()));
        verifyNoInteractions(users);
    }

    private void configurePublish(int strategy, String param) {
        UserTask publish = (UserTask) model.getFlowElement("publish");
        publish.getExtensionElements().clear();
        BpmnModelUtils.addCandidateElements(strategy, param, publish);
    }

    private void useMultiple() {
        form.setFields(List.of("{\"type\":\"UserSelect\",\"field\":\"" + FIELD
                + "\",\"$required\":true,\"props\":{\"multiple\":true}}"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void realFlowableReadsSavedSingleOrMultiUserSelection(boolean multiple) {
        UserTask publish = (UserTask) model.getFlowElement("publish");
        if (multiple) {
            useMultiple();
            MultiInstanceLoopCharacteristics loop = new MultiInstanceLoopCharacteristics();
            loop.setSequential(false); loop.setInputDataItem("unusedCollection"); loop.setElementVariable("unusedPerson");
            loop.setCompletionCondition("${ nrOfCompletedInstances >= nrOfInstances }");
            publish.setLoopCharacteristics(loop);
        }
        String deployment = engine.getRepositoryService().createDeployment()
                .addBpmnModel("form_user.bpmn20.xml", model).deploy().getId();
        try {
            String id = engine.getRuntimeService().startProcessInstanceByKey("form_user_dispatch", Map.of(FIELD, 88L)).getId();
            Task current = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
            assertThrows(ServiceException.class, () -> service.prepareVariables(current, form, model,
                    engine.getRuntimeService().getVariables(id), Map.of()));
            assertEquals(current.getId(), engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult().getId());
            Object selection = multiple ? List.of("7", "8") : "7";
            Map<String, Object> variables = service.prepareVariables(current, form, model,
                    engine.getRuntimeService().getVariables(id), Map.of(FIELD, selection));
            // 与 approveTask 一致：先写流程变量，再 complete，候选人策略此时才能读到本次选择。
            engine.getRuntimeService().setVariables(id, variables);
            engine.getTaskService().complete(current.getId());
            List<Task> nextTasks = engine.getTaskService().createTaskQuery().processInstanceId(id)
                    .taskDefinitionKey("publish").orderByTaskAssignee().asc().list();
            assertEquals(multiple ? List.of("7", "8") : List.of("7"), nextTasks.stream().map(Task::getAssignee).toList());
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment, true);
        }
    }
}
