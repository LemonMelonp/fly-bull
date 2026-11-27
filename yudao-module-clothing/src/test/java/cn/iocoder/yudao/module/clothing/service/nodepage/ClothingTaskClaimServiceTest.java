package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.*;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.*;
import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskClaimServiceTest {
    @InjectMocks private ClothingTaskClaimService service;
    @Mock private TaskService taskService;
    @Mock private RepositoryService repositoryService;
    @Mock private ClothingTaskMapper businessMapper;
    @Mock private BpmStyleAssignmentService styleAssignmentService;
    @Mock private ClothingReturnClaimResolver returnClaimResolver;
    private AutoCloseable mocks;
    private Task task;
    private NativeTaskQuery locked;
    private ClothingTaskDO business;
    private Map<String, Object> values;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this); TenantContextHolder.setTenantId(1L);
        task = mock(Task.class);
        when(task.getId()).thenReturn("t"); when(task.getProcessInstanceId()).thenReturn("p");
        when(task.getTaskDefinitionKey()).thenReturn("work"); when(task.getAssignee()).thenReturn("7");
        when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:2:definition");
        when(task.getCreateTime()).thenReturn(new Date(1000));
        business = new ClothingTaskDO().setId(9L).setProcessInstanceId("p").setBusinessStatus("RUNNING").setFrozen(false);
        when(businessMapper.selectForUpdate(9L)).thenReturn(business);
        var query = mock(TaskQuery.class, RETURNS_SELF); when(taskService.createTaskQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
        locked = mock(NativeTaskQuery.class, RETURNS_SELF); when(taskService.createNativeTaskQuery()).thenReturn(locked);
        when(locked.singleResult()).thenReturn(task);
        values = new HashMap<>(Map.of(REQUIRED, true, ASSIGNED_AT, 1000L));
        when(taskService.getVariablesLocal("t")).thenAnswer(call -> new HashMap<>(values));
        doAnswer(call -> { values.putAll(call.getArgument(1)); return null; }).when(taskService).setVariablesLocal(eq("t"), anyMap());
    }
    @AfterEach void cleanup() throws Exception { TenantContextHolder.clear(); mocks.close(); }
    private void claim() { service.claim(7L, 9L, "p", "work", "t"); }

    @Test void claimIsIdempotentAndPreservesFirstTime() {
        claim(); var time = values.get(CLAIMED_AT); claim();
        assertEquals("7", values.get(CLAIMED_BY)); assertEquals(time, values.get(CLAIMED_AT));
        verify(taskService, times(1)).addComment(eq("t"), eq("p"), eq("TASK_CLAIM_V1"), anyString());
        var order = inOrder(businessMapper, styleAssignmentService, taskService, locked);
        order.verify(businessMapper).selectForUpdate(9L);
        order.verify(styleAssignmentService).lockBatches(task);
        order.verify(taskService).createNativeTaskQuery(); order.verify(locked).singleResult();
    }
    @Test void unclaimedCannotProcessButClaimedCan() {
        assertThrows(ServiceException.class, () -> service.requireClaimed(7L, task));
        claim(); assertDoesNotThrow(() -> service.requireClaimed(7L, task));
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, task));
    }
    @Test void oldTasksDoNotGainClaimRequirement() {
        values.clear(); assertDoesNotThrow(() -> service.requireClaimed(7L, task));
        assertFalse(service.requiresManualHandling(task));
        assertThrows(ServiceException.class, this::claim);
    }
    @Test void markedTasksNeverAutoApprove() { assertTrue(service.requiresManualHandling(task)); }
    @Test void frozenTaskCannotClaim() {
        business.setFrozen(true); assertThrows(ServiceException.class, this::claim);
        verify(taskService, never()).setVariablesLocal(anyString(), anyMap());
    }
    @Test void completedBusinessCannotClaim() {
        business.setBusinessStatus("APPROVE"); assertThrows(ServiceException.class, this::claim);
    }
    @Test void lockedTaskMustStillExistAndBelongToCurrentUser() {
        when(locked.singleResult()).thenReturn(null); assertThrows(ServiceException.class, this::claim);
        var changed = mock(Task.class); when(locked.singleResult()).thenReturn(changed);
        when(changed.getAssignee()).thenReturn("8"); assertThrows(ServiceException.class, this::claim);
        verify(taskService, never()).setVariablesLocal(anyString(), anyMap());
    }
    @Test void wrongInstanceOrNodeOrSuspensionCannotClaim() {
        assertThrows(ServiceException.class, () -> service.claim(7L, 9L, "wrong", "work", "t"));
        assertThrows(ServiceException.class, () -> service.claim(7L, 9L, "p", "wrong", "t"));
        when(task.isSuspended()).thenReturn(true); assertThrows(ServiceException.class, this::claim);
    }
    @Test void transferResetsCurrentClaimAndPreservesPreviousInterval() {
        claim(); service.resetForTransfer(task, 8L);
        assertEquals("", values.get(CLAIMED_BY)); assertEquals(0L, values.get(CLAIMED_AT));
        assertEquals(1, periods(values).size()); assertEquals("7", periods(values).get(0).get("userId"));
        when(task.getAssignee()).thenReturn("8");
        assertThrows(ServiceException.class, () -> service.requireClaimed(8L, task));
        service.claim(8L, 9L, "p", "work", "t"); assertDoesNotThrow(() -> service.requireClaimed(8L, task));
    }
    @Test void creationUsesDeployedConfigurationAndLeavesLegacyVersionAlone() {
        var config = ClothingNodePageConfigTest.config("work").setRequireClaim(true);
        when(repositoryService.getBpmnModel(task.getProcessDefinitionId())).thenReturn(ClothingNodePageConfigTest.model("work", config));
        service.taskCreated(task); assertEquals(true, values.get(REQUIRED));
        values.clear(); config.setRequireClaim(false);
        when(repositoryService.getBpmnModel(task.getProcessDefinitionId())).thenReturn(ClothingNodePageConfigTest.model("work", config));
        service.taskCreated(task); assertTrue(values.isEmpty());
    }
    @Test void anotherProcessIsUnchanged() {
        when(task.getProcessDefinitionId()).thenReturn("other:1:id");
        service.taskCreated(task); verifyNoInteractions(repositoryService);
    }
}
