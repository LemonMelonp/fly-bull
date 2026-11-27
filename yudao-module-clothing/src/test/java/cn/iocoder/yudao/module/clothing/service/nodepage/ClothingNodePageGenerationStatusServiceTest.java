package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.service.image.*;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import org.flowable.engine.TaskService;
import org.flowable.task.api.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingNodePageGenerationStatusServiceTest {
    private final TaskService tasks = mock(TaskService.class);
    private final BpmFormService forms = mock(BpmFormService.class);
    private final AiImageWorkflowStatusService statuses = mock(AiImageWorkflowStatusService.class);
    private final ClothingNodePageGenerationStatusService service = new ClothingNodePageGenerationStatusService();
    private final ClothingNodePageRespVO page = new ClothingNodePageRespVO().setNodeKey("node")
            .setConfig(new ClothingNodePageConfig().setColumns(List.of("id", "aiGenerationStatus")));
    private final ClothingTaskRespVO row = new ClothingTaskRespVO().setId(9L).setProcessInstanceId("p");
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(1L);
        ReflectionTestUtils.setField(service, "flowableTaskService", tasks);
        ReflectionTestUtils.setField(service, "formService", forms);
        ReflectionTestUtils.setField(service, "statusService", statuses);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private void currentTask(String formKey) {
        var query = mock(TaskQuery.class, RETURNS_SELF);
        when(tasks.createTaskQuery()).thenReturn(query);
        var task = mock(Task.class);
        when(task.getId()).thenReturn("current-round");
        when(task.getProcessInstanceId()).thenReturn("p");
        when(task.getTaskDefinitionKey()).thenReturn("node");
        when(task.getAssignee()).thenReturn("7"); when(task.getFormKey()).thenReturn(formKey);
        when(query.list()).thenReturn(List.of(task));
    }
    @Test void unselectedColumnDoesNotQueryAnything() {
        page.setConfig(new ClothingNodePageConfig());
        service.enrich(page, List.of(row));
        verifyNoInteractions(tasks, forms, statuses); assertNull(row.getAiGenerationStatus());
    }
    @Test void usesActualTaskVersionAndCurrentRoundAndAllNestedFields() {
        currentTask("83");
        when(forms.getFormVersionMap(Set.of(83L))).thenReturn(Map.of(83L, new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"row\",\"children\":[{\"type\":\"ClothingAiImageGenerator\",\"field\":\"images\"}]}",
                "{\"type\":\"ClothingAiImageGenerator\",\"field\":\"other\"}"))));
        var scope = new AiImageWorkflowStatusService.Scope("current-round", 7L, "p", 9L, Set.of("images", "other"));
        when(statuses.summarize(List.of(scope))).thenReturn(Map.of("current-round", AiImageWorkflowStatus.of("GENERATING").setActiveCount(1)));
        service.enrich(page, List.of(row));
        assertEquals("GENERATING", row.getAiGenerationStatus().getStatus());
        verify(statuses).summarize(List.of(scope)); verify(forms).getFormVersionMap(Set.of(83L));
    }
    @Test void brokenVersionDoesNotClaimNoGeneration() {
        currentTask(null); when(statuses.summarize(List.of())).thenReturn(Map.of());
        service.enrich(page, List.of(row));
        assertEquals("UNKNOWN", row.getAiGenerationStatus().getStatus()); verifyNoInteractions(forms);
    }
    @Test void ordinaryFormIsNotAWorkstation() {
        currentTask("83");
        when(forms.getFormVersionMap(Set.of(83L))).thenReturn(Map.of(83L, new BpmFormVersionDO().setFields(List.of("{\"type\":\"input\",\"field\":\"text\"}"))));
        when(statuses.summarize(List.of())).thenReturn(Map.of()); service.enrich(page, List.of(row));
        assertEquals("NOT_APPLICABLE", row.getAiGenerationStatus().getStatus());
    }
    @Test void noCurrentTaskDoesNotReadOldRounds() {
        var query = mock(TaskQuery.class, RETURNS_SELF); when(tasks.createTaskQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of()); when(statuses.summarize(List.of())).thenReturn(Map.of());
        service.enrich(page, List.of(row)); assertEquals("NO_ACTIVE_TASK", row.getAiGenerationStatus().getStatus());
        verifyNoInteractions(forms);
    }
}
