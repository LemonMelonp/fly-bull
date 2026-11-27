package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.HashMap;
import java.util.List;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ClothingTaskNodeStatusTest {
    private Task active(String node, long start) {
        Task task = mock(Task.class);
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getCreateTime()).thenReturn(new Date(start));
        return task;
    }

    private HistoricTaskInstance ended(String node, BpmTaskStatusEnum status, long start, long end) {
        var task = mock(HistoricTaskInstance.class);
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getCreateTime()).thenReturn(new Date(start));
        when(task.getEndTime()).thenReturn(new Date(end));
        var variables = new HashMap<String, Object>();
        variables.put(TASK_VARIABLE_STATUS, status.getStatus());
        when(task.getTaskLocalVariables()).thenReturn(variables);
        return task;
    }

    private HistoricTaskInstance returned(String source, String target, long start, long end) {
        var task = ended(source, BpmTaskStatusEnum.RETURN, start, end);
        task.getTaskLocalVariables().put("returnTargetNodeKey", target);
        return task;
    }

    @Test void initialActiveAndFinishedNodesAreIndependentOfCurrentDownstreamNode() {
        assertEquals("WAIT", ClothingTaskNodeStatus.calculate("output", List.of(active("output", 10)), List.of()));
        assertEquals("APPROVE", ClothingTaskNodeStatus.calculate("output", List.of(active("review", 30)),
                List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20))));
        assertEquals("NOT_STARTED", ClothingTaskNodeStatus.calculate("output", List.of(active("other", 10)), List.of()));
    }

    @Test void returnShowsDifferentStatesForSenderAndReceiver() {
        var history = List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20),
                returned("review", "output", 30, 40));
        var active = List.of(active("output", 40));
        assertEquals("REWORK", ClothingTaskNodeStatus.calculate("output", active, history));
        assertEquals("RETURN", ClothingTaskNodeStatus.calculate("review", active, history));
    }

    @Test void resubmissionDoesNotRemainReturnedAndApprovalClearsRework() {
        var history = List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20),
                returned("review", "output", 30, 40), ended("output", BpmTaskStatusEnum.APPROVE, 40, 50));
        assertEquals("REPROCESSING", ClothingTaskNodeStatus.calculate("review", List.of(active("review", 60)), history));
        assertEquals("APPROVE", ClothingTaskNodeStatus.calculate("output", List.of(active("review", 60)), history));
        var approved = new java.util.ArrayList<>(history);
        approved.add(ended("review", BpmTaskStatusEnum.APPROVE, 60, 70));
        assertEquals("APPROVE", ClothingTaskNodeStatus.calculate("review", List.of(active("next", 80)), approved));
        assertEquals("WAIT", ClothingTaskNodeStatus.calculate("review", List.of(active("review", 90)), approved));
    }

    @Test void repeatedReworkUsesNewestRound() {
        var history = List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20),
                returned("review", "output", 30, 40), ended("output", BpmTaskStatusEnum.APPROVE, 40, 50),
                returned("review", "output", 60, 70));
        assertEquals("REWORK", ClothingTaskNodeStatus.calculate("output", List.of(active("output", 70)), history));
        assertEquals("RETURN", ClothingTaskNodeStatus.calculate("review", List.of(active("output", 70)), history));
        assertEquals("REPROCESSING", ClothingTaskNodeStatus.calculate("review", List.of(active("review", 90)), history));
    }

    @Test void partiallyCompletedMultiInstanceNodeIsNotCompleted() {
        assertEquals("WAIT", ClothingTaskNodeStatus.calculate("output", List.of(active("output", 10)),
                List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20))));
        var history = List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20),
                returned("review", "output", 30, 40), ended("output", BpmTaskStatusEnum.APPROVE, 40, 60));
        assertEquals("REWORK", ClothingTaskNodeStatus.calculate("output", List.of(active("output", 41)), history));
    }

    @Test void canceledPeersCannotOverwriteReturnOrApprovedOrSignResult() {
        assertEquals("RETURN", ClothingTaskNodeStatus.calculate("review", List.of(), List.of(
                returned("review", "output", 10, 20), ended("review", BpmTaskStatusEnum.CANCEL, 11, 21))));
        assertEquals("APPROVE", ClothingTaskNodeStatus.calculate("review", List.of(), List.of(
                ended("review", BpmTaskStatusEnum.APPROVE, 10, 20), ended("review", BpmTaskStatusEnum.CANCEL, 11, 21))));
    }

    @Test void endingTheProcessKeepsActualNodeResults() {
        var history = List.of(ended("output", BpmTaskStatusEnum.APPROVE, 10, 20),
                ended("review", BpmTaskStatusEnum.REJECT, 30, 40),
                ended("other", BpmTaskStatusEnum.CANCEL, 30, 41));
        assertEquals("APPROVE", ClothingTaskNodeStatus.calculate("output", List.of(), history));
        assertEquals("REJECT", ClothingTaskNodeStatus.calculate("review", List.of(), history));
        assertEquals("CANCEL", ClothingTaskNodeStatus.calculate("other", List.of(), history));
    }

    @Test void oldApprovedRoundCannotOverwriteNewCanceledRound() {
        assertEquals("CANCEL", ClothingTaskNodeStatus.calculate("review", List.of(), List.of(
                ended("review", BpmTaskStatusEnum.APPROVE, 10, 20), ended("review", BpmTaskStatusEnum.CANCEL, 30, 40))));
    }

    @Test void unrelatedBranchReturnDoesNotMarkActiveNodeForRework() {
        assertEquals("WAIT", ClothingTaskNodeStatus.calculate("output", List.of(active("output", 10)),
                List.of(returned("review", "other", 30, 40))));
    }

    @Test void missingTaskStatusIsNotAssumedApprovedAndSkippedRemainsDistinct() {
        var missing = ended("output", BpmTaskStatusEnum.APPROVE, 10, 20);
        when(missing.getTaskLocalVariables()).thenReturn(null);
        assertEquals("UNKNOWN", ClothingTaskNodeStatus.calculate("output", List.of(), List.of(missing)));
        assertEquals("SKIP", ClothingTaskNodeStatus.calculate("output", List.of(),
                List.of(ended("output", BpmTaskStatusEnum.SKIP, 10, 20))));
    }
}
