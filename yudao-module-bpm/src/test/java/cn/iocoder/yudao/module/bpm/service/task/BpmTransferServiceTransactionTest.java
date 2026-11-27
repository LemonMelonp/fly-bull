package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskTransferReqVO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实 Spring 事务拦截完整服务；模拟资源用于核验各阶段回滚顺序，不替代数据库原子性测试。 */
class BpmTransferServiceTransactionTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5})
    void completeServiceCommitsOrRollsBackEveryMutationStage(int failAt) {
        TenantContextHolder.setTenantId(1L);
        try {
            var state = new ArrayList<String>();
            var manager = new AbstractPlatformTransactionManager() {
                protected Object doGetTransaction() { return new Object(); }
                protected void doBegin(Object tx, TransactionDefinition definition) { }
                protected void doCommit(DefaultTransactionStatus status) { }
                protected void doRollback(DefaultTransactionStatus status) { state.clear(); }
            };
            var service = spy(new BpmTaskServiceImpl());
            var task = mock(Task.class);
            when(task.getId()).thenReturn("task");
            when(task.getTenantId()).thenReturn("1");
            when(task.getAssignee()).thenReturn("1");
            when(task.getProcessInstanceId()).thenReturn("process");
            doReturn(task).when(service).validateTask(1L, "task");
            var tasks = mock(TaskService.class);
            when(tasks.getSubTasks("task")).thenReturn(List.of());
            when(tasks.getVariableLocal("task", BpmnVariableConstants.TASK_VARIABLE_STATUS))
                    .thenReturn(BpmTaskStatusEnum.RUNNING.getStatus());
            var users = mock(AdminUserApi.class);
            when(users.getUser(1L)).thenReturn(new AdminUserRespDTO().setId(1L).setNickname("原处理人").setStatus(0));
            when(users.getUser(2L)).thenReturn(new AdminUserRespDTO().setId(2L).setNickname("<img src=x>目标人").setStatus(0));
            var styles = mock(BpmStyleAssignmentService.class);
            var records = mock(BpmTaskTransferRecordService.class);
            var comments = mock(BpmCommentService.class);
            org.mockito.stubbing.Answer<Object> mutation = invocation -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                state.add(invocation.getMethod().getName());
                if (state.size() == failAt) throw new IllegalStateException("模拟阶段失败");
                return null;
            };
            doAnswer(mutation).when(styles).transferWholeTask(task, 2L);
            doAnswer(mutation).when(records).record(eq(task), any(), any(), any());
            doAnswer(mutation).when(comments).createComment(any(), any(), any(), any(), any(), any());
            doAnswer(mutation).when(tasks).setOwner("task", "1");
            doAnswer(invocation -> {
                var snapshot = TransactionSynchronizationManager.getSynchronizations().stream()
                        .filter(BpmTaskServiceImpl.TransferAssignmentSnapshot.class::isInstance)
                        .map(BpmTaskServiceImpl.TransferAssignmentSnapshot.class::cast).findFirst().orElseThrow();
                assertEquals("目标人", snapshot.target());
                return mutation.answer(invocation);
            }).when(tasks).setAssignee("task", "2");
            ReflectionTestUtils.setField(service, "taskService", tasks);
            ReflectionTestUtils.setField(service, "adminUserApi", users);
            ReflectionTestUtils.setField(service, "styleAssignmentService", styles);
            ReflectionTestUtils.setField(service, "transferRecordService", records);
            ReflectionTestUtils.setField(service, "commentService", comments);
            var factory = new ProxyFactory(service);
            factory.setProxyTargetClass(true);
            factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
            var proxy = (BpmTaskServiceImpl) factory.getProxy();
            var req = new BpmTaskTransferReqVO().setId("task").setAssigneeUserId(2L).setReason("交接说明");
            if (failAt == 0) {
                proxy.transferTask(1L, req);
                assertEquals(5, state.size());
            } else {
                assertThrows(IllegalStateException.class, () -> proxy.transferTask(1L, req));
                assertTrue(state.isEmpty());
            }
            assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        } finally {
            TenantContextHolder.clear();
        }
    }
}