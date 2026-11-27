package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ClothingTaskReturnHistoryTest {

    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private ClothingTaskMapper mapper;
    @Mock private BpmTaskService bpmTaskService;

    @ParameterizedTest
    @ValueSource(strings = {"FIXED", "END", "LEGACY"})
    void freezesHistoryBeforeEngineRemovesCurrentTask(String mode) {
        when(mapper.selectForUpdate(1L)).thenReturn(business());
        Task task = mock(Task.class);
        when(task.getAssignee()).thenReturn("1");
        when(task.getProcessInstanceId()).thenReturn("process");
        when(task.getTaskDefinitionKey()).thenReturn("review");
        when(bpmTaskService.validateTask(1L, "task")).thenReturn(task);
        when(bpmTaskService.getTask("task")).thenReturn(task);
        var request = request();
        var stopped = new IllegalStateException("stop after engine call");
        if ("FIXED".equals(mode)) {
            doThrow(stopped).when(bpmTaskService).returnTask(eq(1L), any(BpmTaskReturnReqVO.class));
        } else if ("END".equals(mode)) {
            doThrow(stopped).when(bpmTaskService).rejectTask(eq(1L), any(BpmTaskRejectReqVO.class), eq(true));
        } else {
            doThrow(stopped).when(bpmTaskService).rejectTask(eq(1L), any(BpmTaskRejectReqVO.class));
        }

        assertSame(stopped, assertThrows(IllegalStateException.class, () -> {
            if ("LEGACY".equals(mode)) service.rejectTask(1L, "review", request);
            else service.reworkTask(1L, "review", request, "generation", "END".equals(mode));
        }));

        var order = inOrder(bpmTaskService);
        order.verify(bpmTaskService).saveTaskFormHistory(1L, "task", request.getHistoryFormVariables(),
                request.getHistoryFormReason());
        if ("FIXED".equals(mode)) {
            order.verify(bpmTaskService).returnTask(eq(1L), argThat(value ->
                    "task".equals(value.getId()) && "generation".equals(value.getTargetTaskDefinitionKey())));
        } else if ("END".equals(mode)) {
            order.verify(bpmTaskService).rejectTask(eq(1L), any(BpmTaskRejectReqVO.class), eq(true));
        } else {
            order.verify(bpmTaskService).rejectTask(eq(1L), any(BpmTaskRejectReqVO.class));
        }
        assertTrue(request.getVariables().isEmpty());
        verify(bpmTaskService, never()).approveTask(any(), any());
    }

    @Test
    void frozenTaskCannotSaveHistoryOrReturn() {
        when(mapper.selectForUpdate(1L)).thenReturn(business().setFrozen(true));

        assertThrows(ServiceException.class, () -> service.reworkTask(1L, "review", request(), "generation", false));

        verifyNoInteractions(bpmTaskService);
    }

    private ClothingTaskDO business() {
        return new ClothingTaskDO().setId(1L).setProcessInstanceId("process").setFrozen(false);
    }

    private ClothingTaskApproveReqVO request() {
        return new ClothingTaskApproveReqVO().setBusinessId(1L).setProcessInstanceId("process").setTaskId("task")
                .setReason("Adjust color").setVariables(Map.of("unsubmitted", true))
                .setHistoryFormVariables(Map.of("review", Map.of("styles", "original candidates")))
                .setHistoryFormReason("<p><strong>Adjust color</strong></p>");
    }
}
