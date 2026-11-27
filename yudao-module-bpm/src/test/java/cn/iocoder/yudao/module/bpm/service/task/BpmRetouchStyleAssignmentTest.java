package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 用真实 Flowable 多实例任务验证：修图分发、本人款式、并行汇总、下载授权、退回失效。 */
class BpmRetouchStyleAssignmentTest {
    private static ProcessEngine engine;
    private BpmStyleAssignmentService service;
    private final List<BpmStyleAssignmentBatchDO> batches = new ArrayList<>();
    private Map<Long, BpmFormVersionDO> forms;
    private AdminUserApi users;
    private BpmApprovedStyleOutputService approvedOutputs;
    private BpmnModel model;
    private String instance;
    private String deployment;

    @BeforeAll static void startEngine() {
        var config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:retouch_styles_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
    }
    @AfterAll static void closeEngine() { if (engine != null) engine.close(); }
    @AfterEach void cleanup() { if (deployment != null) engine.getRepositoryService().deleteDeployment(deployment, true); }

    @BeforeEach void setup() {
        forms = new HashMap<>();
        forms.put(101L, form(101L, "ClothingTaskAssignment", "assignment", Map.of("styleSourceField", "source")));
        forms.put(102L, form(102L, "ClothingRetouchSubmission", "retouch_output",
                Map.of("styleSourceField", "source", "imageLimit", 2)));
        forms.put(103L, form(103L, "ClothingAiImageReview", "review_output", Map.of()));
        var mapper = mock(BpmStyleAssignmentBatchMapper.class);
        when(mapper.latest(anyString(), anyString(), anyBoolean())).thenAnswer(inv -> latest(inv.getArgument(1)));
        when(mapper.previousRound(any())).thenAnswer(inv -> {
            BpmStyleAssignmentBatchDO current = inv.getArgument(0);
            return batches.stream().filter(b -> b.getId() < current.getId()
                    && Objects.equals(b.getProcessInstanceId(), current.getProcessInstanceId())
                    && Objects.equals(b.getSourceTaskId(), current.getSourceTaskId())
                    && Objects.equals(b.getTargetNodeKey(), current.getTargetNodeKey()))
                    .max(Comparator.comparing(BpmStyleAssignmentBatchDO::getId)).orElse(null);
        });
        when(mapper.latestPerNode(anyString(), anyBoolean())).thenAnswer(inv -> {
            Map<String, BpmStyleAssignmentBatchDO> latest = new LinkedHashMap<>();
            for (var batch : batches) latest.put(batch.getTargetNodeKey(), batch);
            return new ArrayList<>(latest.values());
        });
        when(mapper.findBySourceTask(anyString(), anyString(), anyBoolean())).thenAnswer(inv -> batches.stream()
                .filter(b -> b.getSourceTaskId().equals(inv.getArgument(1))).reduce((a, b) -> b).orElse(null));
        when(mapper.insert(any(BpmStyleAssignmentBatchDO.class))).thenAnswer(inv -> {
            BpmStyleAssignmentBatchDO batch = inv.getArgument(0);
            batch.setId((long) batches.size() + 1); batches.add(batch); return 1;
        });
        BpmFormService formService = mock(BpmFormService.class);
        when(formService.getFormVersion(anyLong())).thenAnswer(inv -> forms.get(inv.getArgument(0)));
        service = new BpmStyleAssignmentService();
        approvedOutputs = mock(BpmApprovedStyleOutputService.class);
        ReflectionTestUtils.setField(service, "approvedOutputService", approvedOutputs);
        users = mock(AdminUserApi.class);
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        ReflectionTestUtils.setField(service, "formService", formService);
        ReflectionTestUtils.setField(service, "adminUserApi", users);
        ReflectionTestUtils.setField(service, "permissionApi", mock(PermissionApi.class));
        ReflectionTestUtils.setField(service, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(service, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(service, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(service, "repositoryService", engine.getRepositoryService());
        deploy();
    }

    private void deploy() { deploy(""); }

    private void deploy(String dispatchLoop) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  xmlns:flowable="http://flowable.org/bpmn" targetNamespace="tests">
                  <process id="clothing_new_product" isExecutable="true">
                    <startEvent id="start"/><sequenceFlow id="f1" sourceRef="start" targetRef="action_review"/>
                    <userTask id="action_review" flowable:formKey="103"/>
                    <sequenceFlow id="f2" sourceRef="action_review" targetRef="retouch_dispatch"/>
                    <userTask id="retouch_dispatch" flowable:formKey="101" %s>%s</userTask>
                    <sequenceFlow id="f3" sourceRef="retouch_dispatch" targetRef="retouch"/>
                    <userTask id="retouch" flowable:formKey="102" flowable:candidateStrategy="34"
                      flowable:assignee="${worker}" %s>%s</userTask>
                    <sequenceFlow id="f4" sourceRef="retouch" targetRef="retouch_review"/>
                    <userTask id="retouch_review"/>
                    <sequenceFlow id="f5" sourceRef="retouch_review" targetRef="end"/><endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(binding("action_review", 103, "review_output"), dispatchLoop, binding("retouch_dispatch", 101, "assignment"),
                loop(PROCESS_INSTANCE_VARIABLE_APPROVE_USER_SELECT_ASSIGNEES + "['retouch']"));
        deployment = engine.getRepositoryService().createDeployment().addString("retouch.bpmn20.xml", xml).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        model = engine.getRepositoryService().getBpmnModel(definition);
        instance = engine.getRuntimeService().startProcessInstanceById(definition).getId();
        engine.getTaskService().complete(tasks("action_review").get(0).getId());
    }

    @Test void sequentialSingleApprovalSupportsDispatchDownload() {
        redeploySequentialDispatch(1);
        productionDispatch(prepareProductionSource());
        assertEquals(1, batches.size());
        assertEquals(Set.of("1", "2"), owners());
        assertEquals(List.of("s1", "s3"), rows(productionDownload(ownerTask("1"), 1L, false), "items")
                .stream().map(row -> row.get("styleId")).toList());
    }

    @Test void sequentialDispatchWaitsForLastApprovalAndUsesFinalAssignments() {
        redeploySequentialDispatch(2);
        Object source = prepareProductionSource();
        Task first = tasks("retouch_dispatch").get(0);
        Map<String, Object> firstRound = captureDispatchRound(first);
        productionDispatch(source);
        assertTrue(batches.isEmpty(), "中间审批不能提前冻结分发批次");
        assertTrue(tasks("retouch").isEmpty());
        Task last = tasks("retouch_dispatch").get(0);
        assertNotEquals(first.getId(), last.getId());
        assertEquals(firstRound, captureDispatchRound(last));
        var request = req("assignment", Map.of("mode", "BY_STYLE", "assignments", List.of(
                Map.of("itemId", "s1", "assigneeId", 2), Map.of("itemId", "s2", "assigneeId", 1),
                Map.of("itemId", "s3", "assigneeId", 2))));
        service.beforeApprove(last, request, model, Map.of("source", source));
        finish(last, request);
        assertEquals(1, batches.size());
        assertEquals(last.getId(), latest("retouch").getSourceTaskId());
        assertEquals(List.of("s2"), rows(productionDownload(ownerTask("1"), 1L, false), "items")
                .stream().map(row -> row.get("styleId")).toList());
        assertThrows(ServiceException.class, () -> service.dispatchedDownloadResult(ownerTask("1"), 1L,
                model, "retouch_dispatch", "assignment", first.getId(), false));
        submit("1", "s2");
        assertTrue(tasks("retouch_review").isEmpty());
        submit("2", "s1", "s3");
        assertEquals(1, tasks("retouch_review").size());
    }

    private void redeploySequentialDispatch(int count) {
        engine.getRepositoryService().deleteDeployment(deployment, true);
        deploy("""
                <multiInstanceLoopCharacteristics isSequential="true">
                  <loopCardinality>%s</loopCardinality>
                  <completionCondition>${nrOfCompletedInstances&gt;=nrOfInstances}</completionCondition>
                </multiInstanceLoopCharacteristics>
                """.formatted(count));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> captureDispatchRound(Task task) {
        var snapshots = new BpmTaskActionServiceImpl();
        ReflectionTestUtils.setField(snapshots, "runtimeService", engine.getRuntimeService());
        Map<String, Object> refs = new LinkedHashMap<>();
        ReflectionTestUtils.invokeMethod(snapshots, "captureApprovalRound", task, forms.get(101L), refs);
        Map<String, Object> round = (Map<String, Object>) refs.get(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF);
        assertNotNull(round, "分发快照必须记录真实审批轮次，下载时不可跳过整轮校验");
        assertEquals(2, round.get("instanceCount"));
        assertNotNull(round.get("executionId"));
        return round;
    }

    @Test void dispatchCreatesOneTaskPerPersonAndScopesFrozenApprovedMaterials() {
        dispatch();
        assertEquals(Set.of("1", "2"), owners());
        Task mine = ownerTask("1");
        var variables = new HashMap<String, Object>(Map.of("unrelated", "secret", "retouch_output", result("s2")));
        var slots = new HashMap<String, Object>(Map.of("source", Map.of("styles", approvedStyles()), "other", "secret"));
        service.scopeForm(mine, forms.get(102L), variables, slots);
        assertEquals(Set.of("source"), variables.keySet());
        assertEquals(List.of("s1", "s3"), rows(slots.get("source"), "styles").stream().map(row -> row.get("id")).toList());
        assertEquals(List.of("https://files.test/approved-s1.png"), rows(slots.get("source"), "styles").get(0).get("selectedImageUrls"));
        assertTrue(service.isRetouchScoped(mine));
        verify(users).validateUserList(Set.of(1L, 2L));
    }

    @Test void excelPageDispatchUsesBusinessStylesWithoutAnyRetouchImages() {
        var excel = mock(BpmNormalPageExcelService.class);
        ReflectionTestUtils.setField(service, "normalPageExcelService", excel);
        when(excel.replaces(any(), eq(model), eq("source"))).thenReturn(true);
        var snapshot = Map.of("files", List.of("https://files.test/copy.xlsx"),
                "sourceTaskId", "copy-1", "reviewTaskId", "review-1");
        var styles = List.of("s1", "s2", "s3").stream().map(id -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("styleName", "款式" + id); row.put("pageExcelSnapshot", snapshot);
            return row;
        }).toList();
        when(excel.dispatchSource(any(), eq(model))).thenReturn(Map.of("styles", styles));
        // 即便传入伪造的来源，实际分发仍只使用 Excel 服务返回的可信款号。
        dispatch(List.of(Map.of("id", "forged")));
        assertEquals(Set.of("1", "2"), owners());
        assertEquals(snapshot, latest("retouch").getStylesJson().get(0).get("pageExcelSnapshot"));
        verifyNoInteractions(approvedOutputs);
        submit("1", "s1", "s3");
        assertTrue(tasks("retouch_review").isEmpty());
        submit("2", "s2");
        assertEquals(1, tasks("retouch_review").size());
    }

    @Test void pageProductionRuntimeGroupsOnlyOwnStylesWithoutChangingPublishedForm() {
        dispatch();
        var batch = latest("retouch");
        batch.getStylesJson().forEach(row -> row.put("styleName", "s3".equals(row.get("id"))
            ? "JRN65653红色卫衣主拍（主）+JQG63130半裙搭配"
            : "JRN65653红色卫衣主拍（主）+JLB65396牛仔裤搭配"));
        var deployed = engine.getRepositoryService().getBpmnModel(ownerTask("1").getProcessDefinitionId());
        deployed.getMainProcess().getFlowElement("retouch").setName("页面制作");
        var published = new ArrayList<>(forms.get(102L).getFields());
        var rendered = form(102L, "ClothingRetouchSubmission", "retouch_output",
                Map.of("styleSourceField", "source", "imageLimit", 2));
        service.scopeForm(ownerTask("1"), rendered, new HashMap<>(), new HashMap<>());
        String json = rendered.getFields().toString();
        assertTrue(json.contains("pageProductionGroups"));
        assertTrue(json.contains("JRN65653"));
        var rule = rendered.getFields().stream().map(field -> JsonUtils.parseObject(field, Map.class))
            .filter(field -> "retouch_output".equals(field.get("field"))).findFirst().orElseThrow();
        assertEquals(Map.of("s1", "JRN65653", "s3", "JRN65653"),
            ((Map<?, ?>) rule.get("props")).get("pageProductionGroups"));
        assertFalse(json.contains("s2"), "不得聚合同款但属于其他人的方案");
        assertEquals(published, forms.get(102L).getFields(), "不能修改已发布表单快照");
        deployed.getMainProcess().getFlowElement("retouch").setName("修图");
        service.scopeForm(ownerTask("1"), rendered, new HashMap<>(), new HashMap<>());
        assertFalse(rendered.getFields().toString().contains("pageProductionGroups"));
    }

    @Test void numericBusinessCodeGroupsOnlyCurrentAssigneesFrozenStyles() {
        dispatch();
        ReflectionTestUtils.setField(service, "businessStyleProviders", List.of((BpmBusinessStyleProvider) id -> Set.of("123")));
        latest("retouch").getStylesJson().forEach(row -> {
            row.put("styleName", "123");
            row.remove("mainStyleNo");
        });
        engine.getRepositoryService().getBpmnModel(ownerTask("1").getProcessDefinitionId())
                .getMainProcess().getFlowElement("retouch").setName("页面制作");
        var rendered = form(102L, "ClothingRetouchSubmission", "retouch_output", Map.of("styleSourceField", "source"));
        service.scopeForm(ownerTask("1"), rendered, new HashMap<>(), new HashMap<>());
        var rule = rendered.getFields().stream().map(field -> JsonUtils.parseObject(field, Map.class))
                .filter(field -> "retouch_output".equals(field.get("field"))).findFirst().orElseThrow();
        assertEquals(Map.of("s1", "123", "s3", "123"), ((Map<?, ?>) rule.get("props")).get("pageProductionGroups"));
    }

    @Test void allWorkersMustCompleteBeforeAggregatingInSourceOrder() {
        dispatch();
        submit("1", "s1", "s3");
        assertTrue(tasks("retouch_review").isEmpty());
        assertTrue(service.aggregate(instance, "retouch").isEmpty());
        assertNull(engine.getRuntimeService().getVariable(instance, "retouch_output"));
        submit("2", "s2");
        assertEquals(1, tasks("retouch_review").size());
        Map<String, Object> aggregated = service.aggregate(instance, "retouch");
        assertEquals(List.of("s1", "s2", "s3"), rows(aggregated.get("retouch_output"), "items").stream().map(row -> row.get("styleId")).toList());
        assertEquals("COMPLETED", latest("retouch").getStatus());
        assertNull(engine.getRuntimeService().getVariable(instance, "retouch_output"));
    }

    @Test void rejectsCrossPersonStylesAndDoesNotRecordResults() {
        dispatch();
        assertThrows(ServiceException.class, () -> service.beforeApprove(ownerTask("1"), req("retouch_output", result("s1", "s2", "s3")), model, Map.of()));
        assertTrue(latest("retouch").getResultsJson().isEmpty());
    }

    @Test void rejectsMissingOrDuplicateStyles() {
        dispatch();
        for (String[] ids : List.of(new String[]{"s1"}, new String[]{"s1", "s1", "s3"})) {
            assertThrows(ServiceException.class, () -> service.beforeApprove(ownerTask("1"), req("retouch_output", result(ids)), model, Map.of()));
        }
    }

    @Test void rejectsEmptyTooManyDuplicateAndMalformedImages() {
        dispatch();
        List<List<String>> invalid = List.of(List.of(), List.of("https://x/a", "https://x/b", "https://x/c"),
                List.of("https://x/a", "https://x/a"), List.of("javascript:alert(1)"));
        for (List<String> images : invalid) {
            Map<String, Object> value = result("s1", "s3");
            rows(value, "items").get(0).put("retouchedImages", images);
            assertThrows(ServiceException.class, () -> service.beforeApprove(ownerTask("1"), req("retouch_output", value), model, Map.of()));
        }
    }

    @Test void reconstructsNamesAndStripsUntrustedProperties() {
        dispatch();
        Map<String, Object> value = result("s1", "s3");
        value.put("forged", "secret");
        rows(value, "items").get(0).put("styleName", "forged");
        rows(value, "items").get(0).put("assigneeId", 999);
        var request = req("retouch_output", value);
        service.beforeApprove(ownerTask("1"), request, model, Map.of());
        assertEquals(Set.of("schemaVersion", "items"), value.keySet());
        Map<String, Object> first = rows(value, "items").get(0);
        assertEquals("款式s1", first.get("styleName"));
        assertEquals(Set.of("styleId", "styleName", "retouchedImages"), first.keySet());
    }

    @Test void draftActionsAllowEmptyImagesButNeverOtherPersonsStyles() {
        dispatch();
        Map<String, Object> value = result("s1", "s3");
        rows(value, "items").get(0).put("retouchedImages", List.of());
        Map<String, Object> scoped = service.scopeAction(ownerTask("1"), forms.get(102L), Map.of("retouch_output", value, "source", "forged"));
        assertEquals(2, rows(scoped.get("source"), "styles").size());
        assertThrows(ServiceException.class, () -> service.scopeAction(ownerTask("1"), forms.get(102L), Map.of("retouch_output", result("s2"))));
    }

    @Test void downloadsUseRetouchOwnersAndRequireTheSameReviewSource() {
        dispatch();
        Task mine = ownerTask("1");
        assertEquals(Set.of("s1", "s3"), service.retouchDownloadStyleIds(mine, 1L, model, "action_review", "review_output", false));
        Map<String, Object> frozen = service.retouchDownloadResult(mine, 1L, model, "action_review", "review_output", false);
        assertEquals(List.of("s1", "s3"), rows(frozen, "styles").stream().map(row -> row.get("id")).toList());
        assertTrue(rows(frozen, "styles").stream().allMatch(row -> "CONFIRMED".equals(row.get("status"))
                && !((List<?>) row.get("selectedImageUrls")).isEmpty()));
        assertEquals(3, rows(service.retouchDownloadResult(mine, 9L, model, "action_review", "review_output", true), "styles").size());
        // 下载按请求人的款式范围过滤，原有逻辑不要求其持有传入的当前待办。
        assertEquals(List.of("s2"), rows(service.retouchDownloadResult(mine, 2L, model,
                "action_review", "review_output", false), "styles").stream().map(row -> row.get("id")).toList());
        assertThrows(ServiceException.class, () -> service.retouchDownloadResult(mine, 1L, model, "model_review", "review_output", true));
        assertEquals(Set.of("s1", "s2", "s3"), service.retouchDownloadStyleIds(mine, 9L, model, "action_review", "review_output", true));
        assertEquals(Set.of("s2"), service.retouchDownloadStyleIds(mine, 2L, model, "action_review", "review_output", false));
        assertThrows(ServiceException.class, () -> service.retouchDownloadStyleIds(mine, 1L, model, "action_review", "wrong_field", false));
        assertThrows(ServiceException.class, () -> service.retouchDownloadStyleIds(mine, 1L, model, "model_review", "review_output", true));
    }

    @Test void returningInvalidatesBothDownloadAndSubmissionAndNeverFallsBack() {
        dispatch();
        Task mine = ownerTask("1");
        service.beforeReturn(mine, "retouch_dispatch", model);
        assertEquals("INVALID", latest("retouch").getStatus());
        assertThrows(ServiceException.class, () -> service.retouchDownloadResult(mine, 1L, model, "action_review", "review_output", false));
        assertTrue(service.isRetouchScoped(mine));
        assertTrue(service.aggregate(instance, "retouch").isEmpty());
        assertThrows(ServiceException.class, () -> service.retouchDownloadStyleIds(mine, 1L, model, "action_review", "review_output", false));
        assertThrows(ServiceException.class, () -> service.beforeApprove(mine, req("retouch_output", result("s1", "s3")), model, Map.of()));
    }

    @Test void historyMaskKeepsOnlyOwnRetouchResults() {
        Map<String, Object> values = Map.of("retouch_output", result("s1", "s2", "s3"));
        Map<String, Object> masked = BpmStyleAssignmentService.maskVariables(values, Set.of("s2"));
        assertEquals(List.of("s2"), rows(masked.get("retouch_output"), "items").stream().map(row -> row.get("styleId")).toList());
        assertEquals(3, rows(values.get("retouch_output"), "items").size());
    }

    @Test void rejectsDispatchWithoutConfirmedSelectedImages() {
        for (String invalid : List.of("status", "images")) {
            var styles = approvedStyles();
            styles.get(0).put(invalid.equals("status") ? "status" : "selectedImageUrls", invalid.equals("status") ? "PENDING" : List.of());
            assertThrows(ServiceException.class, () -> dispatch(styles));
        }
        assertTrue(batches.isEmpty());
    }

    @Test void rejectsDispatchOrSubmissionSlotsMappedToAnotherComponent() {
        UserTask dispatch = (UserTask) model.getMainProcess().getFlowElement("retouch_dispatch");
        dispatch.setAttributes(new HashMap<>());
        assertThrows(ServiceException.class, () -> dispatch(approvedStyles()));
        assertTrue(batches.isEmpty());
    }

    @Test void rejectsRetouchInputNotMappedToItsOwnDispatch() {
        UserTask retouch = (UserTask) model.getMainProcess().getFlowElement("retouch");
        retouch.getAttributes().get(USER_TASK_FORM_INPUT_BINDINGS).get(0).setValue("[]");
        assertThrows(ServiceException.class, () -> dispatch(approvedStyles()));
        assertTrue(batches.isEmpty());
    }

    @Test void productionDispatchUsesApprovedSubmissionSnapshotRatherThanSubmittedSlotData() {
        Map<String, Object> approved = prepareProductionSource();
        productionDispatch(Map.of("items", List.of())); // 不能用请求中的空值替代服务端审核快照。
        assertEquals(List.of("s1", "s2", "s3"), latest("retouch").getStylesJson().stream().map(row -> row.get("id")).toList());
        assertEquals(List.of("https://files.test/retouched-s1.png"), latest("retouch").getStylesJson().get(0).get("retouchedImages"));
        rows(approved, "items").get(0).put("retouchedImages", List.of("https://files.test/later.png"));
        Map<String, Object> downloaded = productionDownload(ownerTask("1"), 1L, false);
        assertEquals(List.of("s1", "s3"), rows(downloaded, "items").stream().map(row -> row.get("styleId")).toList());
        assertEquals(List.of("https://files.test/retouched-s1.png"), rows(downloaded, "items").get(0).get("retouchedImages"));
        assertFalse(downloaded.containsKey("styles"));
    }

    @Test void productionDownloadScopesByThisDispatchAndSupportsExplicitAllScope() {
        productionDispatch(prepareProductionSource());
        Task mine = ownerTask("2");
        assertEquals(List.of("s2"), rows(productionDownload(mine, 2L, false), "items").stream().map(row -> row.get("styleId")).toList());
        assertEquals(3, rows(productionDownload(mine, 99L, true), "items").size());
        assertEquals(List.of("s1", "s3"), rows(productionDownload(mine, 1L, false), "items")
                .stream().map(row -> row.get("styleId")).toList());
    }

    @Test void productionDownloadRejectsOtherStageFieldAndOldDispatchTask() {
        productionDispatch(prepareProductionSource());
        Task mine = ownerTask("1");
        String sourceId = latest("retouch").getSourceTaskId();
        assertThrows(ServiceException.class, () -> service.dispatchedDownloadResult(mine, 1L, model,
                "other_dispatch", "assignment", sourceId, false));
        assertThrows(ServiceException.class, () -> service.dispatchedDownloadResult(mine, 1L, model,
                "retouch_dispatch", "wrong_field", sourceId, false));
        assertThrows(ServiceException.class, () -> service.dispatchedDownloadResult(mine, 1L, model,
                "retouch_dispatch", "assignment", "old-task", false));
    }

    @Test void productionDownloadAndSubmissionAreInvalidatedTogether() {
        productionDispatch(prepareProductionSource());
        Task mine = ownerTask("1");
        service.beforeReturn(mine, "retouch_dispatch", model);
        assertThrows(ServiceException.class, () -> productionDownload(mine, 1L, false));
        assertThrows(ServiceException.class, () -> productionDownload(mine, 99L, true));
        assertTrue(service.aggregate(instance, "retouch").isEmpty());
    }

    @Test void productionDownloadRevalidatesApprovedSourceWithoutFallingBackToUploads() {
        productionDispatch(prepareProductionSource());
        when(approvedOutputs.resolve(any(), any(), eq(model))).thenThrow(new ServiceException(999, "成果已失效"));
        assertThrows(ServiceException.class, () -> productionDownload(ownerTask("1"), 1L, false));
    }

    @Test void productionRequiresAllWorkersAndKeepsOriginalStyleOrder() {
        productionDispatch(prepareProductionSource());
        submit("1", "s1", "s3");
        assertTrue(tasks("retouch_review").isEmpty());
        assertTrue(service.aggregate(instance, "retouch").isEmpty());
        submit("2", "s2");
        assertEquals(List.of("s1", "s2", "s3"), rows(service.aggregate(instance, "retouch").get("retouch_output"), "items")
                .stream().map(row -> row.get("styleId")).toList());
    }

    @Test void productionFormReceivesOnlyItsAssignedStylesAndNoExistingUploadDefaults() {
        productionDispatch(prepareProductionSource());
        var variables = new HashMap<String, Object>(Map.of("retouch_output", result("s2"), "private", "secret"));
        var slots = new HashMap<String, Object>();
        service.scopeForm(ownerTask("1"), forms.get(102L), variables, slots);
        assertEquals(List.of("s1", "s3"), rows(slots.get("source"), "styles").stream().map(row -> row.get("styleId")).toList());
        assertFalse(variables.containsKey("retouch_output"));
        assertFalse(variables.containsKey("private"));
    }

    @Test void productionRejectsInvalidApprovedSubmissionImagesAndStableIds() {
        for (String error : List.of("empty", "duplicate", "url", "id", "name", "uploading")) {
            Map<String, Object> source = result("s1", "s2", "s3");
            Map<String, Object> first = rows(source, "items").get(0);
            switch (error) {
                case "empty" -> first.put("retouchedImages", List.of());
                case "duplicate" -> first.put("retouchedImages", List.of("https://x/a", "https://x/a"));
                case "url" -> first.put("retouchedImages", List.of("javascript:alert(1)"));
                case "id" -> first.put("styleId", "s2");
                case "name" -> first.put("styleName", "");
                case "uploading" -> source.put("_uploading", true);
            }
            assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.approvedSubmissionSources(source));
        }
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.approvedSubmissionSources(Map.of("styles", approvedStyles())));
    }

