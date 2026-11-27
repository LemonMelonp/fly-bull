package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskFreezeTest {
    @InjectMocks ClothingTaskServiceImpl service;
    @Mock ClothingTaskMapper mapper;
    @Mock PermissionService permissions;
    AutoCloseable mocks;
    ClothingTaskDO task;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        task = new ClothingTaskDO().setId(1L).setBusinessStatus("RUNNING").setFrozen(false);
        when(mapper.selectForUpdate(1L)).thenReturn(task);
        when(permissions.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(true);
        when(permissions.getDeptDataPermission(7L)).thenReturn(new DeptDataPermissionRespDTO().setAll(true));
    }
    @AfterEach void close() throws Exception { mocks.close(); }
    @Test void freezingRecordsReasonActorAndOneInterval() {
        service.freezeTask(7L,1L," 测试冻结 ");
        var capture = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).updateById(capture.capture());
        var update = capture.getValue();
        assertTrue(update.getFrozen()); assertEquals("测试冻结",update.getFreezeReason());
        assertEquals(1,update.getFreezePeriods().size());
        assertEquals(7L,update.getFreezePeriods().get(0).getFrozenBy());
        assertNotNull(update.getFreezePeriods().get(0).getStartTime());
        assertNull(update.getFreezePeriods().get(0).getEndTime());
    }
    @Test void rejectsMissingReasonAndCompletedTasks() {
        assertThrows(ServiceException.class,()->service.freezeTask(7L,1L," "));
        task.setBusinessStatus("APPROVE");
        assertThrows(ServiceException.class,()->service.freezeTask(7L,1L,"测试"));
        verify(mapper,never()).updateById(any(ClothingTaskDO.class));
    }
    @Test void permissionCannotBeReplacedByBeingTaskCreator() {
        task.setCreator("7");
        when(permissions.hasAnyPermissions(eq(7L),any(String[].class))).thenReturn(false);
        assertThrows(ServiceException.class,()->service.freezeTask(7L,1L,"测试"));
        assertThrows(ServiceException.class,()->service.unfreezeTask(7L,1L));
    }
    @Test void unfreezeClosesIntervalAndClearsCurrentReasonWithoutLosingAuditReason() {
        var old = new ClothingTaskTiming.FreezePeriod().setStartTime(100L).setEndTime(200L).setReason("以前");
        var open = new ClothingTaskTiming.FreezePeriod().setStartTime(300L).setReason("本次");
        task.setFrozen(true).setFreezePeriods(List.of(old,open));
        service.unfreezeTask(7L,1L);
        var capture = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(mapper).updateById(capture.capture());
        assertFalse(capture.getValue().getFrozen());
        assertEquals(200L,old.getEndTime()); assertNotNull(open.getEndTime());
        assertEquals(7L,open.getUnfrozenBy()); assertEquals("本次",open.getReason());
        verify(mapper).clearFreezeReason(1L);
    }
    @Test void repeatedFreezeAndUnfreezeAreIdempotent() {
        task.setFrozen(true); service.freezeTask(7L,1L,"测试");
        task.setFrozen(false); service.unfreezeTask(7L,1L);
        verify(mapper,never()).updateById(any(ClothingTaskDO.class));
    }
}
