package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import cn.iocoder.yudao.module.bpm.service.task.BpmProcessInstanceService;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskNodePlanSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.repository.ProcessDefinition;
import org.junit.jupiter.api.*;
import org.mockito.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskNodePlanUpdateTest {
    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private ClothingTaskMapper mapper;
    @Mock private PermissionService permissions;
    @Mock private BpmProcessInstanceService instances;
    @Mock private BpmProcessDefinitionService definitions;
    private AutoCloseable mocks;
    private ClothingTaskDO task;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        task = new ClothingTaskDO().setId(1L).setBusinessStatus("DRAFT")
                .setDeptId(10L)
                .setNodePlans(List.of(
                        Map.of("nodeKey", "styling_output", "nodeName", "AI搭配方案输出", "endTime", "2026-10-28 00:00:00"),
                        Map.of("nodeKey", "retouch", "nodeName", "修图", "endTime", "2026-11-11 00:00:00")));
        task.setCreator("7");
        when(mapper.selectForUpdate(1L)).thenReturn(task);
        var definition = mock(ProcessDefinition.class);
        when(definition.getId()).thenReturn("active-version");
        when(definitions.getActiveProcessDefinition("clothing_new_product")).thenReturn(definition);
        when(definitions.getProcessDefinitionBpmnModel("active-version")).thenReturn(model());
    }

    @AfterEach
    void cleanup() throws Exception { mocks.close(); }

    @Test
    void ownerCanCompleteDraftPlansUsingActiveModelWithoutOverwritingOtherTaskData() {
        var req = request();
        var result = service.updateNodePlan(7L, req);
        assertEquals("2026-10-28 09:00:00", result.get(0).get("startTime"));
        assertEquals("2026-10-29 09:00:00", result.get(0).get("endTime"));
        assertEquals("2026-11-11 00:00:00", result.get(1).get("endTime"));
        assertEquals(86400000L, ClothingNodePlans.plannedDurationByKey(result, "styling_output"));
        assertEquals(req.getEndTime(), ClothingNodePlans.deadlineByKey(result, "styling_output"));
        var saved = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).updateById(saved.capture());
        assertNull(saved.getValue().getBusinessStatus());
        assertNull(saved.getValue().getProcessInstanceId());
        assertNull(saved.getValue().getProcessStartTime());
        assertNull(saved.getValue().getExtension());
        verify(mapper).selectForUpdate(1L);
        verify(definitions).getActiveProcessDefinition("clothing_new_product");
        verifyNoInteractions(permissions, instances);
    }

    @Test
    void savingDraftReviewAddsAndReschedulesDispatchFromActiveModel() {
        var req = request();
        req.setNodeKey("styling_review");
        var saved = service.updateNodePlan(7L, req);
        var dispatch = ClothingNodePlans.findByKey(saved, "image_dispatch");
        assertEquals("2026-10-30 00:00:00", dispatch.get("startTime"));
        assertEquals("2026-10-30 23:59:59", dispatch.get("endTime"));
        task.setNodePlans(saved);
        req.setEndTime(req.getEndTime().plusDays(1));
        var moved = service.updateNodePlan(7L, req);
        assertEquals("2026-10-31 00:00:00", ClothingNodePlans.findByKey(moved, "image_dispatch").get("startTime"));
        assertEquals("2026-11-11 00:00:00", ClothingNodePlans.findByKey(moved, "retouch").get("endTime"));
        verify(definitions, times(2)).getActiveProcessDefinition("clothing_new_product");
    }

    @Test
    void allowsMissingPlanAndExplicitlyClearingDates() {
        task.setNodePlans(null);
        var req = request();
        req.setStartTime(null);
        var result = service.updateNodePlan(7L, req);
        assertEquals(1, result.size());
        assertNull(result.get(0).get("startTime"));
        task.setNodePlans(result);
        req.setEndTime(null);
        var cleared = service.updateNodePlan(7L, req);
        assertNull(cleared.get(0).get("startTime"));
        assertNull(cleared.get(0).get("endTime"));
    }

    @Test
    void recognizesLegacyNamePlanWithoutAddingDuplicateNode() {
        task.setNodePlans(List.of(Map.of("nodeName", "AI搭配方案输出", "endTime", "2026-10-28 00:00:00")));
        var result = service.updateNodePlan(7L, request());
        assertEquals(1, result.size());
        assertEquals("styling_output", result.get(0).get("nodeKey"));
    }

    @Test
    void rejectsReversedTimesAndNodesOutsideTheActiveModel() {
        var req = request();
        req.setEndTime(req.getStartTime().minusDays(1));
        assertEquals(TASK_NODE_PLAN_INVALID.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(7L, req)).getCode());
        req.setNodeKey("another-process-node");
        assertEquals(TASK_NODE_UNKNOWN.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(7L, req)).getCode());
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void managerMustHaveMatchingDataScopeAndOtherParticipantsCannotEdit() {
        assertEquals(TASK_ACCESS_DENIED.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(8L, request())).getCode());
        when(permissions.hasAnyPermissions(8L, "clothing:task:manage")).thenReturn(true);
        when(permissions.getDeptDataPermission(8L)).thenReturn(
                new DeptDataPermissionRespDTO().setAll(false).setDeptIds(Set.of(11L)));
        assertThrows(ServiceException.class, () -> service.updateNodePlan(8L, request()));
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        when(permissions.getDeptDataPermission(8L)).thenReturn(
                new DeptDataPermissionRespDTO().setAll(false).setDeptIds(Set.of(10L)));
        assertEquals(2, service.updateNodePlan(8L, request()).size());
        verify(mapper).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void rejectsRunningFinishedAlreadyStartedDraftAndMissingTasks() {
        for (String status : List.of("RUNNING", "APPROVE", "REJECT", "TERMINATED")) {
            task.setBusinessStatus(status);
            assertEquals(TASK_NODE_PLAN_NOT_EDITABLE.getCode(),
                    assertThrows(ServiceException.class, () -> service.updateNodePlan(7L, request())).getCode());
        }
        task.setBusinessStatus("DRAFT").setProcessInstanceId("already-started");
        assertEquals(TASK_NODE_PLAN_NOT_EDITABLE.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(7L, request())).getCode());
        verifyNoInteractions(definitions, instances);
        when(mapper.selectForUpdate(1L)).thenReturn(null);
        assertEquals(TASK_NOT_EXISTS.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(7L, request())).getCode());
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void managerCannotModifyRunningTaskEvenWithMatchingDataScope() {
        task.setBusinessStatus("RUNNING").setProcessInstanceId("running-instance");
        when(permissions.hasAnyPermissions(8L, "clothing:task:manage")).thenReturn(true);
        when(permissions.getDeptDataPermission(8L)).thenReturn(
                new DeptDataPermissionRespDTO().setAll(false).setDeptIds(Set.of(10L)));
        assertEquals(TASK_NODE_PLAN_NOT_EDITABLE.getCode(),
                assertThrows(ServiceException.class, () -> service.updateNodePlan(8L, request())).getCode());
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(definitions, instances);
    }

    private ClothingTaskNodePlanSaveReqVO request() {
        var req = new ClothingTaskNodePlanSaveReqVO();
        req.setId(1L);
        req.setNodeKey("styling_output");
        req.setStartTime(LocalDateTime.of(2026, 10, 28, 9, 0));
        req.setEndTime(LocalDateTime.of(2026, 10, 29, 9, 0));
        return req;
    }

    private BpmnModel model() {
        Process process = new Process();
        process.setId("clothing_new_product");
        StartEvent start = new StartEvent();
        start.setId("start");
        UserTask styling = new UserTask();
        styling.setId("styling_output");
        styling.setName("AI搭配方案输出");
        SequenceFlow flow = new SequenceFlow(start.getId(), styling.getId());
        flow.setId("flow");
        start.getOutgoingFlows().add(flow);
        process.addFlowElement(start);
        process.addFlowElement(styling);
        process.addFlowElement(flow);
        UserTask review = new UserTask();
        review.setId("styling_review");
        review.setName("AI搭配方案审核");
        UserTask dispatch = new UserTask();
        dispatch.setId("image_dispatch");
        dispatch.setName("AI图片生成任务分发");
        SequenceFlow toReview = new SequenceFlow(styling.getId(), review.getId());
        toReview.setId("toReview");
        SequenceFlow toDispatch = new SequenceFlow(review.getId(), dispatch.getId());
        toDispatch.setId("toDispatch");
        styling.getOutgoingFlows().add(toReview);
        review.getOutgoingFlows().add(toDispatch);
        process.addFlowElement(review);
        process.addFlowElement(dispatch);
        process.addFlowElement(toReview);
        process.addFlowElement(toDispatch);
        BpmnModel model = new BpmnModel();
        model.addProcess(process);
        return model;
    }
}
