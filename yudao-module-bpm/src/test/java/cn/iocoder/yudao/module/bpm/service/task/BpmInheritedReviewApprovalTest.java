package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelService;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 进入款式批次锁之前不能写审批任务，避免并发或签各持自己的任务锁。 */
class BpmInheritedReviewApprovalTest {
    @Test
    void cancelledPeerStopsBeforeTaskStatusCommentsOrCompletionAreWritten() {
        var service = spy(new BpmTaskServiceImpl());
        var task = mock(Task.class);
        when(task.getId()).thenReturn("review-task");
        when(task.getProcessInstanceId()).thenReturn("instance");
        when(task.getProcessDefinitionId()).thenReturn("definition");
        when(task.getTaskDefinitionKey()).thenReturn("review");
        doReturn(task).when(service).validateTask(9L, "review-task");

        var model = new BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        process.setId("clothing_new_product");
        var review = new UserTask();
        review.setId("review"); process.addFlowElement(review); model.addProcess(process);
        var models = mock(BpmModelService.class);
        when(models.getBpmnModelByDefinitionId("definition")).thenReturn(model);
        var instances = mock(BpmProcessInstanceService.class);
        var instance = mock(ProcessInstance.class);
        when(instances.getProcessInstance("instance")).thenReturn(instance);
        var assignees = mock(BpmFormUserAssignmentService.class);
        when(assignees.prepareVariables(any(), any(), any(), any(), any())).thenReturn(Map.of());
        var assignments = mock(BpmStyleAssignmentService.class);
        var stopped = new ServiceException(1009015000, "当前审核待办已处理或取消，请刷新页面");
        doThrow(stopped).when(assignments).prepareInheritedAssignments(eq(task), any(), eq(model));
        var engineTasks = mock(TaskService.class);
        var comments = mock(BpmCommentService.class);
        ReflectionTestUtils.setField(service, "modelService", models);
        ReflectionTestUtils.setField(service, "processInstanceService", instances);
        ReflectionTestUtils.setField(service, "formService", mock(BpmFormService.class));
        ReflectionTestUtils.setField(service, "aiImageReviewService", mock(BpmAiImageReviewService.class));
        ReflectionTestUtils.setField(service, "formUserAssignmentService", assignees);
        ReflectionTestUtils.setField(service, "approvedStyleOutputService", mock(BpmApprovedStyleOutputService.class));
        ReflectionTestUtils.setField(service, "styleAssignmentService", assignments);
        ReflectionTestUtils.setField(service, "taskService", engineTasks);
        ReflectionTestUtils.setField(service, "commentService", comments);

        var request = new BpmTaskApproveReqVO().setId("review-task").setReason("同意").setVariables(Map.of());
        assertSame(stopped, assertThrows(ServiceException.class, () -> service.approveTask(9L, request)));
        verifyNoInteractions(engineTasks, comments);
    }
}
