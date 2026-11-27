package cn.iocoder.yudao.module.bpm.framework.web;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmApprovalDetailRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmProcessInstanceRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmStyleAssignmentResponseAdviceTest {
    @Test
    void masksBusinessAndGenericApprovalIncludingTimelineAttachments() {
        BpmStyleAssignmentService service = mock(BpmStyleAssignmentService.class);
        when(service.viewerStyleIds("p", 1L)).thenReturn(Set.of("mine"));
        BpmStyleAssignmentResponseAdvice advice = new BpmStyleAssignmentResponseAdvice();
        ReflectionTestUtils.setField(advice, "assignmentService", service);
        Map<String, Object> variables = Map.of("stylesField", Map.of("schemaVersion", 1, "styles", List.of(
                Map.of("id", "mine", "styleName", "本人"), Map.of("id", "other", "styleName", "其他人"))));
        BpmTaskRespVO mine = new BpmTaskRespVO().setAssignee(1L).setProcessInstanceId("p")
                .setFormVariables(variables).setAttachments(List.of("mine.png"));
        BpmTaskRespVO other = new BpmTaskRespVO().setAssignee(2L).setProcessInstanceId("p")
                .setFormVariables(variables).setInputSlotValues(variables).setAttachments(List.of("other.png"));
        mine.setChildren(List.of(other));
        BpmApprovalDetailRespVO.ActivityNodeTask activity = new BpmApprovalDetailRespVO.ActivityNodeTask()
                .setAssignee(2L).setAttachments(List.of("other.png"));
        BpmApprovalDetailRespVO detail = new BpmApprovalDetailRespVO()
                .setProcessInstance(new BpmProcessInstanceRespVO().setId("p").setFormVariables(variables))
                .setTodoTask(mine).setActivityNodes(List.of(new BpmApprovalDetailRespVO.ActivityNode().setTasks(List.of(activity))));
        advice.mask(CommonResult.success(detail), 1L);
        assertEquals(1, ((List<?>) ((Map<?, ?>) detail.getProcessInstance().getFormVariables().get("stylesField")).get("styles")).size());
        assertEquals(List.of("mine.png"), mine.getAttachments());
        assertTrue(other.getAttachments().isEmpty());
        assertTrue(activity.getAttachments().isEmpty());
        assertEquals(1, ((List<?>) ((Map<?, ?>) other.getInputSlotValues().get("stylesField")).get("styles")).size());
        verify(service, times(1)).viewerStyleIds("p", 1L);
    }

    @Test
    void leavesUnscopedAndAuthorizedProcessResponsesUnchanged() {
        BpmStyleAssignmentService service = mock(BpmStyleAssignmentService.class);
        BpmStyleAssignmentResponseAdvice advice = new BpmStyleAssignmentResponseAdvice();
        ReflectionTestUtils.setField(advice, "assignmentService", service);
        when(service.viewerStyleIds("ordinary", 1L)).thenReturn(null);
        Map<String, Object> variables = Map.of("arbitrary", Map.of("value", "保持原流程结构"));
        BpmProcessInstanceRespVO instance = new BpmProcessInstanceRespVO().setId("ordinary").setFormVariables(variables);
        advice.mask(CommonResult.success(new PageResult<>(List.of(instance), 1L)), 1L);
        assertSame(variables, instance.getFormVariables());
    }
}
