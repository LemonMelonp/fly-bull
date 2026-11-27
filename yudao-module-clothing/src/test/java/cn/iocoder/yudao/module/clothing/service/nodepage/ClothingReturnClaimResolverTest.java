package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;

import java.util.*;

import static cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingReturnClaimResolverTest {
    @InjectMocks private ClothingReturnClaimResolver resolver;
    @Mock private HistoryService historyService;
    @Mock private RuntimeService runtimeService;
    @Mock private RepositoryService repositoryService;
    @Mock private BpmStyleAssignmentBatchMapper batchMapper;
    private AutoCloseable mocks;
    private Task task;
    private HistoricTaskInstance source;
    private HistoricTaskInstance old;
    private BpmStyleAssignmentBatchDO batch;
    private BpmStyleAssignmentBatchDO previous;
    private Map<String, Object> values;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        task = mock(Task.class);
        when(task.getId()).thenReturn("new"); when(task.getAssignee()).thenReturn("7");
        when(task.getTenantId()).thenReturn("1"); when(task.getProcessInstanceId()).thenReturn("p");
        when(task.getProcessDefinitionId()).thenReturn("definition"); when(task.getTaskDefinitionKey()).thenReturn("work");
        when(task.getFormKey()).thenReturn("101"); when(task.getCreateTime()).thenReturn(new Date(3000));
        source = historic("review"); when(source.getCreateTime()).thenReturn(new Date(2000));
        when(source.getTaskLocalVariables()).thenReturn(Map.of("returnTargetNodeKey", "work"));
        old = historic("old"); when(old.getCreateTime()).thenReturn(new Date(1000));
        when(old.getEndTime()).thenReturn(new Date(1500)); when(old.getAssignee()).thenReturn("7");
        when(old.getTaskDefinitionKey()).thenReturn("work"); when(old.getFormKey()).thenReturn("101");
        when(old.getTaskLocalVariables()).thenReturn(Map.of(REQUIRED, true, CLAIMED_BY, "7", CLAIMED_AT, 1100L));
        var root = mock(HistoricTaskInstanceQuery.class);
        var sourceQuery = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        var oldQuery = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(historyService.createHistoricTaskInstanceQuery()).thenReturn(root);
        when(root.taskId("review")).thenReturn(sourceQuery); when(sourceQuery.singleResult()).thenReturn(source);
        when(root.taskId("old")).thenReturn(oldQuery); when(oldQuery.singleResult()).thenReturn(old);
        batch = new BpmStyleAssignmentBatchDO().setId(2L).setProcessInstanceId("p").setSourceTaskId("dispatch")
                .setTargetNodeKey("work").setReworkSourceTaskId("review").setStatus("ACTIVE")
                .setTargetFormVersionId(101L).setAssigneesJson(Map.of("s1", 7L)).setTaskIdsJson(Map.of("7", "new"));
        previous = new BpmStyleAssignmentBatchDO().setId(1L).setStatus("INVALID").setTargetFormVersionId(101L)
                .setAssigneesJson(Map.of("s1", 7L)).setTaskIdsJson(Map.of("7", "old"));
        when(batchMapper.latest("p", "work", false)).thenReturn(batch);
        when(batchMapper.previousRound(batch)).thenReturn(previous);
        values = new HashMap<>(Map.of(REQUIRED, true, ASSIGNED_AT, 3000L,
                ClothingReturnClaimResolver.RETURN_SOURCE, "review"));
    }

    private HistoricTaskInstance historic(String id) {
        var item = mock(HistoricTaskInstance.class);
        when(item.getId()).thenReturn(id); when(item.getProcessInstanceId()).thenReturn("p");
        when(item.getProcessDefinitionId()).thenReturn("definition");
        return item;
    }
    @AfterEach void cleanup() throws Exception { mocks.close(); }

    @Test void exactReworkBatchInheritsClaimWithoutRestoringResultsOrOldTiming() {
        var inherited = resolver.inherited(task, values, false);
        assertEquals("old", inherited.get(ClothingReturnClaimResolver.AUTO_FROM));
        assertEquals(3000L, inherited.get(CLAIMED_AT)); assertEquals("7", inherited.get(CLAIMED_BY));
        assertFalse(values.containsKey(CLAIMED_AT));
        verify(batchMapper, never()).updateById(any(BpmStyleAssignmentBatchDO.class));
        verifyNoInteractions(runtimeService);
    }

    @Test void createdBatchCanBeUnboundUntilAfterReturnButExistingTaskMustBeBound() {
        batch.setTaskIdsJson(Map.of());
        assertFalse(resolver.inherited(task, values, true).isEmpty());
        assertTrue(resolver.inherited(task, values, false).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"redispatch", "invalid", "wrongSource", "wrongTask", "changedAssignment", "missingPrevious", "wrongForm", "unclaimed", "cancelled", "foreignInstance", "foreignDefinition", "wrongTarget"})
    void inconsistentOrNewAssignmentsNeverFallBackToOlderClaims(String mismatch) {
        switch (mismatch) {
            case "redispatch" -> batch.setReworkSourceTaskId("");
            case "invalid" -> batch.setStatus("INVALID");
            case "wrongSource" -> batch.setReworkSourceTaskId("other-review");
            case "wrongTask" -> batch.setTaskIdsJson(Map.of("7", "other"));
            case "changedAssignment" -> previous.setAssigneesJson(Map.of("s1", 8L));
            case "missingPrevious" -> when(batchMapper.previousRound(batch)).thenReturn(null);
            case "wrongForm" -> when(old.getFormKey()).thenReturn("102");
            case "unclaimed" -> when(old.getTaskLocalVariables()).thenReturn(Map.of(REQUIRED, true));
            case "cancelled" -> when(old.getDeleteReason()).thenReturn("MI_END");
            case "foreignInstance" -> when(source.getProcessInstanceId()).thenReturn("other");
            case "foreignDefinition" -> when(source.getProcessDefinitionId()).thenReturn("other");
            case "wrongTarget" -> when(source.getTaskLocalVariables()).thenReturn(Map.of("returnTargetNodeKey", "other"));
        }
        assertTrue(resolver.inherited(task, values, false).isEmpty());
    }

    @Test void anotherAssigneeCannotUsePreviousClaimAndTransferAlwaysRequiresAcceptance() {
        when(old.getAssignee()).thenReturn("8");
        assertTrue(resolver.inherited(task, values, false).isEmpty());
        when(old.getAssignee()).thenReturn("7");
        values.put(PERIODS, "[{\"assignedAt\":3000,\"claimedAt\":0,\"endTime\":4000,\"userId\":\"8\"}]");
        assertTrue(resolver.inherited(task, values, false).isEmpty());
    }
}
