package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.ClothingTaskController;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.*;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskRestartTest {
    @Spy @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private ClothingTaskMapper mapper;
    @Mock private BpmProcessInstanceApi processInstanceApi;
    @Mock private AdminUserApi adminUserApi;
    @Mock private org.flowable.engine.TaskService flowableTaskService;
    private AutoCloseable mocks;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        doReturn(List.of(Map.<String, Object>of("nodeKey", "styling_output", "nodeName", "AI搭配方案输出")))
                .when(service).getPlanNodes();
        when(mapper.selectById(10L)).thenReturn(source());
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(inv -> {
            var task = inv.<ClothingTaskDO>getArgument(0);
            assertNull(task.getId());
            task.setId(20L);
            return 1;
        });
    }
    @AfterEach void cleanup() throws Exception { mocks.close(); }

    @Test void prefillContainsOnlyProductDataAndPlannedTimes() {
        var data = service.getRestartData(7L, 10L);
        assertNull(data.getId());
        assertEquals(10L, data.getSourceTaskId());
        assertEquals("JRN65631", data.getStyleNo());
        assertEquals(List.of("product.jpg"), data.getImages());
        assertEquals(Map.of("model", "模特A", "matchingReference", List.of("reference.jpg")), data.getExtension());
        assertNull(data.getProcessInstanceId());
        assertNull(data.getProcessStartTime());
        assertNull(data.getFrozen());
        assertNull(data.getCurrentNodeKey());
        assertEquals(List.of(Map.of("nodeKey", "styling_output", "nodeName", "AI搭配方案输出",
                "startTime", "2026-10-28 00:00:00")), data.getNodePlans());
        verify(mapper, never()).insert(any(ClothingTaskDO.class));
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }
    @Test void onlySourceOwnerCanReadPrefillOrCreateRestart() {
        assertEquals(TASK_ACCESS_DENIED.getCode(), assertThrows(ServiceException.class,
                () -> service.getRestartData(8L, 10L)).getCode());
        assertEquals(TASK_ACCESS_DENIED.getCode(), assertThrows(ServiceException.class,
                () -> service.createTask(8L, request(false))).getCode());
        verify(mapper, never()).insert(any(ClothingTaskDO.class));
    }
    @Test void onlyTerminatedSourcesMayBeRestarted() {
        for (String status : List.of("DRAFT", "RUNNING", "APPROVE", "REJECT")) {
            when(mapper.selectById(10L)).thenReturn(source().setBusinessStatus(status));
            assertEquals(TASK_RESTART_NOT_ALLOWED.getCode(), assertThrows(ServiceException.class,
                    () -> service.getRestartData(7L, 10L)).getCode());
            assertEquals(TASK_RESTART_NOT_ALLOWED.getCode(), assertThrows(ServiceException.class,
                    () -> service.createTask(7L, request(false))).getCode());
        }
        verify(mapper, never()).insert(any(ClothingTaskDO.class));
    }
    @Test void missingSourceCannotBeRestarted() {
        when(mapper.selectById(10L)).thenReturn(null);
        assertEquals(TASK_NOT_EXISTS.getCode(), assertThrows(ServiceException.class,
                () -> service.createTask(7L, request(false))).getCode());
    }
    @Test void createsIndependentDraftWithoutMutatingSourceOrCopyingRuntimeData() {
        var original = source();
        when(mapper.selectById(10L)).thenReturn(original);
        var request = request(false);
        request.setId(10L);
        assertEquals(20L, service.createTask(7L, request));
        ArgumentCaptor<ClothingTaskDO> inserted = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).insert(inserted.capture());
        var task = inserted.getValue();
        assertEquals(10L, task.getSourceTaskId());
        assertEquals("DRAFT", task.getBusinessStatus());
        assertFalse(task.getFrozen());
        assertNull(task.getProcessInstanceId());
        assertNull(task.getFreezePeriods());
        assertEquals(Map.of("model", "新模特"), task.getExtension());
        assertFalse(task.getNodePlans().get(0).containsKey("assignee"));
        assertEquals("TERMINATED", original.getBusinessStatus());
        assertEquals("old-process", original.getProcessInstanceId());
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }
    @Test void newProcessUsesNewBusinessKeyAndNoOldAssignments() {
        TaskQuery query = mock(TaskQuery.class, RETURNS_SELF);
        when(flowableTaskService.createTaskQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of());
        when(processInstanceApi.createProcessInstance(eq(7L), any())).thenReturn("new-process");
        assertEquals(20L, service.createTask(7L, request(true)));
        ArgumentCaptor<BpmProcessInstanceCreateReqDTO> dto = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(processInstanceApi).createProcessInstance(eq(7L), dto.capture());
        assertEquals("20", dto.getValue().getBusinessKey());
        assertEquals("clothing_new_product", dto.getValue().getProcessDefinitionKey());
        assertEquals("新模特", dto.getValue().getVariables().get("model"));
        assertFalse(dto.getValue().getVariables().containsKey("aiBatches"));
        assertFalse(dto.getValue().getVariables().containsKey("stylingAssignee"));
        verify(mapper, never()).updateById(argThat((ClothingTaskDO t) -> Objects.equals(10L, t.getId())));
    }
    @Test void draftUpdatePreservesTrustedSourceAndFiltersRuntimeFields() {
        var draft = new ClothingTaskDO().setId(20L).setSourceTaskId(10L).setBusinessStatus("DRAFT");
        draft.setCreator("7");
        when(mapper.selectById(20L)).thenReturn(draft);
        var req = request(false);
        req.setId(20L);
        req.setSourceTaskId(999L);
        service.updateTask(7L, req);
        verify(mapper).updateById(argThat((ClothingTaskDO t) -> Objects.equals(10L, t.getSourceTaskId())
                && Map.of("model", "新模特").equals(t.getExtension())));
    }
    @Test void normalDraftCannotAcquireSourceThroughUpdate() {
        var draft = new ClothingTaskDO().setId(20L).setBusinessStatus("DRAFT");
        draft.setCreator("7");
        when(mapper.selectById(20L)).thenReturn(draft);
        var req = request(false);
        req.setId(20L);
        service.updateTask(7L, req);
        verify(mapper).updateById(argThat((ClothingTaskDO t) -> t.getSourceTaskId() == null));
    }
    @Test void prefillEndpointRequiresCreatePermission() throws Exception {
        var annotation = ClothingTaskController.class.getMethod("getRestartData", Long.class).getAnnotation(PreAuthorize.class);
        assertEquals("@ss.hasPermission('clothing:task:create')", annotation.value());
    }
    @Test void changedPublishedNodesRejectStaleRestartBeforeWriting() {
        doReturn(List.of(Map.<String, Object>of("nodeKey", "new_node", "nodeName", "新节点")))
                .when(service).getPlanNodes();
        var error = assertThrows(ServiceException.class, () -> service.createTask(7L, request(true)));
        assertTrue(error.getMessage().contains("流程节点已更新"));
        verify(mapper, never()).insert(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }
    @Test void startingSavedRestartDraftAlsoRejectsStaleNodes() {
        var draft = new ClothingTaskDO().setId(20L).setSourceTaskId(10L).setBusinessStatus("DRAFT")
                .setNodePlans(List.of(Map.of("nodeKey", "removed", "nodeName", "已删除节点")));
        draft.setCreator("7");
        when(mapper.selectById(20L)).thenReturn(draft);
        var error = assertThrows(ServiceException.class, () -> service.startExistingTaskProcess(7L, 20L));
        assertTrue(error.getMessage().contains("流程节点已更新"));
        verifyNoInteractions(processInstanceApi);
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
    }
    private ClothingTaskSaveReqVO request(boolean submit) {
        var req = new ClothingTaskSaveReqVO();
        req.setSourceTaskId(10L);
        req.setStyleNo("JRN65631");
        req.setDevelopmentSeason("2027春");
        req.setCategoryName("卫衣");
        req.setVisualLevel("NORMAL");
        req.setMainPlatform("天猫唯品");
        req.setExtension(new LinkedHashMap<>(Map.of("model", "新模特", "aiBatches", List.of("old"), "stylingAssignee", 8L)));
        req.setNodePlans(List.of(new LinkedHashMap<>(Map.of("nodeKey", "styling_output", "nodeName", "AI搭配方案输出", "assignee", 8L))));
        req.setSubmit(submit);
        return req;
    }
    private ClothingTaskDO source() {
        var task = new ClothingTaskDO().setId(10L).setStyleNo("JRN65631").setBusinessStatus("TERMINATED")
                .setImages(List.of("product.jpg")).setProcessInstanceId("old-process").setFrozen(true)
                .setCurrentNodeKey("old_node").setProcessStartTime(java.time.LocalDateTime.of(2026, 10, 28, 0, 0))
                .setExtension(new LinkedHashMap<>(Map.of("model", "模特A", "matchingReference", List.of("reference.jpg"),
                        "aiBatches", List.of("old"), "stylingAssignee", 8L, "launchNodeBatchNo", "old-import")))
                .setNodePlans(List.of(new LinkedHashMap<>(Map.of("nodeKey", "styling_output", "nodeName", "AI搭配方案输出",
                        "startTime", "2026-10-28 00:00:00", "actualStartTime", "2026-10-28 01:00:00", "assignee", 8L))));
        task.setCreator("7");
        return task;
    }
}
