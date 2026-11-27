package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskFreezeGuardTest {
    @InjectMocks ClothingTaskFreezeGuard guard;
    @Mock ClothingTaskMapper mapper;
    @Mock cn.iocoder.yudao.module.clothing.service.nodepage.ClothingTaskClaimService claimService;
    @Mock cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService imageEvaluationService;
    @Mock TaskService flowable;
    @Mock HistoryService history;
    @Mock cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageReturnPolicy returnPolicy;
    @Mock PlatformTransactionManager transactions;
    @Mock cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService styleAssignmentService;
    AutoCloseable mocks;
    ProceedingJoinPoint point;
    ClothingTaskDO business;
    Signature signature;
    Task task;
    @BeforeEach void setup() {
        mocks=MockitoAnnotations.openMocks(this);
        point=mock(ProceedingJoinPoint.class); signature=mock(Signature.class); when(point.getSignature()).thenReturn(signature);
        when(signature.getName()).thenReturn("approveTask");
        when(point.getArgs()).thenReturn(new Object[]{7L,new BpmTaskApproveReqVO().setId("task")});
        TaskQuery query=mock(TaskQuery.class,RETURNS_SELF); when(flowable.createTaskQuery()).thenReturn(query);
        task=mock(Task.class); when(query.singleResult()).thenReturn(task); when(task.getProcessInstanceId()).thenReturn("p");
        var nativeQuery = mock(org.flowable.task.api.NativeTaskQuery.class, RETURNS_SELF);
        when(flowable.createNativeTaskQuery()).thenReturn(nativeQuery); when(nativeQuery.singleResult()).thenReturn(task);
        business=new ClothingTaskDO().setId(1L).setFrozen(true);
        when(mapper.selectOne(any(com.baomidou.mybatisplus.core.toolkit.support.SFunction.class),any())).thenReturn(business);
        when(mapper.selectInstanceForUpdate("p")).thenReturn(business);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }
    @AfterEach void close() throws Exception { mocks.close(); }
    @Test void genericApprovalCannotBypassFrozenBusiness() throws Throwable {
        assertThrows(ServiceException.class,()->guard.guard(point));
        verify(point,never()).proceed(); verify(transactions).rollback(any());
    }
    @Test void internalReturnOverloadAlsoChecksFrozenBusiness() throws Throwable {
        when(signature.getName()).thenReturn("returnTask");
        when(point.getArgs()).thenReturn(new Object[]{7L,new org.flowable.bpmn.model.BpmnModel(),task,null,null});
        assertThrows(ServiceException.class,()->guard.guard(point)); verify(point,never()).proceed();
    }
    @Test void unfreezeRestoresOriginalApproval() throws Throwable {
        business.setFrozen(false); when(point.proceed()).thenReturn("approved");
        assertEquals("approved",guard.guard(point)); verify(transactions).commit(any());
    }
    @Test void otherWorkflowsKeepOriginalTransactionSemantics() throws Throwable {
        when(mapper.selectOne(any(com.baomidou.mybatisplus.core.toolkit.support.SFunction.class),any())).thenReturn(null);
        when(point.proceed()).thenReturn("unchanged");
        assertEquals("unchanged",guard.guard(point)); verifyNoInteractions(transactions);
    }
    @Test void frozenTaskCannotExecuteFormAction() throws Throwable {
        when(signature.getName()).thenReturn("execute"); when(point.getArgs()).thenReturn(new Object[]{task,new Object()});
        assertThrows(ServiceException.class,()->guard.guard(point)); verify(point,never()).proceed();
    }
    @Test void failedActionRecordIsCommittedBeforeRethrowingOriginalFailure() throws Throwable {
        business.setFrozen(false); when(signature.getName()).thenReturn("execute");
        when(point.getArgs()).thenReturn(new Object[]{task,new Object()});
        RuntimeException error=new RuntimeException("AI接口失败"); when(point.proceed()).thenThrow(error);
        assertSame(error,assertThrows(RuntimeException.class,()->guard.guard(point)));
        verify(transactions).commit(any()); verify(transactions,never()).rollback(any());
    }
    @Test void genericReturnEnforcesPolicyUnderLockAndSyncsRunningNode() throws Throwable {
        business.setFrozen(false); when(signature.getName()).thenReturn("returnTask");
        var request = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                .setId("task").setTargetTaskDefinitionKey("dispatch").setReason("重新分发");
        when(point.getArgs()).thenReturn(new Object[]{7L, request});
        Task next = mock(Task.class); when(next.getTaskDefinitionKey()).thenReturn("dispatch"); when(next.getName()).thenReturn("分发");
        when(flowable.createTaskQuery().list()).thenReturn(java.util.List.of(next));
        guard.guard(point);
        verify(returnPolicy).validateReturn(task, "dispatch", "重新分发");
        verify(mapper).updateById(argThat((ClothingTaskDO value) -> "RUNNING".equals(value.getBusinessStatus()) && "dispatch".equals(value.getCurrentNodeKey())));
    }
    @Test void genericRejectWithNoRuntimeTasksSyncsRejectedStatus() throws Throwable {
        business.setFrozen(false); when(signature.getName()).thenReturn("rejectTask");
        var request = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO().setId("task").setReason("结束");
        when(point.getArgs()).thenReturn(new Object[]{7L, request, true});
        when(flowable.createTaskQuery().list()).thenReturn(java.util.List.of());
        guard.guard(point);
        verify(returnPolicy).validateReject(task, true, "结束");
        verify(mapper).updateById(argThat((ClothingTaskDO value) -> "REJECT".equals(value.getBusinessStatus())));
        verify(mapper).clearCurrentNode(1L);
    }
    @Test void policyFailurePreventsMutationAndRollsBack() throws Throwable {
        business.setFrozen(false); when(signature.getName()).thenReturn("rejectTask");
        var request = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO().setId("task").setReason("伪造");
        when(point.getArgs()).thenReturn(new Object[]{7L, request});
        doThrow(new ServiceException(100, "不允许终止")).when(returnPolicy).validateReject(task, false, "伪造");
        assertThrows(ServiceException.class, () -> guard.guard(point));
        verify(point, never()).proceed(); verify(transactions).rollback(any());
    }
    @Test void genericApprovalCannotBypassClaimAndRollsBack() throws Throwable {
        business.setFrozen(false);
        doThrow(new ServiceException(100, "请先领取任务")).when(claimService).requireClaimed(7L, task);
        assertThrows(ServiceException.class, () -> guard.guard(point));
        verify(point, never()).proceed(); verify(transactions).rollback(any());
    }
}
