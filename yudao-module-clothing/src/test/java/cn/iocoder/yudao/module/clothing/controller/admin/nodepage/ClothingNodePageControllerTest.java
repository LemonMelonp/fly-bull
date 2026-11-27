package cn.iocoder.yudao.module.clothing.controller.admin.nodepage;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageService;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import org.junit.jupiter.api.*;
import org.mockito.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingNodePageControllerTest {
    @InjectMocks private ClothingNodePageController controller;
    @Mock private ClothingNodePageService nodePageService;
    @Mock private ClothingTaskService taskService;
    private AutoCloseable mocks;
    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        security = mockStatic(SecurityFrameworkUtils.class);
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
        when(nodePageService.getConfig(7L, "model-1", "test")).thenReturn(new ClothingNodePageRespVO());
    }
    @AfterEach void cleanup() throws Exception { security.close(); mocks.close(); }

    @Test void taskInformationUsesDynamicPermissionAndOriginalDataScope() {
        ClothingTaskRespVO task = new ClothingTaskRespVO();
        when(taskService.getTask(7L, 43L)).thenReturn(task);
        assertSame(task, controller.getTask("model-1", "test", 43L).getData());
        InOrder order = inOrder(nodePageService, taskService);
        order.verify(nodePageService).getConfig(7L, "model-1", "test");
        order.verify(taskService).getTask(7L, 43L);
    }
    @Test void deniedPageCannotReadTaskInformation() {
        when(nodePageService.getConfig(7L, "model-1", "test")).thenThrow(new IllegalStateException("page denied"));
        assertThrows(IllegalStateException.class, () -> controller.getTask("model-1", "test", 43L));
        verifyNoInteractions(taskService);
    }
    @Test void grantedPageDoesNotBypassTaskDataScope() {
        when(taskService.getTask(7L, 43L)).thenThrow(new IllegalStateException("task denied"));
        assertThrows(IllegalStateException.class, () -> controller.getTask("model-1", "test", 43L));
        verify(nodePageService).getConfig(7L, "model-1", "test");
    }
    @Test void processDetailUsesOriginalFlowSnapshotAfterDynamicPermissionCheck() {
        ClothingProcessDetailRespVO detail = new ClothingProcessDetailRespVO();
        when(taskService.getProcessDetail(7L, 43L, "task-1", true)).thenReturn(detail);
        assertSame(detail, controller.getDetail("model-1", "test", 43L, "task-1", true).getData());
        InOrder order = inOrder(nodePageService, taskService);
        order.verify(nodePageService).getConfig(7L, "model-1", "test");
        order.verify(taskService).getProcessDetail(7L, 43L, "task-1", true);
    }
    @Test void deniedPageCannotReadProcessDetail() {
        when(nodePageService.getConfig(7L, "model-1", "test")).thenThrow(new IllegalStateException("page denied"));
        assertThrows(IllegalStateException.class, () -> controller.getDetail("model-1", "test", 43L, null, true));
        verifyNoInteractions(taskService);
    }
    @Test void directRoutesUseLoginIdentityAndDelegateServerValidation() {
        var identity = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleReqVO()
                .setBusinessId(43L).setTaskId("task-1").setProcessInstanceId("process-1");
        var config = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleConfigRespVO()
                .setHandleMode("DIRECT").setConfirmBeforeHandle(false).setActionLabel("上新完成");
        when(nodePageService.getHandleConfig(7L, "model-1", "test", identity)).thenReturn(config);
        assertSame(config, controller.getHandleConfig("model-1", "test", identity).getData());
        assertTrue(controller.completeDirect("model-1", "test", identity).getData());
        verify(nodePageService).completeDirect(7L, "model-1", "test", identity);
        verifyNoInteractions(taskService);
    }

}
