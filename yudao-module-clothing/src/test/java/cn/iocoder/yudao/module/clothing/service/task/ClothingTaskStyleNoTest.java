package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;

import java.sql.SQLIntegrityConstraintViolationException;

import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClothingTaskStyleNoTest {

    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private ClothingTaskMapper mapper;
    @Mock private BpmProcessInstanceApi processInstanceApi;
    @Mock private AdminUserApi adminUserApi;
    private AutoCloseable mocks;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void cleanup() throws Exception {
        mocks.close();
    }

    @Test
    void duplicateStyleNoCreatesAnIndependentDraft() {
        when(mapper.selectStyleNoMatches("xxx")).thenReturn(java.util.List.of(draft(2L)));
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            var task = invocation.<ClothingTaskDO>getArgument(0);
            assertNull(task.getId());
            task.setId(3L);
            return 1;
        });
        assertEquals(3L, service.createTask(7L, request()));
        verify(mapper).insert(any(ClothingTaskDO.class));
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void creatingSameStyleCannotReuseAnExistingTaskIdFromTheRequest() {
        var request = request();
        request.setId(2L);
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            var task = invocation.<ClothingTaskDO>getArgument(0);
            assertNull(task.getId());
            task.setId(3L);
            return 1;
        });
        assertEquals(3L, service.createTask(7L, request));
        verify(mapper, never()).selectStyleNoMatches(any());
        verify(mapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void newStyleNoCanSaveDraft() {
        when(mapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            invocation.<ClothingTaskDO>getArgument(0).setId(3L);
            return 1;
        });
        assertEquals(3L, service.createTask(7L, request()));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void draftCanUseAnotherTasksStyleNoWithoutUpdatingThatTask() {
        when(mapper.selectById(1L)).thenReturn(draft(1L));
        when(mapper.selectStyleNoMatches("xxx")).thenReturn(java.util.List.of(draft(2L)));
        var request = request();
        request.setId(1L);
        service.updateTask(7L, request);
        verify(mapper).updateById(argThat((ClothingTaskDO task) -> task.getId().equals(1L)));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void updatingSameTaskWithUnchangedStyleNoIsAllowed() {
        var task = draft(1L);
        when(mapper.selectById(1L)).thenReturn(task);
        when(mapper.selectStyleNoMatches("xxx")).thenReturn(java.util.List.of(task));
        var request = request();
        request.setId(1L);
        service.updateTask(7L, request);
        verify(mapper).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void changingStyleNoToUnusedValueIsAllowed() {
        when(mapper.selectById(1L)).thenReturn(draft(1L).setStyleNo("old"));
        var request = request();
        request.setId(1L);
        service.updateTask(7L, request);
        verify(mapper).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void oldDatabaseUniqueIndexOnCreateHasUpgradeMessage() {
        when(mapper.insert(any(ClothingTaskDO.class))).thenThrow(styleConflict());
        var request = request();
        request.setSubmit(true);
        assertStyleNoConflict(() -> service.createTask(7L, request));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void oldDatabaseUniqueIndexOnUpdateHasUpgradeMessage() {
        when(mapper.selectById(1L)).thenReturn(draft(1L));
        when(mapper.updateById(any(ClothingTaskDO.class))).thenThrow(styleConflict());
        var request = request();
        request.setId(1L);
        request.setSubmit(true);
        assertStyleNoConflict(() -> service.updateTask(7L, request));
        verifyNoInteractions(processInstanceApi);
    }

    @Test
    void unrelatedCreateDatabaseErrorIsNotReportedAsDuplicateStyleNo() {
        var error = new DuplicateKeyException("Duplicate entry for key PRIMARY");
        when(mapper.insert(any(ClothingTaskDO.class))).thenThrow(error);
        assertSame(error, assertThrows(DuplicateKeyException.class,
                () -> service.createTask(7L, request())));
    }

    @Test
    void unrelatedUpdateDatabaseErrorIsNotReportedAsDuplicateStyleNo() {
        when(mapper.selectById(1L)).thenReturn(draft(1L));
        var error = new DuplicateKeyException("Duplicate entry for key PRIMARY");
        when(mapper.updateById(any(ClothingTaskDO.class))).thenThrow(error);
        var request = request();
        request.setId(1L);
        assertSame(error, assertThrows(DuplicateKeyException.class,
                () -> service.updateTask(7L, request)));
    }

    @Test
    void unauthorizedUpdateDoesNotLookUpConflictingTask() {
        var task = draft(1L);
        task.setCreator("8");
        when(mapper.selectById(1L)).thenReturn(task);
        var request = request();
        request.setId(1L);
        var error = assertThrows(ServiceException.class, () -> service.updateTask(7L, request));
        assertEquals(TASK_ACCESS_DENIED.getCode(), error.getCode());
        verify(mapper, never()).selectStyleNoMatches(any());
    }

    private void assertStyleNoConflict(org.junit.jupiter.api.function.Executable action) {
        var error = assertThrows(ServiceException.class, action);
        assertEquals(TASK_STYLE_NO_EXISTS.getCode(), error.getCode());
        assertEquals("当前数据库仍限制款号「xxx」重复，请联系管理员执行 clothing-task-allow-duplicate-style-no.sql 升级脚本", error.getMessage());
    }

    private DuplicateKeyException styleConflict() {
        return new DuplicateKeyException("Insert or update failed",
                new SQLIntegrityConstraintViolationException(
                        "Duplicate entry 'xxx-1-0' for key 'clothing_task.uk_style_no_tenant'"));
    }

    private ClothingTaskDO draft(Long id) {
        var task = new ClothingTaskDO().setId(id).setStyleNo("xxx").setBusinessStatus("DRAFT");
        task.setCreator("7");
        return task;
    }

    private ClothingTaskSaveReqVO request() {
        var request = new ClothingTaskSaveReqVO();
        request.setStyleNo("xxx");
        request.setSubmit(false);
        return request;
    }
}
