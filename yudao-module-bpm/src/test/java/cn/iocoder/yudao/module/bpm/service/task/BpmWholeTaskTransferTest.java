package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmWholeTaskTransferTest {
    private BpmStyleAssignmentBatchDO batch() {
        return new BpmStyleAssignmentBatchDO().setStatus("ACTIVE")
                .setStylesJson(List.of(Map.of("id", "s1"), Map.of("id", "s2")))
                .setAssigneesJson(new LinkedHashMap<>(Map.of("s1", 1L, "s2", 1L)))
                .setTaskIdsJson(new LinkedHashMap<>(Map.of("1", "task")))
                .setResultsJson(new LinkedHashMap<>(Map.of("task", Map.of("draft", "保留"))));
    }

    @Test void transfersAToBToCWithoutChangingTaskOrResults() {
        var service = new BpmStyleAssignmentService();
        var mapper = mock(BpmStyleAssignmentBatchMapper.class);
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        var batch = batch();
        var results = batch.getResultsJson();
        Task task = mock(Task.class);
        when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:1");
        when(task.getProcessInstanceId()).thenReturn("process");
        when(task.getTaskDefinitionKey()).thenReturn("node");
        when(task.getId()).thenReturn("task");
        when(task.getAssignee()).thenReturn("1", "2");
        when(mapper.latest("process", "node", true)).thenReturn(batch);
        service.transferWholeTask(task, 2L);
        assertEquals(Map.of("s1", 2L, "s2", 2L), batch.getAssigneesJson());
        service.transferWholeTask(task, 3L);
        assertEquals(Map.of("3", "task"), batch.getTaskIdsJson());
        assertEquals(Map.of("s1", 3L, "s2", 3L), batch.getAssigneesJson());
        assertSame(results, batch.getResultsJson());
        verify(mapper, times(2)).updateById(batch);
    }

    @Test void rejectsMultipleAssignees() {
        var batch = batch(); batch.getAssigneesJson().put("s2", 2L);
        assertThrows(RuntimeException.class, () -> BpmStyleAssignmentService.validateWholeTaskTransfer(batch, "task", "1"));
    }
    @Test void rejectsStaleRound() {
        var batch = batch().setStatus("INVALID");
        assertThrows(RuntimeException.class, () -> BpmStyleAssignmentService.validateWholeTaskTransfer(batch, "task", "1"));
    }
    @Test void rejectsContradictoryTaskMapping() {
        var batch = batch().setTaskIdsJson(Map.of("1", "other"));
        assertThrows(RuntimeException.class, () -> BpmStyleAssignmentService.validateWholeTaskTransfer(batch, "task", "1"));
    }
    @Test void rejectsMissingStyle() {
        var batch = batch(); batch.getAssigneesJson().remove("s2");
        assertThrows(RuntimeException.class, () -> BpmStyleAssignmentService.validateWholeTaskTransfer(batch, "task", "1"));
    }
}