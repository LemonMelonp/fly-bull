package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.engine.TaskService;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskProcessStartTest {

    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private ClothingTaskMapper mapper;
    @Mock private BpmProcessInstanceApi processInstanceApi;
    @Mock private TaskService flowableTaskService;
    @Mock private AdminUserApi adminUserApi;
    private AutoCloseable mocks;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        TaskQuery query = mock(TaskQuery.class, RETURNS_SELF);
        when(flowableTaskService.createTaskQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of());
        when(processInstanceApi.createProcessInstance(eq(7L), any())).thenReturn("process-1");
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            invocation.<ClothingTaskDO>getArgument(0).setId(1L);
            return 1;
        });
    }

    @AfterEach
    void cleanup() throws Exception {
        mocks.close();
    }

    @Test
    void sameStyleNoCreatesIndependentProcessesWithDifferentTaskBusinessKeys() {
        var sequence = new java.util.concurrent.atomic.AtomicLong(10L);
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            invocation.<ClothingTaskDO>getArgument(0).setId(sequence.incrementAndGet());
            return 1;
        });
        when(processInstanceApi.createProcessInstance(eq(7L), any())).thenReturn("process-11", "process-12");
        assertEquals(11L, service.createTask(7L, request(true)));
        assertEquals(12L, service.createTask(7L, request(true)));
        var processes = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(processInstanceApi, times(2)).createProcessInstance(eq(7L), processes.capture());
        assertEquals(List.of("11", "12"), processes.getAllValues().stream()
                .map(BpmProcessInstanceCreateReqDTO::getBusinessKey).toList());
        var updates = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper, times(2)).updateById(updates.capture());
        assertEquals(List.of("process-11", "process-12"), updates.getAllValues().stream()
                .map(ClothingTaskDO::getProcessInstanceId).toList());
        verify(mapper, never()).selectStyleNoMatches(any());
    }

    @Test
    void importedDraftUsesServerStartTimeAndSameTimeInProcessVariables() {
        var task = draft().setExtension(Map.of("processStartTime", "伪造时间", "listingTime", "伪造上新时间"));
        when(mapper.selectById(1L)).thenReturn(task);
        LocalDateTime before = LocalDateTime.now();
        service.startExistingTaskProcess(7L, 1L);
        LocalDateTime started = assertStarted(task.getListingTime());
        assertFalse(started.isBefore(before));
        assertFalse(started.isAfter(LocalDateTime.now()));
    }

    @Test
    void manuallySavedDraftAlsoPersistsDerivedDispatchTimes() {
        var req = request(false);
        req.setNodePlans(List.of(
                Map.of("nodeKey", "styling_review", "nodeName", "AI搭配方案审核", "endTime", "2026-10-28 23:59:59"),
                Map.of("nodeKey", "image_dispatch", "nodeName", "AI图片生成任务分发")));
        service.createTask(7L, req);
        var inserted = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).insert(inserted.capture());
        assertEquals("2026-10-29 00:00:00", inserted.getValue().getNodePlans().get(1).get("startTime"));
        assertEquals("2026-10-29 23:59:59", inserted.getValue().getNodePlans().get(1).get("endTime"));
    }

    @Test
    void manuallyCreatedTaskKeepsUserSelectedStartTime() {
        var request = request(true);
        assertEquals(1L, service.createTask(7L, request));
        assertEquals(request.getProcessStartTime(), assertStarted(request.getListingTime()));
    }

    @Test
    void manuallySubmittedExistingDraftKeepsEditedStartTime() {
        var task = draft();
        when(mapper.selectById(1L)).thenReturn(task);
        var request = request(true);
        request.setId(1L);
        doAnswer(invocation -> {
            ClothingTaskDO update = invocation.getArgument(0);
            task.setProcessStartTime(update.getProcessStartTime());
            return 1;
        }).when(mapper).updateById(any(ClothingTaskDO.class));
        service.updateTask(7L, request);
        var updates = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper, times(2)).updateById(updates.capture());
        var start = updates.getAllValues().stream()
                .filter(update -> "RUNNING".equals(update.getBusinessStatus())).findFirst().orElseThrow();
        assertEquals(request.getProcessStartTime(), start.getProcessStartTime());
        var process = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(processInstanceApi).createProcessInstance(eq(7L), process.capture());
        assertEquals(request.getProcessStartTime(), process.getValue().getVariables().get("processStartTime"));
    }

    @Test
    void savingManualDraftKeepsSelectedStartTimeWithoutCreatingProcess() {
        doAnswer(invocation -> {
            ClothingTaskDO task = invocation.getArgument(0);
            assertEquals(request(false).getProcessStartTime(), task.getProcessStartTime());
            task.setId(1L);
            return 1;
        }).when(mapper).insert(any(ClothingTaskDO.class));
        service.createTask(7L, request(false));
        verifyNoInteractions(processInstanceApi);
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void failedStartDoesNotPersistRunningStatusOrStartTime() {
        when(mapper.selectById(1L)).thenReturn(draft());
        when(processInstanceApi.createProcessInstance(eq(7L), any()))
                .thenThrow(new IllegalStateException("流程尚未部署"));
        assertThrows(IllegalStateException.class, () -> service.startExistingTaskProcess(7L, 1L));
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void editingDraftCannotBypassStartedProcessRestriction() {
        when(mapper.selectById(1L)).thenReturn(draft().setProcessInstanceId("existing"));
        var req = request(false);
        req.setId(1L);
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.updateTask(7L, req));
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void alreadyStartedTaskCannotCreateSecondProcess() {
        when(mapper.selectById(1L)).thenReturn(draft().setProcessInstanceId("existing"));
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.startExistingTaskProcess(7L, 1L));
        verifyNoInteractions(processInstanceApi);
    }

    private LocalDateTime assertStarted(LocalDateTime listingTime) {
        var request = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(processInstanceApi).createProcessInstance(eq(7L), request.capture());
        assertEquals("clothing_new_product", request.getValue().getProcessDefinitionKey());
        assertEquals("1", request.getValue().getBusinessKey());
        var update = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).updateById(update.capture());
        LocalDateTime started = update.getValue().getProcessStartTime();
        assertNotNull(started);
        assertEquals("RUNNING", update.getValue().getBusinessStatus());
        assertEquals("process-1", update.getValue().getProcessInstanceId());
        assertEquals(started, request.getValue().getVariables().get("processStartTime"));
        assertEquals(listingTime, request.getValue().getVariables().get("listingTime"));
        return started;
    }

    private ClothingTaskDO draft() {
        var task = new ClothingTaskDO().setId(1L).setStyleNo("JJG1").setBusinessStatus("DRAFT")
                .setProcessStartTime(LocalDateTime.of(2000, 1, 1, 0, 0))
                .setListingTime(LocalDateTime.of(2026, 10, 16, 0, 0));
        task.setCreator("7");
        return task;
    }

    private ClothingTaskSaveReqVO request(boolean submit) {
        var request = new ClothingTaskSaveReqVO();
        request.setStyleNo("JJG1");
        request.setListingTime(LocalDateTime.of(2026, 10, 16, 0, 0));
        request.setProcessStartTime(LocalDateTime.of(2026, 10, 15, 9, 30));
        request.setSubmit(submit);
        return request;
    }
}
