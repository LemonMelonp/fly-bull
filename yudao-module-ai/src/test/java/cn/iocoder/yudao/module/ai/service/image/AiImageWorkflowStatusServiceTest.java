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

class AiImageWorkflowStatusServiceTest {
    private final AiImageGenerationTaskMapper tasks = mock(AiImageGenerationTaskMapper.class);
    private final AiImageMapper images = mock(AiImageMapper.class);
    private final AiImageWorkflowStatusService service = new AiImageWorkflowStatusService();
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(1L);
        ReflectionTestUtils.setField(service, "taskMapper", tasks);
        ReflectionTestUtils.setField(service, "imageMapper", images);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private AiImageWorkflowStatusService.Scope scope() {
        return new AiImageWorkflowStatusService.Scope("t", 7L, "p", 9L, Set.of("images"));
    }
    private AiImageGenerationTaskDO task(long id, String field, String style) {
        var task = new AiImageGenerationTaskDO().setId(id).setUserId(7L).setImageId(id)
                .setWorkflowTaskId("t").setPlannedCount(2).setStatus("LEGACY_SUBMITTED")
                .setRequestSnapshot(JsonUtils.toJsonString(Map.of("notificationContext", Map.of(
                        "taskId", "t", "businessId", 9, "processInstanceId", "p", "field", field, "styleId", style))));
        task.setTenantId(1L); return task;
    }
    private AiImageDO image(long id, int status, String... urls) {
        return new AiImageDO().setId(id).setUserId(7L).setStatus(status).setPicUrls(List.of(urls));
    }
    private AiImageWorkflowStatus summarize(List<AiImageGenerationTaskDO> jobs, AiImageDO... result) {
        when(tasks.selectWorkflowTasks(1L, List.of("t"))).thenReturn(jobs);
        when(images.selectBatchIds(anyCollection())).thenReturn(List.of(result));
        return service.summarize(List.of(scope())).get("t");
    }
    @Test void latestRetryReplacesFailureButNotOtherStyles() {
        var status = summarize(List.of(task(1, "images", "a"), task(2, "images", "a"), task(3, "images", "b")),
                image(1, 30), image(2, 20, "a", "b"), image(3, 20, "c", "d"));
        assertEquals("SUCCESS", status.getStatus()); assertEquals(4, status.getSuccessCount());
        assertEquals(2, status.getBatchCount());
    }
    @Test void activeGenerationWinsAndWaitingIsNotInventedForLegacy() {
        var status = summarize(List.of(task(1, "images", "a"), task(2, "images", "b")),
                image(1, 10), image(2, 30));
        assertEquals("GENERATING", status.getStatus()); assertEquals(1, status.getActiveCount());
    }
    @Test void reportsPartialAndDeduplicatesUrls() {
        var status = summarize(List.of(task(1, "images", "a")), image(1, 20, "a", "a"));
        assertEquals("PARTIAL", status.getStatus()); assertEquals(1, status.getSuccessCount());
    }
    @Test void scopesTenantOwnerAndFieldEvenIfContextWasForged() {
        var foreign = task(1, "images", "a"); foreign.setTenantId(2L);
        var otherUser = task(2, "images", "a").setUserId(8L);
        var status = summarize(List.of(foreign, otherUser, task(3, "other-field", "a")),
                image(1, 20, "a"), image(2, 20, "b"), image(3, 20, "c"));
        assertEquals("NO_RECORDS", status.getStatus()); verifyNoInteractions(images);
    }
    @Test void missingOrMismatchedImageIsUnknownNotSuccess() {
        assertEquals("UNKNOWN", summarize(List.of(task(1, "images", "a"))).getStatus());
    }
    @Test void noScopesDoesNotQueryDatabase() {
        assertTrue(service.summarize(List.of()).isEmpty()); verifyNoInteractions(tasks, images);
    }
}
