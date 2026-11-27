package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.service.message.BpmMessageService;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskCreatedReqDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 只模拟业务读取与事务资源，不启动生产配置、不调用任何通知网络。 */
class BpmTaskAssignedNotificationTest {
    private BpmTaskServiceImpl service;
    private BpmMessageService messages;
    private TaskService tasks;
    private BpmProcessInstanceService instances;
    private final List<Integer> propagations = new ArrayList<>();

    @BeforeEach void setup() {
        service = new BpmTaskServiceImpl();
        messages = mock(BpmMessageService.class);
        tasks = mock(TaskService.class, RETURNS_DEEP_STUBS);
        instances = mock(BpmProcessInstanceService.class);
        var styles = mock(BpmStyleAssignmentService.class);
        when(styles.isScoped(any())).thenReturn(true);
        var history = mock(HistoryService.class);
        var historyQuery = mock(org.flowable.task.api.history.HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(historyQuery);
        when(historyQuery.listPage(0, 1)).thenReturn(List.of());
        var users = mock(AdminUserApi.class);
        when(users.getUser(99L)).thenReturn(new AdminUserRespDTO().setId(99L).setNickname("提交人"));
        ProcessInstance instance = mock(ProcessInstance.class);
        when(instance.getId()).thenReturn("p");
        when(instance.getProcessInstanceId()).thenReturn("p");
        when(instance.getStartUserId()).thenReturn("99");
        when(instance.getTenantId()).thenReturn("1");
        when(instances.getProcessInstance("p")).thenReturn(instance);
        ReflectionTestUtils.setField(service, "taskService", tasks);
        ReflectionTestUtils.setField(service, "processInstanceService", instances);
        ReflectionTestUtils.setField(service, "styleAssignmentService", styles);
        ReflectionTestUtils.setField(service, "historyService", history);
        ReflectionTestUtils.setField(service, "adminUserApi", users);
        ReflectionTestUtils.setField(service, "messageService", messages);
        ReflectionTestUtils.setField(service, "transactionManager", new AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                propagations.add(definition.getPropagationBehavior());
            }
            protected void doCommit(DefaultTransactionStatus status) { }
            protected void doRollback(DefaultTransactionStatus status) { }
        });
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach void cleanup() {
        TransactionSynchronizationManager.clear();
        TenantContextHolder.clear();
    }

    private Task task(String id, String user) {
        Task task = mock(Task.class);
        when(task.getId()).thenReturn(id);
        when(task.getAssignee()).thenReturn(user);
        when(task.getTenantId()).thenReturn("1");
        when(task.getProcessInstanceId()).thenReturn("p");
        var query = mock(org.flowable.task.api.TaskQuery.class, RETURNS_SELF);
        when(tasks.createTaskQuery().taskId(id)).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
        return task;
    }

    private void complete(int status) {
        var callbacks = TransactionSynchronizationManager.getSynchronizations();
        // 对应 Spring 在 afterCompletion 前清理同步列表的真实顺序。
        TransactionSynchronizationManager.clearSynchronization();
        callbacks.forEach(callback -> callback.afterCompletion(status));
        TransactionSynchronizationManager.initSynchronization();
    }

    @Test void firstDispatchReturnAndSecondSubmissionHaveIndependentNotifications() {
        for (String id : List.of("make-1", "review-1", "make-2", "review-2")) {
            Task task = task(id, id.startsWith("make") ? "1" : "2");
            service.processTaskAssigned(task);
            service.processTaskAssigned(task);
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
            complete(TransactionSynchronization.STATUS_COMMITTED);
        }
        var captured = ArgumentCaptor.forClass(BpmMessageSendWhenTaskCreatedReqDTO.class);
        verify(messages, times(4)).sendMessageWhenTaskAssigned(captured.capture());
        assertEquals(List.of("make-1", "review-1", "make-2", "review-2"),
                captured.getAllValues().stream().map(BpmMessageSendWhenTaskCreatedReqDTO::getTaskId).toList());
        assertEquals(Collections.nCopies(4, TransactionDefinition.PROPAGATION_REQUIRES_NEW), propagations);
    }

    @Test void parallelTasksAreNotDeduplicatedTogether() {
        service.processTaskAssigned(task("a", "1"));
        service.processTaskAssigned(task("b", "2"));
        complete(TransactionSynchronization.STATUS_COMMITTED);
        verify(messages, times(2)).sendMessageWhenTaskAssigned(any());
    }

    @Test void returnMetadataIsReadFromExactTaskAndNeverLeaksToResubmissionOrParallelTask() {
        for (String id : List.of("first", "return-1", "review-2", "return-2", "parallel")) {
            Task task = task(id, "1");
            if (id.startsWith("return")) {
                when(tasks.getVariableLocal(id, "notificationReturnSourceTaskId")).thenReturn("source-" + id);
                when(tasks.getVariableLocal(id, "notificationReturnerId")).thenReturn(99L);
                when(tasks.getVariableLocal(id, "notificationReturnReason")).thenReturn("原因-" + id);
            }
            service.processTaskAssigned(task);
            complete(TransactionSynchronization.STATUS_COMMITTED);
        }
        var captured = ArgumentCaptor.forClass(BpmMessageSendWhenTaskCreatedReqDTO.class);
        verify(messages, times(5)).sendMessageWhenTaskAssigned(captured.capture());
        assertEquals(List.of(false, true, false, true, false), captured.getAllValues().stream()
                .map(BpmMessageSendWhenTaskCreatedReqDTO::isReturned).toList());
        assertEquals("原因-return-1", captured.getAllValues().get(1).getReturnReason());
        assertEquals("原因-return-2", captured.getAllValues().get(3).getReturnReason());
        assertEquals("提交人", captured.getAllValues().get(1).getReturner());
    }

