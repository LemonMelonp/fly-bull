package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_REJECT_HANDLER_TYPE;
import org.flowable.bpmn.model.*;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageReturnPolicyTest {
    @InjectMocks ClothingNodePageReturnPolicy policy;
    @Mock RepositoryService repository;
    @Mock HistoryService history;
    @Mock BpmStyleAssignmentService assignments;
    AutoCloseable mocks;
    Task task;
    BpmnModel model;
    ClothingNodePageConfig config;
    HistoricTaskInstanceQuery query;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        config = ClothingNodePageConfigTest.config("review").setReturnMode("SELECT").setReturnTargetNodeKeys(List.of("Work", "Dispatch"));
        model = ClothingNodePageConfigTest.model("Review", config);
        UserTask dispatch = user("Dispatch"), work = user("Work");
        model.getMainProcess().addFlowElement(dispatch); model.getMainProcess().addFlowElement(work);
        connect(dispatch, work); connect(work, (FlowNode) model.getFlowElement("Review"));
        task = mock(Task.class);
        when(task.getProcessDefinitionId()).thenReturn("published-v1");
        when(task.getProcessInstanceId()).thenReturn("instance");
        when(task.getTaskDefinitionKey()).thenReturn("Review");
        when(repository.getBpmnModel("published-v1")).thenReturn(model);
        query = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(query);
        var completedTasks = List.of(completed("Dispatch"), completed("Work"));
        when(query.list()).thenReturn(completedTasks);
    }
    @AfterEach void close() throws Exception { mocks.close(); }
    private static UserTask user(String key) { UserTask node = new UserTask(); node.setId(key); node.setName(key); return node; }
    private static void connect(FlowNode source, FlowNode target) {
        SequenceFlow flow = new SequenceFlow(); flow.setId(source.getId() + "_" + target.getId());
        flow.setSourceRef(source.getId()); flow.setTargetRef(target.getId());
        flow.setSourceFlowElement(source); flow.setTargetFlowElement(target);
        source.getOutgoingFlows().add(flow); target.getIncomingFlows().add(flow);
    }
    private static HistoricTaskInstance completed(String key) {
        var item = mock(HistoricTaskInstance.class); when(item.getTaskDefinitionKey()).thenReturn(key); return item;
    }
    @Test void oldJsonKeepsLegacyPolicy() {
        var old = JsonUtils.parseObject("{}", ClothingNodePageConfig.class);
        assertEquals("LEGACY", old.getReturnMode()); assertFalse(old.getAllowRejectEnd());
        assertTrue(old.getReturnTargetNodeKeys().isEmpty());
    }
    @Test void validatesModeAndTargetWhitelist() {
        assertDoesNotThrow(() -> ClothingNodePageReturnPolicy.validateConfig(config));
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateConfig(config.setReturnMode("ANY")));
        config.setReturnMode("FIXED");
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateConfig(config));
        config.setReturnTargetNodeKeys(List.of("Work", "Work")).setReturnMode("SELECT");
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateConfig(config));
        config.setReturnTargetNodeKeys(List.of());
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateConfig(config));
        config.setReturnTargetNodeKeys(List.of("../Work"));
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateConfig(config));
    }
    @Test void permitsUpstreamUserTasksWithoutFormsAndMultiInstanceTargets() {
        ((UserTask) model.getFlowElement("Dispatch")).setLoopCharacteristics(new MultiInstanceLoopCharacteristics());
        assertDoesNotThrow(() -> ClothingNodePageReturnPolicy.validateModel(model, "Review", config));
        assertEquals(List.of("Work", "Dispatch"), policy.targets(task, model, config).stream().map(item -> item.nodeKey()).toList());
        assertDoesNotThrow(() -> policy.validateReturn(task, "Dispatch", "需要重新分发"));
    }
    @Test void rejectsSelfDownstreamMissingAndNonUserTargets() {
        var downstream = user("After"); model.getMainProcess().addFlowElement(downstream);
        connect((FlowNode) model.getFlowElement("Review"), downstream);
        for (String target : List.of("Review", "After", "Missing")) {
            config.setReturnTargetNodeKeys(List.of(target));
            assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateModel(model, "Review", config));
        }
        ServiceTask service = new ServiceTask(); service.setId("Service"); model.getMainProcess().addFlowElement(service);
        connect(service, (FlowNode) model.getFlowElement("Review")); config.setReturnTargetNodeKeys(List.of("Service"));
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateModel(model, "Review", config));
    }
    @Test void cannotCrossParallelGateway() {
        var source = user("ParallelWork"); ParallelGateway gateway = new ParallelGateway(); gateway.setId("Fork");
        model.getMainProcess().addFlowElement(source); model.getMainProcess().addFlowElement(gateway);
        connect(source, gateway); connect(gateway, (FlowNode) model.getFlowElement("Review"));
        config.setReturnTargetNodeKeys(List.of("ParallelWork"));
        assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.validateModel(model, "Review", config));
    }
    @Test void cannotReturnToUnexecutedOrBatchIncompatibleTarget() {
        var completedDispatch = completed("Dispatch");
        when(query.list()).thenReturn(List.of(completedDispatch));
        assertEquals(List.of("Dispatch"), policy.targets(task, model, config).stream().map(item -> item.nodeKey()).toList());
        assertThrows(ServiceException.class, () -> policy.validateReturn(task, "Work", "返工"));
        doThrow(new ServiceException(100, "必须整轮退回分发")).when(assignments).validateReturnTarget(task, "Dispatch");
        assertTrue(policy.targets(task, model, config).isEmpty());
        assertThrows(ServiceException.class, () -> policy.validateReturn(task, "Dispatch", "返工"));
    }
    @Test void publishedVersionIsAuthoritativeAndLegacyAlsoRequiresReason() {
        assertEquals("SELECT", policy.config(task).getReturnMode());
        when(repository.getBpmnModel("published-v1")).thenReturn(ClothingNodePageConfigTest.model("Review", ClothingNodePageConfigTest.config("review")));
        assertThrows(ServiceException.class, () -> policy.validateReturn(task, "Work", " "));
        assertDoesNotThrow(() -> policy.validateReturn(task, "Work", "修改"));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, false, ""));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, false, "修改"));
    }
    @Test void legacyEndIsDisabledUnlessExplicitlyEnabled() {
        config.setReturnMode("LEGACY");
        when(repository.getBpmnModel("published-v1")).thenReturn(ClothingNodePageConfigTest.model("Review", config));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, false, "旧接口不能默认终止"));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, true, "显式请求也不能绕过开关"));
        config.setAllowRejectEnd(true);
        when(repository.getBpmnModel("published-v1")).thenReturn(ClothingNodePageConfigTest.model("Review", config));
        assertDoesNotThrow(() -> policy.validateReject(task, false, "明确开启旧策略终止"));
        assertDoesNotThrow(() -> policy.validateReject(task, true, "明确开启终止"));
    }
    @Test void legacyReturnToNodeDoesNotRequireEndPermission() {
        config.setReturnMode("LEGACY");
        var legacyModel = ClothingNodePageConfigTest.model("Review", config);
        BpmnModelUtils.addExtensionElement(legacyModel.getFlowElement("Review"), USER_TASK_REJECT_HANDLER_TYPE, "2");
        when(repository.getBpmnModel("published-v1")).thenReturn(legacyModel);
        assertDoesNotThrow(() -> policy.validateReject(task, false, "退回修改不终止"));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, true, "不能强制终止"));
    }
    @Test void endRequiresExplicitOperationAndPermission() {
        assertThrows(ServiceException.class, () -> policy.validateReject(task, true, "驳回"));
        config.setAllowRejectEnd(true);
        when(repository.getBpmnModel("published-v1")).thenReturn(ClothingNodePageConfigTest.model("Review", config));
        assertThrows(ServiceException.class, () -> policy.validateReject(task, false, "不能借旧接口终止"));
        assertDoesNotThrow(() -> policy.validateReject(task, true, "明确终止"));
    }
    @Test void disabledReturnDoesNotAllowForgedTarget() {
        config.setReturnMode("DISABLED"); when(repository.getBpmnModel("published-v1")).thenReturn(ClothingNodePageConfigTest.model("Review", config));
        assertThrows(ServiceException.class, () -> policy.validateReturn(task, "Dispatch", "返工"));
    }
    @Test void reasonAlwaysRequiredAndLimited() {
        for (String reason : new String[]{null, "", " ", "x".repeat(1001)})
            assertThrows(ServiceException.class, () -> ClothingNodePageReturnPolicy.requireReason(reason));
        assertDoesNotThrow(() -> ClothingNodePageReturnPolicy.requireReason(" x "));
    }
}