    @Test void existingRetouchDispatchCanAlsoBeUsedAsADownloadSource() {
        dispatch();
        Map<String, Object> value = productionDownload(ownerTask("1"), 1L, false);
        assertEquals(List.of("s1", "s3"), rows(value, "styles").stream().map(row -> row.get("id")).toList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void reviewReturnKeepsAssignedDownloadButRequiresFreshSubmission(boolean production) {
        if (production) productionDispatch(prepareProductionSource()); else dispatch();
        Task oldTask = ownerTask("1");
        Map<String, Object> frozenDownload = productionDownload(oldTask, 1L, false);
        submit("1", "s1", "s3"); submit("2", "s2");
        for (int round = 1; round <= 2; round++) {
            Task review = tasks("retouch_review").get(0);
            var previous = latest("retouch");
            String oldTaskId = previous.getTaskIdsJson().get("1");
            String otherTaskId = previous.getTaskIdsJson().get("2");
            service.validateReturnTarget(review, "retouch");
            var next = service.beforeReturn(review, "retouch", model);
            engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                    .moveActivityIdsToSingleActivityId(List.of("retouch_review"), "retouch").changeState();
            service.afterReturn(next);
            String snapshot = JsonUtils.toJsonString(previous);
            assertEquals("INVALID", previous.getStatus());
            assertEquals("ACTIVE", next.getStatus());
            assertEquals(previous.getSourceTaskId(), next.getSourceTaskId());
            assertEquals(Set.of("1", "2"), owners());
            assertNotEquals(oldTaskId, ownerTask("1").getId());
            assertEquals(frozenDownload, productionDownload(ownerTask("1"), 1L, false));
            assertThrows(ServiceException.class, () -> productionDownload(oldTask, 1L, false));
            assertTrue(next.getResultsJson().isEmpty());
            assertTrue(service.aggregate(instance, "retouch").isEmpty());
            var variables = new HashMap<String, Object>(Map.of("retouch_output", result("s2")));
            var slots = new HashMap<String, Object>();
            service.scopeForm(ownerTask("1"), forms.get(102L), variables, slots);
            assertEquals(previous.getResultsJson().get(oldTaskId), variables.get("retouch_output"));
            assertEquals(2, rows(slots.get("source"), "styles").size());
            var otherVariables = new HashMap<String, Object>();
            service.scopeForm(ownerTask("2"), forms.get(102L), otherVariables, new HashMap<>());
            assertEquals(previous.getResultsJson().get(otherTaskId), otherVariables.get("retouch_output"));
            var images = List.of("https://files.test/rework-" + round + ".png");
            rows(variables.get("retouch_output"), "items").get(0).put("retouchedImages", images);
            assertEquals(snapshot, JsonUtils.toJsonString(previous));
            Task mine = ownerTask("1");
            // 模拟表单经 JSON 返回客户端、编辑后再提交的独立请求。
            var request = req("retouch_output", JsonUtils.parseObject(
                    JsonUtils.toJsonString(variables.get("retouch_output")), Object.class));
            service.beforeApprove(mine, request, model, Map.of()); finish(mine, request);
            assertTrue(tasks("retouch_review").isEmpty());
            assertEquals("ACTIVE", next.getStatus());
            Task other = ownerTask("2");
            var otherRequest = req("retouch_output", JsonUtils.parseObject(
                    JsonUtils.toJsonString(otherVariables.get("retouch_output")), Object.class));
            service.beforeApprove(other, otherRequest, model, Map.of()); finish(other, otherRequest);
            assertEquals(1, tasks("retouch_review").size());
            assertEquals("COMPLETED", next.getStatus());
            var merged = rows(service.aggregate(instance, "retouch").get("retouch_output"), "items");
            assertEquals(List.of("s1", "s2", "s3"), merged.stream().map(row -> row.get("styleId")).toList());
            assertEquals(images, merged.get(0).get("retouchedImages"));
            assertEquals(snapshot, JsonUtils.toJsonString(previous));
        }
    }

    private Map<String, Object> prepareProductionSource() {
        UserTask dispatch = (UserTask) model.getMainProcess().getFlowElement("retouch_dispatch");
        dispatch.getAttributes().get(USER_TASK_FORM_INPUT_BINDINGS).get(0).setValue(JsonUtils.toJsonString(List.of(Map.of(
                "targetField", "source", "sourceType", "NODE_COMPONENT", "sourceNodeKey", "action_review",
                "sourceFormVersionId", 103, "sourceField", cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput.OUTPUT_FIELD))));
        Map<String, Object> source = result("s1", "s2", "s3");
        when(approvedOutputs.resolve(any(), any(), eq(model))).thenReturn(source);
        return source;
    }

    private void productionDispatch(Object source) {
        Task task = tasks("retouch_dispatch").get(0);
        var assignment = Map.of("mode", "BY_STYLE", "assignments", List.of(
                Map.of("itemId", "s1", "assigneeId", 1), Map.of("itemId", "s2", "assigneeId", 2),
                Map.of("itemId", "s3", "assigneeId", 1)));
        var request = req("assignment", assignment);
        service.beforeApprove(task, request, model, Map.of("source", source));
        finish(task, request);
    }

    private Map<String, Object> productionDownload(Task task, Long user, boolean all) {
        return service.dispatchedDownloadResult(task, user, model, "retouch_dispatch", "assignment",
                latest("retouch").getSourceTaskId(), all);
    }

    private void dispatch() { dispatch(approvedStyles()); }
    private void dispatch(List<Map<String, Object>> styles) {
        Task task = tasks("retouch_dispatch").get(0);
        var assignment = Map.of("mode", "BY_STYLE", "assignments", List.of(
                Map.of("itemId", "s1", "assigneeId", 1), Map.of("itemId", "s2", "assigneeId", 2),
                Map.of("itemId", "s3", "assigneeId", 1)));
        var request = req("assignment", assignment);
        service.beforeApprove(task, request, model, Map.of("source", Map.of("styles", styles)));
        finish(task, request);
    }
    private static List<Map<String, Object>> approvedStyles() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String id : List.of("s1", "s2", "s3")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "review-" + id); row.put("sourceStyleId", id); row.put("styleName", "款式" + id);
            row.put("status", "CONFIRMED"); row.put("selectedImageUrls", List.of("https://files.test/approved-" + id + ".png"));
            rows.add(row);
        }
        return rows;
    }
    private static Map<String, Object> result(String... ids) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String id : ids) rows.add(new LinkedHashMap<>(Map.of("styleId", id, "styleName", "款式" + id,
                "retouchedImages", List.of("https://files.test/retouched-" + id + ".png"))));
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "items", rows));
    }
    private void submit(String user, String... ids) {
        Task task = ownerTask(user);
        var request = req("retouch_output", result(ids));
        service.beforeApprove(task, request, model, Map.of()); finish(task, request);
    }
    private Task ownerTask(String owner) {
        return tasks("retouch").stream().filter(task -> owner.equals(task.getAssignee())).findFirst().orElseThrow();
    }
    private Set<String> owners() {
        Set<String> result = new HashSet<>(); tasks("retouch").forEach(task -> result.add(task.getAssignee())); return result;
    }
    private void finish(Task task, BpmTaskApproveReqVO request) {
        Map<String, Object> process = new HashMap<>(engine.getRuntimeService().getVariables(instance));
        process.putAll(request.getVariables());
        service.scopeProcessVariables(task, process);
        engine.getRuntimeService().setVariables(instance, process);
        engine.getTaskService().complete(task.getId(), request.getVariables(), true);
        service.afterComplete(task);
    }
    private List<Task> tasks(String node) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey(node).list();
    }
    private BpmStyleAssignmentBatchDO latest(String node) {
        return batches.stream().filter(b -> node.equals(b.getTargetNodeKey())).reduce((a, b) -> b).orElse(null);
    }
    @SuppressWarnings("unchecked") private static List<Map<String, Object>> rows(Object value, String key) {
        return (List<Map<String, Object>>) ((Map<?, ?>) value).get(key);
    }
    private static BpmTaskApproveReqVO req(String field, Object value) {
        return new BpmTaskApproveReqVO().setVariables(new HashMap<>(Map.of(field, value)));
    }
    private static BpmFormVersionDO form(long id, String type, String field, Map<String, Object> props) {
        return new BpmFormVersionDO().setId(id).setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "FormInputSlot", "field", "source")),
                JsonUtils.toJsonString(Map.of("type", type, "field", field, "props", props))));
    }
    private static String loop(String collection) {
        return """
                <multiInstanceLoopCharacteristics isSequential="false" flowable:collection="${%s}" flowable:elementVariable="worker">
                  <completionCondition>${nrOfCompletedInstances&gt;=nrOfInstances}</completionCondition>
                </multiInstanceLoopCharacteristics>
                """.formatted(collection);
    }
    private static String binding(String node, long form, String field) {
        return "flowable:inputBindings='" + JsonUtils.toJsonString(List.of(Map.of("targetField", "source",
                "sourceType", "NODE_COMPONENT", "sourceNodeKey", node, "sourceFormVersionId", form, "sourceField", field))) + "'";
    }
}