    @Test void ordinaryReviewNotifiesAgainForNewTaskInSameNode() {
        var styles = (BpmStyleAssignmentService) ReflectionTestUtils.getField(service, "styleAssignmentService");
        when(styles.isScoped(any())).thenReturn(false);
        var definitions = mock(cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService.class);
        when(definitions.getProcessDefinitionInfo(any())).thenReturn(
                new cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmProcessDefinitionInfoDO());
        var models = mock(cn.iocoder.yudao.module.bpm.service.definition.BpmModelService.class);
        var model = new org.flowable.bpmn.model.BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        var node = new org.flowable.bpmn.model.UserTask();
        node.setId("review");
        process.addFlowElement(node);
        model.addProcess(process);
        when(models.getBpmnModelByDefinitionId(any())).thenReturn(model);
        ReflectionTestUtils.setField(service, "bpmProcessDefinitionService", definitions);
        ReflectionTestUtils.setField(service, "modelService", models);
        ReflectionTestUtils.setField(service, "runtimeService", mock(org.flowable.engine.RuntimeService.class));
        for (String id : List.of("review-1", "review-2")) {
            Task task = task(id, "2");
            when(task.getTaskDefinitionKey()).thenReturn("review");
            service.processTaskAssigned(task);
            complete(TransactionSynchronization.STATUS_COMMITTED);
        }
        verify(messages, times(2)).sendMessageWhenTaskAssigned(any());
    }

    @Test void manualTransferBypassesNonScopedAutoApprovalAndKeepsDuplicateDeduplication() {
        var styles = (BpmStyleAssignmentService) ReflectionTestUtils.getField(service, "styleAssignmentService");
        when(styles.isScoped(any())).thenReturn(false);
        var definitions = mock(cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService.class);
        ReflectionTestUtils.setField(service, "bpmProcessDefinitionService", definitions);
        var task = task("transfer", "2");
        TransactionSynchronizationManager.registerSynchronization(new BpmTaskServiceImpl.TransferAssignmentSnapshot(
                "1", "transfer", "2", "原处理人", "目标人", "交接说明"));
        service.processTaskAssigned(task);
        service.processTaskAssigned(task);
        assertEquals(2, TransactionSynchronizationManager.getSynchronizations().size());
        complete(TransactionSynchronization.STATUS_COMMITTED);
        verifyNoInteractions(definitions);
        var capture = ArgumentCaptor.forClass(BpmMessageSendWhenTaskCreatedReqDTO.class);
        verify(messages).sendMessageWhenTaskAssigned(capture.capture());
        assertEquals("交接说明", capture.getValue().getTransferReason());
        // 下一事务即使有持久转办历史也不再跳过普通审批策略。
        when(tasks.getVariableLocal("transfer", "notificationTransferFromUserId")).thenReturn(99L);
        service.processTaskAssigned(task);
        complete(TransactionSynchronization.STATUS_COMMITTED);
        verify(definitions).getProcessDefinitionInfo(any());
        when(styles.isScoped(any())).thenReturn(true);
        service.processTaskAssigned(task("new-node", "2"));
        complete(TransactionSynchronization.STATUS_COMMITTED);
        verify(messages, times(2)).sendMessageWhenTaskAssigned(capture.capture());
        assertNull(capture.getValue().getTransferActor());
    }

    @Test void rollbackDoesNotQueryOrNotify() {
        service.processTaskAssigned(task("a", "1"));
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);
        verifyNoInteractions(messages, instances);
        assertTrue(propagations.isEmpty());
    }

    @Test void deletedTaskDoesNotNotifyEvenAfterCommit() {
        Task task = task("a", "1");
        service.processTaskAssigned(task);
        when(tasks.createTaskQuery().taskId("a").includeTaskLocalVariables().singleResult()).thenReturn(null);
        complete(TransactionSynchronization.STATUS_COMMITTED);
        verifyNoInteractions(messages);
    }

    @Test void mutableEntityDoesNotSendOldEventToNewAssignee() {
        Task task = task("a", "1");
        service.processTaskAssigned(task);
        when(task.getAssignee()).thenReturn("2");
        service.processTaskAssigned(task);
        complete(TransactionSynchronization.STATUS_COMMITTED);
        var captured = ArgumentCaptor.forClass(BpmMessageSendWhenTaskCreatedReqDTO.class);
        verify(messages).sendMessageWhenTaskAssigned(captured.capture());
        assertEquals(2L, captured.getValue().getAssigneeUserId());
    }
}