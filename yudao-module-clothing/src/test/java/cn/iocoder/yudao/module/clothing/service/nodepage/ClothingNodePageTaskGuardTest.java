package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Model;
import org.flowable.engine.repository.ModelQuery;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageTaskGuardTest {
    @InjectMocks private ClothingNodePageTaskGuard guard;
    @Mock private RepositoryService repositoryService;
    @Mock private TaskService flowableTaskService;
    @Mock private HistoryService historyService;
    @Mock private ClothingNodePageService nodePageService;
    @Mock private ClothingTaskMapper taskMapper;
    private AutoCloseable mocks;
    private Task task;
    private ProcessDefinition definition;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this); TenantContextHolder.setTenantId(1L);
        var query = mock(TaskQuery.class, RETURNS_SELF);
        when(flowableTaskService.createTaskQuery()).thenReturn(query);
        task = mock(Task.class);
        when(query.singleResult()).thenReturn(task);
        when(task.getTaskDefinitionKey()).thenReturn("NewNode");
        when(task.getProcessDefinitionId()).thenReturn("definition-1");
        when(task.getAssignee()).thenReturn("7");
        definition = mock(ProcessDefinition.class);
        when(repositoryService.getProcessDefinition("definition-1")).thenReturn(definition);
        when(definition.getKey()).thenReturn("clothing_new_product");
        when(repositoryService.getBpmnModel("definition-1"))
                .thenReturn(ClothingNodePageConfigTest.model("NewNode", ClothingNodePageConfigTest.config("test")));
        var modelQuery = mock(ModelQuery.class, RETURNS_SELF);
        var model = mock(Model.class);
        when(model.getId()).thenReturn("model-1");
        when(repositoryService.createModelQuery()).thenReturn(modelQuery);
        when(modelQuery.singleResult()).thenReturn(model);
        when(nodePageService.getConfig(7L, "model-1", "test"))
                .thenReturn(new ClothingNodePageRespVO().setNodeKey("NewNode").setCanHandle(false));
    }
    @AfterEach void cleanup() throws Exception { TenantContextHolder.clear(); mocks.close(); }

    @Test void bpmPermissionAloneCannotBypassDynamicHandlePermission() {
        assertThrows(ServiceException.class, () -> guard.validate(7L, "task-1", "approve"));
        verify(nodePageService).getConfig(7L, "model-1", "test");
        verifyNoInteractions(taskMapper);
    }
    @Test void nonAssigneeCannotUseDynamicPageOperations() {
        assertThrows(ServiceException.class, () -> guard.validate(8L, "task-1", "approve"));
        verifyNoInteractions(nodePageService);
    }
    @Test void suspendedTaskCannotBeHandled() {
        when(task.isSuspended()).thenReturn(true);
        assertThrows(ServiceException.class, () -> guard.validate(7L, "task-1", "approve"));
        verifyNoInteractions(nodePageService);
    }
    @Test void oldFixedNodesKeepTheirOriginalPermissionChain() {
        when(task.getTaskDefinitionKey()).thenReturn("styling_output");
        assertDoesNotThrow(() -> guard.validate(7L, "task-1", "approve"));
        verifyNoInteractions(repositoryService, nodePageService, taskMapper);
    }
    @Test void finishedDynamicTaskCannotWithdrawWithoutHandlePermission() {
        var query = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        var historic = mock(HistoricTaskInstance.class);
        when(historyService.createHistoricTaskInstanceQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(historic);
        when(historic.getTaskDefinitionKey()).thenReturn("NewNode");
        when(historic.getProcessDefinitionId()).thenReturn("definition-1");
        when(historic.getAssignee()).thenReturn("7");
        assertThrows(ServiceException.class, () -> guard.validate(7L, "finished-task", "withdraw"));
        verify(nodePageService).getConfig(7L, "model-1", "test");
        verify(query).taskTenantId("1");
        verifyNoInteractions(taskMapper);
    }
    @Test void unrelatedWorkflowAndUnconfiguredNodesAreUnchanged() {
        when(definition.getKey()).thenReturn("other_process");
        guard.validate(7L, "task-1", "approve");
        when(definition.getKey()).thenReturn("clothing_new_product");
        when(repositoryService.getBpmnModel("definition-1"))
                .thenReturn(ClothingNodePageConfigTest.model("NewNode", ClothingNodePageConfigTest.config("test").setEnabled(false)));
        guard.validate(7L, "task-1", "approve");
        verifyNoInteractions(nodePageService, taskMapper);
    }
}
