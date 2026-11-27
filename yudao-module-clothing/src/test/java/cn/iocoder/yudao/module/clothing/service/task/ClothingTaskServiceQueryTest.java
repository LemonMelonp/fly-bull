package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.framework.web.BpmStyleAssignmentResponseAdvice;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskServiceImpl;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskActionService;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.bpm.service.task.BpmProcessInstanceService;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.flowable.task.service.impl.persistence.entity.HistoricTaskInstanceEntityImpl;
import org.junit.jupiter.api.*;
import org.mockito.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingTaskServiceQueryTest {
    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingReturnClaimResolver returnClaimResolver;
    @Mock private ClothingTaskMapper mapper;
    @Mock private TaskService flowableTaskService;
    @Mock private HistoryService historyService;
    @Mock private AdminUserApi adminUserApi;
    @Mock private PermissionService permissionService;
    @Mock private BpmFormService formService;
    @Mock private BpmTaskService bpmTaskService;
    @Mock private BpmProcessInstanceService bpmProcessInstanceService;
    @Mock private BpmStyleAssignmentResponseAdvice styleAssignmentResponseAdvice;
    @Mock private ClothingTaskParticipants taskParticipants;
    @Mock private BpmProcessDefinitionService processDefinitionService;
    private TaskQuery runtime;
    private HistoricTaskInstanceQuery history;
    private AutoCloseable mocks;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        TenantContextHolder.setTenantId(9L);
        runtime = mock(TaskQuery.class, RETURNS_SELF);
        history = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(flowableTaskService.createTaskQuery()).thenReturn(runtime);
        when(historyService.createHistoricTaskInstanceQuery()).thenReturn(history);
        when(runtime.list()).thenReturn(List.of());
        when(history.list()).thenReturn(List.of());
        when(adminUserApi.getUserMap(anyCollection())).thenReturn(Map.of(1L, new AdminUserRespDTO().setId(1L).setNickname("creator")));
    }

    @AfterEach
    void cleanup() throws Exception { TenantContextHolder.clear(); if (mocks != null) mocks.close(); }

    private ClothingTaskDO business(long id) {
        ClothingTaskDO task = new ClothingTaskDO().setId(id).setProcessInstanceId("p" + id)
                .setBusinessStatus("RUNNING").setFrozen(false).setCurrentNodeKey("sample_delivery");
        task.setCreator("1");
        return task;
    }

    private Task runtimeTask(String id, String process, String node, String assignee) {
        Task task = mock(Task.class);
        when(task.getId()).thenReturn(id);
        when(task.getProcessInstanceId()).thenReturn(process);
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getName()).thenReturn(node);
        when(task.getAssignee()).thenReturn(assignee);
        return task;
    }

    @Test
    void processDetailKeepsEachHistoricalFormVersionAndSnapshot() {
        when(mapper.selectById(1L)).thenReturn(business(1));
        var first = historicFormTask("old-task", "styling_output", "101", Map.of("images", "old-images"));
        var second = historicFormTask("new-task", "styling_review", "102", Map.of("images", "review-images"));
        when(bpmTaskService.getTaskListByProcessInstanceId("p1", true)).thenReturn(List.of(first, second));
        var oldForm = new BpmFormVersionDO().setId(101L).setFormId(10L).setVersionNo(1)
                .setConf("{\"form\":{}}").setFields(List.of("{\"field\":\"images\"}"));
        var newForm = new BpmFormVersionDO().setId(102L).setFormId(10L).setVersionNo(2)
                .setConf("{\"form\":{\"labelWidth\":100}}").setFields(List.of("{\"field\":\"review\"}"));
        when(formService.getFormVersionMap(Set.of(101L, 102L))).thenReturn(Map.of(101L, oldForm, 102L, newForm));

        var tasks = service.getProcessDetail(1L, 1L, null).getTasks();

        assertEquals(2, tasks.size());
        assertEquals(101L, tasks.get(0).getFormVersionId());
        assertEquals(1, tasks.get(0).getFormVersionNo());
        assertEquals(oldForm.getConf(), tasks.get(0).getFormConf());
        assertEquals(oldForm.getFields(), tasks.get(0).getFormFields());
        assertEquals(Map.of("images", "old-images"), tasks.get(0).getFormVariables());
        assertEquals(102L, tasks.get(1).getFormVersionId());
        assertEquals(newForm.getFields(), tasks.get(1).getFormFields());
        assertEquals(Map.of("images", "review-images"), tasks.get(1).getFormVariables());
        verify(formService).getFormVersionMap(Set.of(101L, 102L));
        verify(styleAssignmentResponseAdvice).mask(tasks, 1L);
        verify(bpmTaskService, never()).validateTask(anyLong(), anyString());
    }

    @Test
    void historicalDetailRestoresSourceComponentAndValuesBeforeCompletionNotLatestRound() {
        when(mapper.selectById(1L)).thenReturn(business(1));
        var source = historicFormTask("source-old", "styling_output", "101",
                Map.of("styles", Map.of("styles", List.of(Map.of("id", "original")))));
        var review = historicFormTask("review-old", "styling_review", "102", Map.of("note", "saved"));
        var later = historicFormTask("source-new", "styling_output", "101",
                Map.of("styles", Map.of("styles", List.of(Map.of("id", "new-round")))));
        when(source.getEndTime()).thenReturn(new Date(1500));
        when(review.getCreateTime()).thenReturn(new Date(1500));
        when(later.getCreateTime()).thenReturn(new Date(3000));
        when(later.getEndTime()).thenReturn(new Date(4000));
        var sourceForm = new BpmFormVersionDO().setId(101L).setFormId(10L).setConf("{}")
                .setFields(List.of("{\"type\":\"ClothingStyleImages\",\"field\":\"styles\",\"props\":{\"allowAddStyle\":true}}"));
        var reviewForm = new BpmFormVersionDO().setId(102L).setFormId(11L).setConf("{}")
                .setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"review_input\",\"title\":\"引用数据\"}"));
        when(formService.getFormVersionMap(anyCollection())).thenReturn(Map.of(101L, sourceForm, 102L, reviewForm));
        var binding = new BpmFormInputBinding();
        binding.setTargetField("review_input");
        binding.setSourceNodeKey("styling_output");
        binding.setSourceFormVersionId(101L);
        binding.setSourceField("styles");
        var node = new UserTask();
        node.setId("styling_review");
        var attribute = new org.flowable.bpmn.model.ExtensionAttribute("inputBindings", JsonUtils.toJsonString(List.of(binding)));
        attribute.setNamespace("http://flowable.org/bpmn");
        node.addAttribute(attribute);
        var process = new org.flowable.bpmn.model.Process();
        process.setId("process");
        process.addFlowElement(node);
        var model = new BpmnModel();
        model.addProcess(process);
        var definitions = mock(BpmProcessDefinitionService.class);
        when(definitions.getProcessDefinitionBpmnModel("definition")).thenReturn(model);
        var bpm = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(bpm, "historyService", historyService);
        ReflectionTestUtils.setField(bpm, "formService", formService);
        ReflectionTestUtils.setField(bpm, "bpmProcessDefinitionService", definitions);
        ReflectionTestUtils.setField(bpm, "taskActionService", mock(BpmTaskActionService.class));
        var assignments = mock(BpmStyleAssignmentService.class);
        when(assignments.aggregateHistoric(any(), anyList(), any())).thenReturn(null);
        ReflectionTestUtils.setField(bpm, "styleAssignmentService", assignments);
        ReflectionTestUtils.setField(service, "bpmTaskService", bpm);
        when(history.list()).thenReturn(List.of(source, review, later));

        var tasks = service.getProcessDetail(1L, 1L, null).getTasks();
        var result = tasks.stream().filter(item -> "review-old".equals(item.getId())).findFirst().orElseThrow();
        var rule = JsonUtils.parseObject(result.getFormFields().get(0), Map.class);

        verify(definitions, atLeastOnce()).getProcessDefinitionBpmnModel("definition");
        assertEquals("ClothingStyleImages", rule.get("type"));
        assertEquals("review_input", rule.get("field"));
        assertEquals(true, ((Map<?, ?>) rule.get("props")).get("disabled"));
        assertEquals(source.getTaskLocalVariables().get("styles"), result.getFormVariables().get("review_input"));
        assertEquals("saved", result.getFormVariables().get("note"));
        assertTrue(reviewForm.getFields().get(0).contains("FormInputSlot"));
        verify(styleAssignmentResponseAdvice).mask(tasks, 1L);
    }

    @Test
    void processDetailWithoutFormStillKeepsHistoricalValues() {
        when(mapper.selectById(1L)).thenReturn(business(1));
        var task = historicFormTask("no-form", "styling_output", null, Map.of("note", "saved"));
        when(bpmTaskService.getTaskListByProcessInstanceId("p1", true)).thenReturn(List.of(task));
        when(formService.getFormVersionMap(anyCollection())).thenReturn(Map.of());

        var result = service.getProcessDetail(1L, 1L, null).getTasks().get(0);

        assertNull(result.getFormVersionId());
        assertEquals(Map.of("note", "saved"), result.getFormVariables());
    }

    private HistoricTaskInstance historicFormTask(String id, String node, String formKey, Map<String, Object> values) {
        var task = mock(HistoricTaskInstanceEntityImpl.class);
        when(task.getId()).thenReturn(id);
        when(task.getProcessInstanceId()).thenReturn("p1");
        when(task.getProcessDefinitionId()).thenReturn("definition");
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getFormKey()).thenReturn(formKey);
        when(task.getAssignee()).thenReturn("1");
        when(task.getOwner()).thenReturn("1");
        when(task.getCreateTime()).thenReturn(new Date(1000));
        when(task.getEndTime()).thenReturn(new Date(2000));
        when(task.getTaskLocalVariables()).thenReturn(values);
        return task;
    }

    @Test
    void selectsExactNodeTaskAndKeepsParallelNodes() {
        var req = new ClothingTaskPageReqVO();
        when(mapper.selectPage(req, "styling_output", 1L, false, Set.of())).thenReturn(new PageResult<>(List.of(business(1)), 1L));
        doReturn(List.of(runtimeTask("a", "p1", "styling_review", "1"), runtimeTask("b", "p1", "styling_output", "1"))).when(runtime).list();
        var row = service.getTaskPage(1L, req, "styling_output").getList().get(0);
        assertEquals("styling_output", row.getCurrentNodeKey());
        assertEquals("b", row.getTodoTaskId());
        assertEquals(List.of("styling_review", "styling_output"), row.getCurrentNodeKeys());
        assertTrue(row.getCanHandle());
        assertFalse(row.getCanEditNodePlans());
        assertEquals("UNKNOWN", row.getNodeDeadlineStatus());
        assertNull(row.getNodeDeadline());
        verify(runtime).taskTenantId("9");
    }

    @Test
    void exposesTimeEditingOnlyForDraftWithoutProcessInstance() {
        var req = new ClothingTaskPageReqVO();
        var draft = business(1).setBusinessStatus("DRAFT").setProcessInstanceId(null);
        var startedDraft = business(2).setBusinessStatus("DRAFT");
        when(mapper.selectPage(req, null, 1L, false, Set.of())).thenReturn(
                new PageResult<>(List.of(draft, startedDraft, business(3)), 3L));
        var rows = service.getTaskPage(1L, req, null).getList();
        assertTrue(rows.get(0).getCanEditNodePlans());
        assertTrue(rows.get(0).getCanEdit());
        assertFalse(rows.get(1).getCanEditNodePlans());
        assertFalse(rows.get(1).getCanEdit());
        assertFalse(rows.get(2).getCanEditNodePlans());
    }

    @Test
    void doesNotExposeAnotherNodesOrAnotherUsersTask() {
        var req = new ClothingTaskPageReqVO();
        when(mapper.selectPage(req, "styling_output", 1L, false, Set.of())).thenReturn(new PageResult<>(List.of(business(1)), 1L));
        doReturn(List.of(runtimeTask("a", "p1", "styling_review", "1"), runtimeTask("b", "p1", "styling_output", "2"))).when(runtime).list();
        var row = service.getTaskPage(1L, req, "styling_output").getList().get(0);
        assertNull(row.getTodoTaskId());
        assertFalse(row.getCanHandle());
    }

    @Test
    void historicalNodeRowKeepsCurrentProgressButCannotHandleNextNodesTask() {
        var req = new ClothingTaskPageReqVO();
        when(mapper.selectPage(req, "styling_output", 1L, false, Set.of()))
                .thenReturn(new PageResult<>(List.of(business(1)), 1L));
        doReturn(List.of(runtimeTask("next", "p1", "styling_review", "1"))).when(runtime).list();
        var row = service.getConfiguredNodePage(1L, req, "styling_output").getList().get(0);
        assertEquals("styling_output", row.getQueriedNodeKey());
        assertEquals(List.of("styling_review"), row.getCurrentNodeKeys());
        assertEquals(List.of("styling_review"), row.getCurrentNodeNames());
        assertNull(row.getTodoTaskId());
        assertFalse(row.getCanHandle());
    }

    @Test
    void historicalRowsCannotFreezeButCurrentNodesAndTaskManagementStillCan() {
        var req = new ClothingTaskPageReqVO();
        when(permissionService.hasAnyPermissions(1L, "clothing:task:manage")).thenReturn(true);
        when(permissionService.getDeptDataPermission(1L)).thenReturn(
                new DeptDataPermissionRespDTO().setAll(true));
        for (String node : List.of("styling_output", "sample_delivery", "sample_confirm")) {
            when(mapper.selectPage(req, node, 1L, true, Set.of()))
                    .thenReturn(new PageResult<>(List.of(business(1).setFrozen(true)), 1L));
            doReturn(List.of(runtimeTask("next", "p1", "styling_review", "1"))).when(runtime).list();
            assertFalse(service.getTaskPage(1L, req, node).getList().get(0).getCanFreeze());
            doReturn(List.of(runtimeTask("current", "p1", node, "1"))).when(runtime).list();
            assertTrue(service.getTaskPage(1L, req, node).getList().get(0).getCanFreeze());
        }
        when(mapper.selectPage(req, null, 1L, true, Set.of()))
                .thenReturn(new PageResult<>(List.of(business(1)), 1L));
        assertTrue(service.getTaskPage(1L, req, null).getList().get(0).getCanFreeze());
    }

    @Test
    void frozenTaskCannotBeHandledAndFinishedTaskDoesNotExposeCachedNode() {
        var req = new ClothingTaskPageReqVO();
        when(mapper.selectPage(req, null, 1L, false, Set.of())).thenReturn(new PageResult<>(List.of(business(1).setFrozen(true), business(2)), 2L));
        doReturn(List.of(runtimeTask("a", "p1", "styling_output", "1"))).when(runtime).list();
        var rows = service.getTaskPage(1L, req, null).getList();
        assertFalse(rows.get(0).getCanHandle());
        assertNull(rows.get(1).getCurrentNodeKey());
        assertNull(rows.get(1).getCurrentNodeName());
        verify(adminUserApi, times(1)).getUserMap(Set.of(1L));
        verify(flowableTaskService, times(1)).createTaskQuery();
        verify(historyService, times(1)).createHistoricTaskInstanceQuery();
    }

    @Test
    void durationFilterCountsMatchesBeforePagingAndUsesNodeDuration() {
        var req = new ClothingTaskPageReqVO().setDurationStatus("EXPIRED");
        req.setPageNo(2); req.setPageSize(1);
        List<ClothingTaskDO> candidates = List.of(business(3), business(2), business(1));
        candidates.forEach(task -> task.setNodePlans(List.of(Map.of("nodeKey", "styling_output", "startTime", "2026-09-28 10:00", "endTime", "2026-09-28 11:00"))));
        when(mapper.selectDurationCandidates(req, "styling_output", 1L, false, Set.of(), null)).thenReturn(candidates);
        when(mapper.selectDurationCandidates(req, "styling_output", 1L, false, Set.of(), 1L)).thenReturn(List.of());
        List<HistoricTaskInstance> tasks = new ArrayList<>();
        for (int id = 1; id <= 3; id++) {
            var task = mock(HistoricTaskInstance.class);
            when(task.getProcessInstanceId()).thenReturn("p" + id);
            when(task.getTaskDefinitionKey()).thenReturn("styling_output");
            when(task.getCreateTime()).thenReturn(new Date(1000));
            when(task.getEndTime()).thenReturn(new Date(1000 + (id == 2 ? 600L : 7200000L)));
            tasks.add(task);
        }
        when(history.list()).thenReturn(tasks);
        var page = service.getTaskPage(1L, req, "styling_output");
        assertEquals(2L, page.getTotal());
        assertEquals(1L, page.getList().get(0).getId());
        assertEquals("EXPIRED", page.getList().get(0).getNodeDurationStatus());
        verify(adminUserApi, times(1)).getUserMap(anyCollection());
    }

    @Test
    void legacySampleDurationFilterMatchesItsGlobalDisplayField() {
        var req = new ClothingTaskPageReqVO().setDurationStatus("EXPIRED");
        var task = business(1).setNodePlans(List.of(
                Map.of("nodeKey", "sample_delivery", "startTime", "2026-09-28 10:00", "endTime", "2026-09-28 11:00"),
                Map.of("nodeKey", "styling_output", "startTime", "2026-09-28 11:00", "endTime", "2026-09-28 12:00")));
        when(mapper.selectDurationCandidates(req, "sample_delivery", 1L, false, Set.of(), null)).thenReturn(List.of(task));
        when(mapper.selectDurationCandidates(req, "sample_delivery", 1L, false, Set.of(), 1L)).thenReturn(List.of());
        var elapsed = mock(HistoricTaskInstance.class);
        when(elapsed.getProcessInstanceId()).thenReturn("p1");
        when(elapsed.getTaskDefinitionKey()).thenReturn("styling_output");
        when(elapsed.getCreateTime()).thenReturn(new Date(1000));
        when(elapsed.getEndTime()).thenReturn(new Date(10801000L));
        when(history.list()).thenReturn(List.of(elapsed));
        var page = service.getTaskPage(1L, req, "sample_delivery");
        assertEquals(1L, page.getTotal());
        assertEquals("EXPIRED", page.getList().get(0).getDurationStatus());
        assertNotEquals("EXPIRED", page.getList().get(0).getNodeDurationStatus());
    }

    @Test
    void frozenTimeStopsDurationButDoesNotExtendDeadline() {
        var req = new ClothingTaskPageReqVO();
        long now = System.currentTimeMillis();
        var business = business(1).setFrozen(true).setFreezePeriods(List.of(
                new ClothingTaskTiming.FreezePeriod().setStartTime(now - 7200000L)))
                .setNodePlans(List.of(Map.of("nodeKey", "styling_output",
                        "startTime", "2020-01-01 10:00", "endTime", "2020-01-01 11:00")));
        when(mapper.selectPage(req, "styling_output", 1L, false, Set.of()))
                .thenReturn(new PageResult<>(List.of(business), 1L));
        doReturn(List.of(runtimeTask("a", "p1", "styling_output", "1"))).when(runtime).list();
        var elapsed = mock(HistoricTaskInstance.class);
        when(elapsed.getProcessInstanceId()).thenReturn("p1");
        when(elapsed.getTaskDefinitionKey()).thenReturn("styling_output");
        when(elapsed.getCreateTime()).thenReturn(new Date(now - 7200000L));
        when(history.list()).thenReturn(List.of(elapsed));
        var row = service.getTaskPage(1L, req, "styling_output").getList().get(0);
        assertEquals("EXPIRED", row.getNodeDeadlineStatus());
        assertEquals("NOT_EXPIRED", row.getNodeDurationStatus());
        assertFalse(row.getCanHandle());
        assertEquals(java.time.LocalDateTime.of(2020,1,1,11,0), row.getNodeDeadline());
    }

    @Test
    void rejectsUnknownNodeAndUnrelatedRecord() {
        assertThrows(ServiceException.class, () -> service.getTaskPage(1L, new ClothingTaskPageReqVO(), "arbitrary_node"));
        var task = business(1); task.setCreator("2");
        when(mapper.selectById(1L)).thenReturn(task);
        assertThrows(ServiceException.class, () -> service.getTask(1L, 1L));
        verify(runtime).taskTenantId("9");
        verify(history).taskTenantId("9");
    }
    @Test
    void configuredPageQueriesNewNodeWithoutStaticEnumeration() {
        var req = new ClothingTaskPageReqVO();
        var business = business(1).setNodePlans(List.of(Map.of("nodeKey", "NewUserTask", "startTime", "2026-09-28 10:00", "endTime", "2026-09-28 11:00")));
        when(mapper.selectPage(req, "NewUserTask", 1L, false, Set.of())).thenReturn(new PageResult<>(List.of(business), 1L));
        doReturn(List.of(runtimeTask("new-task", "p1", "NewUserTask", "1"))).when(runtime).list();
        var row = service.getConfiguredNodePage(1L, req, "NewUserTask").getList().get(0);
        assertEquals("NewUserTask", row.getCurrentNodeKey()); assertEquals("new-task", row.getTodoTaskId()); assertTrue(row.getCanHandle());
        assertEquals(java.time.LocalDateTime.of(2026, 9, 28, 11, 0), row.getNodeDeadline());
        assertThrows(ServiceException.class, () -> service.getConfiguredNodePage(1L, req, "bad node"));
    }

    @Test
    void inheritedReturnClaimControlsListButtonsCountsFilterAndFrozenState() {
        var req = new ClothingTaskPageReqVO();
        var business = business(1);
        var current = runtimeTask("returned", "p1", "NewUserTask", "1");
        var values = Map.<String, Object>of(ClothingTaskClaimState.REQUIRED, true,
                ClothingTaskClaimState.ASSIGNED_AT, 1000L);
        when(current.getTaskLocalVariables()).thenReturn(values);
        when(runtime.list()).thenReturn(List.of(current));
        when(returnClaimResolver.inherited(current, values, false)).thenReturn(Map.of(
                ClothingTaskClaimState.CLAIMED_BY, "1", ClothingTaskClaimState.CLAIMED_AT, 1000L));
        when(mapper.selectPage(req, "NewUserTask", 1L, false, Set.of()))
                .thenReturn(new PageResult<>(List.of(business), 1L));
        var row = service.getConfiguredNodePage(1L, req, "NewUserTask").getList().get(0);
        assertTrue(row.getCanHandle()); assertFalse(row.getCanClaim());
        assertEquals("CLAIMED", row.getClaim().status());
        assertEquals(1, row.getClaimedCount()); assertEquals(0, row.getWaitingClaimCount());
        business.setFrozen(true);
        assertFalse(service.getConfiguredNodePage(1L, req, "NewUserTask").getList().get(0).getCanHandle());
        req.setClaimStatus("CLAIMED"); req.setOnlyMine(true);
        when(mapper.selectDurationCandidates(req, "NewUserTask", 1L, false, Set.of(), null)).thenReturn(List.of(business));
        when(mapper.selectDurationCandidates(req, "NewUserTask", 1L, false, Set.of(), 1L)).thenReturn(List.of());
        assertEquals(1L, service.getConfiguredNodePage(1L, req, "NewUserTask").getTotal());
        req.setClaimStatus("WAIT_CLAIM");
        assertEquals(0L, service.getConfiguredNodePage(1L, req, "NewUserTask").getTotal());
        verify(flowableTaskService, never()).setVariablesLocal(anyString(), anyMap());
    }

    private HistoricTaskInstance nodeEvent(long process, String node, int status, long start, long end, String target) {
        var task = mock(HistoricTaskInstance.class);
        when(task.getProcessInstanceId()).thenReturn("p" + process);
        when(task.getTaskDefinitionKey()).thenReturn(node);
        when(task.getCreateTime()).thenReturn(new Date(start));
        when(task.getEndTime()).thenReturn(new Date(end));
        var variables = new HashMap<String, Object>();
        variables.put(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS, status);
        if (target != null) variables.put("returnTargetNodeKey", target);
        when(task.getTaskLocalVariables()).thenReturn(variables);
        return task;
    }

    @Test
    void nodeStatusIsIndependentOfBusinessStatusAndFrozenPermissions() {
        var req = new ClothingTaskPageReqVO();
        when(mapper.selectPage(req, "styling_output", 1L, false, Set.of()))
                .thenReturn(new PageResult<>(List.of(business(1).setFrozen(true)), 1L));
        var active = runtimeTask("new", "p1", "styling_output", "1");
        when(active.getCreateTime()).thenReturn(new Date(40));
        when(runtime.list()).thenReturn(List.of(active));
        var submitted = nodeEvent(1, "styling_output", 2, 10, 20, null);
        var returned = nodeEvent(1, "styling_review", 5, 30, 40, "styling_output");
        when(history.list()).thenReturn(List.of(submitted, returned));
        var row = service.getConfiguredNodePage(1L, req, "styling_output").getList().get(0);
        assertEquals("RUNNING", row.getBusinessStatus());
        assertEquals("REWORK", row.getNodeStatus());
        assertFalse(row.getCanHandle());
        verify(history).includeTaskLocalVariables();
        verify(history).taskTenantId("9");
    }

    @Test
    void nodeStatusFilterCountsAllMatchesBeforePagingAcrossCandidateBatches() {
        var req = new ClothingTaskPageReqVO().setNodeStatus("RETURN").setProcessStatus("RUNNING");
        req.setPageNo(2); req.setPageSize(1);
        when(mapper.selectDurationCandidates(req, "styling_review", 1L, false, Set.of(), null))
                .thenReturn(List.of(business(5), business(4)));
        when(mapper.selectDurationCandidates(req, "styling_review", 1L, false, Set.of(), 4L))
                .thenReturn(List.of(business(3), business(2), business(1)));
        when(mapper.selectDurationCandidates(req, "styling_review", 1L, false, Set.of(), 1L)).thenReturn(List.of());
        var events = new ArrayList<HistoricTaskInstance>();
        for (long id : List.of(5L, 4L, 3L, 2L, 1L)) {
            events.add(nodeEvent(id, "styling_review", id == 5 || id == 2 ? 2 : 5, 10, 20, "styling_output"));
        }
        when(history.list()).thenReturn(events);
        var page = service.getConfiguredNodePage(1L, req, "styling_review");
        assertEquals(3L, page.getTotal());
        assertEquals(List.of(3L), page.getList().stream().map(row -> row.getId()).toList());
        assertEquals("RETURN", page.getList().get(0).getNodeStatus());
        verify(mapper, never()).selectPage(any(), any(), any(), anyBoolean(), anySet());
        verify(adminUserApi, times(1)).getUserMap(anyCollection());
    }

    @Test
    void nodeStatusFilterCombinesWithDurationFilterAndEmptyMatchesHaveZeroTotal() {
        var req = new ClothingTaskPageReqVO().setNodeStatus("APPROVE").setDurationStatus("EXPIRED");
        var plan = List.<Map<String, Object>>of(Map.of("nodeKey", "styling_output",
                "startTime", "2026-09-28 10:00", "endTime", "2026-09-28 11:00"));
        when(mapper.selectDurationCandidates(req, "styling_output", 1L, false, Set.of(), null))
                .thenReturn(List.of(business(3).setNodePlans(plan), business(2).setNodePlans(plan), business(1).setNodePlans(plan)));
        when(mapper.selectDurationCandidates(req, "styling_output", 1L, false, Set.of(), 1L)).thenReturn(List.of());
        var events = List.of(nodeEvent(3, "styling_output", 2, 1000, 7201000, null),
                nodeEvent(2, "styling_output", 5, 1000, 7201000, "previous"),
                nodeEvent(1, "styling_output", 2, 1000, 2000, null));
        when(history.list()).thenReturn(events);
        var page = service.getConfiguredNodePage(1L, req, "styling_output");
        assertEquals(1L, page.getTotal());
        assertEquals(3L, page.getList().get(0).getId());
        assertEquals("EXPIRED", page.getList().get(0).getNodeDurationStatus());
        req.setNodeStatus("REJECT");
        page = service.getConfiguredNodePage(1L, req, "styling_output");
        assertEquals(0L, page.getTotal());
        assertTrue(page.getList().isEmpty());
    }

    @Test
    void invalidNodeStatusAndStatusWithoutNodeAreRejectedBeforeQuery() {
        var req = new ClothingTaskPageReqVO().setNodeStatus("invalid");
        assertThrows(ServiceException.class, () -> service.getConfiguredNodePage(1L, req, "styling_output"));
        req.setNodeStatus("WAIT");
        assertThrows(ServiceException.class, () -> service.getTaskPage(1L, req, null));
        verifyNoInteractions(mapper);
    }

}
