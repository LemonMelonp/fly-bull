package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiImageWorkflowTransferTest {
    private AiImageWorkflowTransferService service;
    private AiImageGenerationTaskMapper tasks;
    private AiImageMapper images;
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(1L);
        service = new AiImageWorkflowTransferService();
        tasks = mock(AiImageGenerationTaskMapper.class); images = mock(AiImageMapper.class);
        ReflectionTestUtils.setField(service, "taskMapper", tasks);
        ReflectionTestUtils.setField(service, "imageMapper", images);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private AiImageGenerationTaskDO job(boolean trusted) {
        Map<String, Object> data = new HashMap<>();
        data.put("notificationContext", Map.of("taskId", "t", "processInstanceId", "p", "businessId", 10,
                "field", "images", "styleId", "s"));
        if (trusted) data.put("serverWorkflowValidated", 1);
        return new AiImageGenerationTaskDO().setUserId(1L).setImageId(9L).setRequestSnapshot(JsonUtils.toJsonString(data));
    }
    private List<AiImageDO> read() { return service.trustedResults("t", "p", 10L, Set.of("images"), Set.of("s")); }
    @Test void legacyClientTaskIdDoesNotAuthorize() {
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job(false)));
        assertThrows(IllegalArgumentException.class, this::read);
        verifyNoInteractions(images);
    }
    @Test void queuedImageBlocksTransfer() {
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job(true)));
        when(images.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(new AiImageDO().setUserId(1L).setStatus(10));
        assertThrows(IllegalArgumentException.class, this::read);
    }
    @Test void unknownImageBlocksTransfer() {
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job(true)));
        assertThrows(IllegalArgumentException.class, this::read);
    }
    @Test void unconfirmedWorkerBlocksEvenIfImageLooksComplete() {
        var job = job(true).setExecutorType("WORKER").setStatus("REQUIRES_REVIEW");
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job));
        assertThrows(IllegalArgumentException.class, this::read);
        verifyNoInteractions(images);
    }
    @Test void trustedCompletedAssetPreservesBillingOwner() {
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job(true)));
        var image = new AiImageDO().setId(9L).setUserId(1L).setStatus(20).setBillingOrderId(123L);
        when(images.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(image);
        assertSame(image, read().get(0));
        assertEquals(1L, image.getUserId()); assertEquals(123L, image.getBillingOrderId());
        verify(images, never()).updateById(any(AiImageDO.class));
    }
    @Test void wrongBusinessScopeIsDenied() {
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job(true)));
        assertThrows(IllegalArgumentException.class, () -> service.trustedResults("t", "p", 99L, Set.of("images"), Set.of("s")));
    }
    @Test void distinctInternalIdUsesTrustedSourceForTransferWithoutChangingOwner() {
        var job = job(true).setRequestSnapshot(JsonUtils.toJsonString(Map.of("serverWorkflowValidated", 1,
                "notificationContext", Map.of("taskId", "t", "processInstanceId", "p", "businessId", 10,
                    "field", "images", "styleId", "internal-uuid", "sourceStyleId", "s"))));
        when(tasks.lockWorkflowTasks(1L, "t")).thenReturn(List.of(job));
        var image = new AiImageDO().setId(9L).setUserId(1L).setStatus(20).setBillingOrderId(123L);
        when(images.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(image);
        assertSame(image, read().get(0));
        assertEquals(1L, image.getUserId()); assertEquals(123L, image.getBillingOrderId());
        assertThrows(IllegalArgumentException.class, () -> service.trustedResults("t", "p", 10L, Set.of("images"), Set.of("internal-uuid")));
    }
}
