package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskNodeRecordDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskNodeRecordMapper;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskReturnTest {
    @InjectMocks ClothingTaskServiceImpl service;
    @Mock ClothingTaskMapper mapper;
    @Mock ClothingTaskNodeRecordMapper records;
    @Mock BpmTaskService bpm;
    @Mock TaskService flowable;
    AutoCloseable mocks;
    TaskQuery query;
    ClothingTaskApproveReqVO request;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        var business = new ClothingTaskDO().setId(1L).setProcessInstanceId("instance").setBusinessStatus("RUNNING");
        when(mapper.selectForUpdate(1L)).thenReturn(business);
        Task current = mock(Task.class);
        when(current.getId()).thenReturn("task"); when(current.getAssignee()).thenReturn("7");
        when(current.getProcessInstanceId()).thenReturn("instance");
        when(current.getTaskDefinitionKey()).thenReturn("Review"); when(current.getName()).thenReturn("审核");
        when(bpm.validateTask(7L, "task")).thenReturn(current);
        when(bpm.getTask("task")).thenReturn(current);
        query = mock(TaskQuery.class, RETURNS_SELF);
        when(flowable.createTaskQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of());
        request = new ClothingTaskApproveReqVO().setBusinessId(1L).setProcessInstanceId("instance")
                .setTaskId("task").setReason("重新处理").setVariables(Map.of("unfinished", "must not save"));
    }
    @AfterEach void close() throws Exception { mocks.close(); }

    private void returnedToDispatch() {
        Task next = mock(Task.class);
        when(next.getTaskDefinitionKey()).thenReturn("Dispatch"); when(next.getName()).thenReturn("分发");
        when(query.list()).thenReturn(List.of(next));
    }
    private void assertRecord(String status) {
        var record = ArgumentCaptor.forClass(ClothingTaskNodeRecordDO.class);
        verify(records).insert(record.capture());
        assertEquals(status, record.getValue().getStatus());
        assertEquals("重新处理", record.getValue().getReason());
        assertEquals(Map.of(), record.getValue().getFormVariables());
    }
    @Test void legacyReturnRemainsRunningAndDoesNotSaveUnfinishedForm() {
        returnedToDispatch();
        service.rejectTask(7L, "Review", request);
        verify(bpm).rejectTask(eq(7L), any(BpmTaskRejectReqVO.class));
        verify(mapper).updateById(argThat((ClothingTaskDO row) -> "RUNNING".equals(row.getBusinessStatus())));
        verify(mapper).updateById(argThat((ClothingTaskDO row) -> "Dispatch".equals(row.getCurrentNodeKey())));
        verify(mapper, never()).clearCurrentNode(anyLong());
        assertRecord("RETURN");
    }
    @Test void legacyRejectEndClearsCurrentNodeAndRecordsReject() {
        service.rejectTask(7L, "Review", request);
        verify(mapper).updateById(argThat((ClothingTaskDO row) -> "REJECT".equals(row.getBusinessStatus())));
        verify(mapper).clearCurrentNode(1L);
        assertRecord("REJECT");
    }
    @Test void enhancedReturnUsesReturnApiWithReasonAndWhitelistedTarget() {
        returnedToDispatch();
        service.reworkTask(7L, "Review", request, "Dispatch", false);
        var api = ArgumentCaptor.forClass(BpmTaskReturnReqVO.class);
        verify(bpm).returnTask(eq(7L), api.capture());
        assertEquals("Dispatch", api.getValue().getTargetTaskDefinitionKey());
        assertEquals("重新处理", api.getValue().getReason());
        verify(bpm, never()).rejectTask(anyLong(), any(), anyBoolean());
        assertRecord("RETURN");
    }
    @Test void explicitEndUsesSeparateApiAndRejectStatus() {
        service.reworkTask(7L, "Review", request, null, true);
        verify(bpm).rejectTask(eq(7L), any(BpmTaskRejectReqVO.class), eq(true));
        verify(bpm, never()).returnTask(anyLong(), any());
        verify(mapper).updateById(argThat((ClothingTaskDO row) -> "REJECT".equals(row.getBusinessStatus())));
        assertRecord("REJECT");
    }
    @Test void blankReturnReasonIsRejectedBeforeEngineAndRecordWrites() {
        request.setReason(" ");
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.reworkTask(7L, "Review", request, "Dispatch", false));
        verifyNoInteractions(bpm, records);
    }
}
