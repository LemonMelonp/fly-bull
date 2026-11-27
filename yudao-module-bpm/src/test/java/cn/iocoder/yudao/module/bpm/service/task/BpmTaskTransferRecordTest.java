package cn.iocoder.yudao.module.bpm.service.task;

import org.junit.jupiter.api.Test;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.task.api.TaskQuery;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmTaskTransferRecordTest {
    @Test void invalidPageCannotQueryEngine() {
        var service = new BpmTaskTransferRecordService();
        assertThrows(IllegalArgumentException.class, () -> service.page(1L, "t", 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.page(1L, "t", 1, 101));
    }
    @Test void strangerCannotReadRecords() {
        var service = new BpmTaskTransferRecordService();
        var history = mock(HistoryService.class);
        var tasks = mock(TaskService.class);
        var query = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        var processQuery = mock(HistoricProcessInstanceQuery.class, RETURNS_SELF);
        var taskQuery = mock(TaskQuery.class, RETURNS_SELF);
        var task = mock(HistoricTaskInstance.class);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
        when(task.getAssignee()).thenReturn("1"); when(task.getProcessInstanceId()).thenReturn("p");
        when(history.createHistoricProcessInstanceQuery()).thenReturn(processQuery);
        when(tasks.createTaskQuery()).thenReturn(taskQuery);
        when(tasks.getTaskComments("t", BpmTaskTransferRecordService.TYPE)).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "historyService", history);
        ReflectionTestUtils.setField(service, "taskService", tasks);
        assertThrows(IllegalArgumentException.class, () -> service.page(99L, "t", 1, 20));
        assertEquals(0L, service.page(1L, "t", 1, 20).getTotal());
    }
}