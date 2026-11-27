package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.convert.task.BpmTaskConvert;
import cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskTimeoutHandlerTypeEnum;
import cn.iocoder.yudao.module.bpm.service.message.BpmMessageService;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskTimeoutReqDTO;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实 Flowable 任务实体，隔离数据库和通知网络。 */
class BpmTaskDueTimeTest {
    private static final Instant DUE = Instant.parse("2026-11-02T18:34:56Z");

    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
    }

    private TaskEntityImpl task(boolean hasDueTime) {
        TaskEntityImpl task = new TaskEntityImpl();
        task.setId("task-1");
        task.setName("页面制作");
        task.setAssignee("22");
        task.setTenantId("1");
        task.setDueDate(hasDueTime ? Date.from(DUE) : null);
        return task;
    }

    private ProcessInstance instance() {
        ProcessInstance instance = mock(ProcessInstance.class);
        when(instance.getProcessInstanceId()).thenReturn("process-1");
        when(instance.getName()).thenReturn("服装上新");
        return instance;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void assignedConversionCopiesActualTaskDueDateAsImmutableInstant(boolean hasDueTime) {
        TaskEntityImpl task = task(hasDueTime);
        var dto = BpmTaskConvert.INSTANCE.convert(instance(),
                new AdminUserRespDTO().setId(11L).setNickname("提交人"), task);
        assertEquals(hasDueTime ? DUE : null, dto.getDueTime());
        assertEquals("task-1", dto.getTaskId());
        assertEquals(22L, dto.getAssigneeUserId());
        if (hasDueTime) {
            task.getDueDate().setTime(0);
            assertEquals(DUE, dto.getDueTime());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void timeoutReminderCopiesEachCurrentTaskDueDate(boolean hasDueTime) {
        BpmTaskServiceImpl service = spy(new BpmTaskServiceImpl());
        BpmProcessInstanceService instances = mock(BpmProcessInstanceService.class);
        BpmMessageService messages = mock(BpmMessageService.class);
        ReflectionTestUtils.setField(service, "processInstanceService", instances);
        ReflectionTestUtils.setField(service, "messageService", messages);
        ProcessInstance processInstance = instance();
        when(instances.getProcessInstance("process-1")).thenReturn(processInstance);
        TaskEntityImpl first = task(hasDueTime);
        TaskEntityImpl second = task(!hasDueTime);
        second.setId("task-2");
        doReturn(List.of(first, second)).when(service)
                .getRunningTaskListByProcessInstanceId("process-1", true, "node");

        service.processTaskTimeout("process-1", "node", BpmUserTaskTimeoutHandlerTypeEnum.REMINDER.getType());

        var captured = ArgumentCaptor.forClass(BpmMessageSendWhenTaskTimeoutReqDTO.class);
        verify(messages, times(2)).sendMessageWhenTaskTimeout(captured.capture());
        var values = captured.getAllValues();
        assertEquals(hasDueTime ? DUE : null, values.get(0).getDueTime());
        assertEquals(hasDueTime ? null : DUE, values.get(1).getDueTime());
        assertEquals("task-1", values.get(0).getTaskId());
        assertEquals("task-2", values.get(1).getTaskId());
        assertEquals("服装上新", values.get(0).getProcessInstanceName());
        assertEquals(22L, values.get(0).getAssigneeUserId());
        first.setDueDate(Date.from(Instant.EPOCH));
        assertEquals(hasDueTime ? DUE : null, values.get(0).getDueTime());
    }
}