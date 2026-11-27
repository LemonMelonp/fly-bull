package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.HistoryService;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmStyleAssignmentServiceTest {
    @Test void otherBusinessDoesNotRequireDistributionBatchForInputReading() {
        Task consumer = mock(Task.class);
        when(consumer.getProcessDefinitionId()).thenReturn("other-business:1:1");
        assertNull(service.getOrSignDispatchSource(consumer, "dispatch", null));
        verifyNoInteractions(mapper);
    }

    @Test void dispatchSupportsOnlySingleSequentialAndStandardOrSign() {
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateDispatchLoop(null));
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setSequential(false);
        loop.setCompletionCondition("${ nrOfCompletedInstances > 0 }");
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateDispatchLoop(loop));
        for (String condition : List.of("", "${nrOfCompletedInstances>=nrOfInstances}",
                "${nrOfCompletedInstances/nrOfInstances>=0.5}", "${true}")) {
            loop.setCompletionCondition(condition);
            assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateDispatchLoop(loop));
        }
        loop.setSequential(true);
        loop.setCompletionCondition("${nrOfCompletedInstances>=nrOfInstances}");
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateDispatchLoop(loop));
        loop.setCompletionCondition("${nrOfCompletedInstances>0}");
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateDispatchLoop(loop));
    }

    @Test void publishChecksDispatchEvenWithoutDownloadConfiguration() {
        var definition = new org.flowable.bpmn.model.BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        process.setId("clothing_new_product"); definition.addProcess(process);
        var dispatch = new UserTask(); dispatch.setId("dynamic-dispatch"); dispatch.setFormKey("101");
        var loop = new MultiInstanceLoopCharacteristics();
        loop.setCompletionCondition("${nrOfCompletedInstances>0}"); dispatch.setLoopCharacteristics(loop);
        process.addFlowElement(dispatch);
        var generator = new UserTask(); generator.setId("dynamic-generate"); generator.setFormKey("102");
        process.addFlowElement(generator);
        var link = new org.flowable.bpmn.model.SequenceFlow(dispatch.getId(), generator.getId());
        link.setId("dispatch-link"); link.setTargetFlowElement(generator); link.setSourceFlowElement(dispatch);
        dispatch.getOutgoingFlows().add(link); generator.getIncomingFlows().add(link); process.addFlowElement(link);
        when(formService.getFormVersion(102L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingAiImageGenerator\",\"field\":\"result\"}")));
        when(formService.getFormVersion(101L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingTaskAssignment\",\"field\":\"assignments\"}")));
        var model = mock(org.flowable.engine.repository.Model.class);
        when(model.getKey()).thenReturn("clothing_new_product");
        assertDoesNotThrow(() -> service.validate(1L, model, definition));
        loop.setCompletionCondition("${nrOfCompletedInstances/nrOfInstances>=0.5}");
        assertThrows(ServiceException.class, () -> service.validate(1L, model, definition));
        when(model.getKey()).thenReturn("other-business");
        assertDoesNotThrow(() -> service.validate(1L, model, definition));
    }
    private BpmStyleAssignmentService service;
    private BpmStyleAssignmentBatchMapper mapper;
    private BpmFormService formService;
    private BpmStyleAssignmentBatchDO batch;
    private Task task;
    private BpmFormVersionDO form;
    private TaskQuery query;

    @BeforeEach
    void setup() {
        service = new BpmStyleAssignmentService();
        mapper = mock(BpmStyleAssignmentBatchMapper.class);
        formService = mock(BpmFormService.class);
        TaskService tasks = mock(TaskService.class);
        query = mock(TaskQuery.class, RETURNS_SELF);
        when(tasks.createTaskQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        ReflectionTestUtils.setField(service, "formService", formService);
        ReflectionTestUtils.setField(service, "taskService", tasks);
        ReflectionTestUtils.setField(service, "repositoryService", mock(org.flowable.engine.RepositoryService.class));
        ReflectionTestUtils.setField(service, "permissionApi", mock(PermissionApi.class));
        task = task("ta", "1");
        batch = new BpmStyleAssignmentBatchDO().setId(1L).setProcessInstanceId("p")
                .setSourceTaskId("dispatch").setTargetNodeKey("model_image_generate")
                .setTargetFormVersionId(102L).setResultField("dynamic_output_uuid").setMaterialField("source")
                .setStatus("ACTIVE").setStylesJson(List.of(source("s1"), source("s2"), source("s3")))
                .setAssigneesJson(Map.of("s1", 1L, "s2", 2L, "s3", 1L))
                .setTaskIdsJson(Map.of("1", "ta", "2", "tb")).setResultsJson(new LinkedHashMap<>());
        when(mapper.latest(eq("p"), eq("model_image_generate"), anyBoolean())).thenReturn(batch);
        when(mapper.latest(eq("p"), isNull(), anyBoolean())).thenReturn(batch);
        when(mapper.latestPerNode(eq("p"), anyBoolean())).thenReturn(List.of(batch));
        HistoryService history = mock(HistoryService.class);
        HistoricTaskInstanceQuery historyQuery = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        HistoricTaskInstance source = mock(HistoricTaskInstance.class);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(historyQuery);
        when(historyQuery.singleResult()).thenReturn(source);
        when(source.getProcessInstanceId()).thenReturn("p");
        when(source.getTaskDefinitionKey()).thenReturn("image_dispatch");
        ReflectionTestUtils.setField(service, "historyService", history);
        form = new BpmFormVersionDO().setId(102L).setFields(List.of(
                "{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                "{\"type\":\"ClothingAiImageGenerator\",\"field\":\"dynamic_output_uuid\",\"props\":{\"materialSourceField\":\"source\",\"allowAddStyle\":true}}"));
        when(formService.getFormVersion(102L)).thenReturn(form);
    }
    @Test
    void historicalAggregateUsesOriginalBatchEvenAfterReworkInvalidation() {
        batch.setStatus("INVALID");
        batch.setResultsJson(Map.of("1", result("s1", "s3"), "2", result("s2")));
        var newer = new BpmStyleAssignmentBatchDO().setId(2L)
                .setTaskIdsJson(Map.of("1", "new-a", "2", "new-b"));
        when(mapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(newer, batch));
        var first = completedTask("ta", 1000);
        var second = completedTask("tb", 1200);

        var result = service.aggregateHistoric(second, List.of(first, second), new Date(2000));

        var rows = (List<?>) ((Map<?, ?>) result.get("dynamic_output_uuid")).get("styles");
        assertEquals(List.of("s1", "s2", "s3"), rows.stream()
                .map(row -> ((Map<?, ?>) row).get("sourceStyleId")).toList());
        verify(mapper, never()).latest("p", "model_image_generate", false);
    }

    @Test
    void historicalFormKeepsOriginalPersonsFrozenInputsAndSavedResultsAfterRework() {
        batch.setStatus("INVALID");
        var newer = new BpmStyleAssignmentBatchDO().setTaskIdsJson(Map.of("1", "new-a"));
        when(mapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(newer, batch));
        var historic = completedTask("ta", 1000);
        when(historic.getAssignee()).thenReturn("1");
        when(historic.getFormKey()).thenReturn("102");
        Map<String, Object> saved = result("s1", "s3");
        Map<String, Object> variables = new HashMap<>(Map.of("dynamic_output_uuid", saved,
                "source", Map.of("styles", batch.getStylesJson()), "otherSlot", result("s2")));
        Map<String, Object> slots = new HashMap<>(Map.of("source", Map.of("styles", batch.getStylesJson()),
                "otherSlot", result("s2")));
        service.scopeHistoricForm(historic, form, variables, slots);
        assertSame(saved, variables.get("dynamic_output_uuid"));
        assertEquals(Set.of("source"), slots.keySet());
        var styles = (List<?>) ((Map<?, ?>) slots.get("source")).get("styles");
        assertEquals(List.of("s1", "s3"), styles.stream().map(row -> ((Map<?, ?>) row).get("id")).toList());
        assertFalse(variables.containsKey("otherSlot"));
        verify(mapper, never()).latest("p", "model_image_generate", false);
    }

    @Test
    void historicalAggregateCannotExposePartialOrFutureSubmissions() {
        when(mapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(List.of(batch));
        var first = completedTask("ta", 1000);
        var later = completedTask("tb", 3000);
        assertEquals(Map.of(), service.aggregateHistoric(first, List.of(first, later), new Date(2000)));
    }

    @Test void retouchReviewOriginalsFollowBoundBatchVisibleStylesAndOriginalRound() {
        var model = new org.flowable.bpmn.model.BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        model.addProcess(process);
        var reviewNode = new UserTask(); reviewNode.setId("retouch_review"); process.addFlowElement(reviewNode);
        var binding = new cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding()
                .setTargetField("reviewInput").setSourceNodeKey("model_image_generate")
                .setSourceFormVersionId(102L).setSourceField("dynamic_output_uuid");
        var attribute = new org.flowable.bpmn.model.ExtensionAttribute();
        attribute.setNamespace(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE);
        attribute.setName(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_FORM_INPUT_BINDINGS);
        attribute.setValue(JsonUtils.toJsonString(List.of(binding))); reviewNode.addAttribute(attribute);
        var consumer = mock(Task.class);
        when(consumer.getProcessInstanceId()).thenReturn("p");
        when(consumer.getTaskDefinitionKey()).thenReturn("retouch_review");
        when(consumer.getCreateTime()).thenReturn(new Date(2000));
        form.setFields(List.of("{\"type\":\"ClothingRetouchSubmission\",\"field\":\"dynamic_output_uuid\"}"));
        batch.setStatus("INVALID"); // 退回后查看旧审核，仍读取当时的批次。
        var first = completedTask("ta", 1000);
        var second = completedTask("tb", 1200);
        var future = completedTask("new-a", 3000);
        for (var item : List.of(first, second, future)) when(item.getFormKey()).thenReturn("102");
        when(first.getCreateTime()).thenReturn(new Date(500));
        when(second.getCreateTime()).thenReturn(new Date(510));
        var newer = new BpmStyleAssignmentBatchDO().setTaskIdsJson(Map.of("1", "new-a"));
        when(mapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(List.of(newer, batch));
        var history = mock(HistoryService.class);
        var query = mock(HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of(future, first, second));
        ReflectionTestUtils.setField(service, "historyService", history);

        var result = service.retouchReviewSource(consumer, "reviewInput", Set.of("s1", "s3"), model);
        assertNotNull(result);
        assertEquals(List.of("s1", "s3"), result.styles().stream().map(row -> row.get("id")).toList());
        assertEquals(new Date(500), result.startedAt());
        assertNull(service.retouchReviewSource(consumer, "otherInput", Set.of("s1"), model));
        assertNull(service.retouchReviewSource(consumer, "reviewInput", Set.of(), model));
        when(query.list()).thenReturn(List.of(first)); // 同批未全部完成，不能借用部分成果。
        assertNull(service.retouchReviewSource(consumer, "reviewInput", Set.of("s1"), model));
        when(query.list()).thenReturn(List.of(first, second));
        batch.setResultField("anotherResult");
        assertNull(service.retouchReviewSource(consumer, "reviewInput", Set.of("s1"), model));
        batch.setResultField("dynamic_output_uuid");
        when(second.getFormKey()).thenReturn("999");
        assertNull(service.retouchReviewSource(consumer, "reviewInput", Set.of("s1"), model));
        when(second.getFormKey()).thenReturn("102");
        form.setFields(List.of("{\"type\":\"ClothingRetouchSubmission\",\"field\":\"dynamic_output_uuid\",\"props\":{\"pageProduction\":true}}"));
        assertNull(service.retouchReviewSource(consumer, "reviewInput", Set.of("s1"), model));
    }

    private HistoricTaskInstance completedTask(String id, long end) {
        var task = mock(HistoricTaskInstance.class);
        when(task.getId()).thenReturn(id);
        when(task.getProcessInstanceId()).thenReturn("p");
        when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:1:definition");
        when(task.getTaskDefinitionKey()).thenReturn("model_image_generate");
        when(task.getEndTime()).thenReturn(new Date(end));
        when(task.getTaskLocalVariables()).thenReturn(Map.of(
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS,
                cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum.APPROVE.getStatus()));
        return task;
    }

    @Test
    void reviewedSourcesUseOriginalStyleIdsAndRestoreNestedMaterialsWithinAssignedScope() {
        Map<String, Object> original = Map.of("id", "generation-1", "sourceStyleId", "s1", "styleName", "审核款式",
                "status", "CONFIRMED", "materials", Map.of("modelImages", List.of("https://images/original")),
                "selectedImageUrls", List.of("https://images/approved"), "candidates", List.of("not-materials"));
        List<Map<String, Object>> sources = BpmStyleAssignmentService.canonicalSources(List.of(original));
        assertEquals("s1", sources.get(0).get("id"));
        assertEquals("generation-1", original.get("id"));
        batch.setStylesJson(sources);
        batch.setAssigneesJson(Map.of("s1", 1L));
        Map<String, Object> submitted = result("s1");
        BpmStyleAssignmentService.validateResult(batch, task, submitted, Map.of(), true);
        List<?> styles = (List<?>) submitted.get("styles");
        Map<?, ?> style = (Map<?, ?>) styles.get(0);
        assertEquals(Map.of("modelImages", List.of("https://images/original")), style.get("materials"));
        assertEquals(List.of("https://images/approved"), style.get("upstreamResultImages"));
        assertEquals("s1", style.get("sourceStyleId"));
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateResult(batch, task,
                result("s2"), Map.of(), true));
    }

    @Test
    void nodeInputMappingUsesAggregateInsteadOfLastFinishedTask() {
        BpmTaskServiceImpl tasks = new BpmTaskServiceImpl();
        ReflectionTestUtils.setField(tasks, "styleAssignmentService", service);
        // 没有注入 historyService：已有批次无论是否完成，都不得退回读取最近一人的历史快照。
        Map<String, Object> pending = ReflectionTestUtils.invokeMethod(tasks, "getSourceNodeSnapshot", "p", "model_image_generate");
        assertTrue(pending.isEmpty());
        service.beforeApprove(task, new BpmTaskApproveReqVO().setVariables(
                Map.of("dynamic_output_uuid", result("s1", "s3"))), null, Map.of());
        service.beforeApprove(task("tb", "2"), new BpmTaskApproveReqVO().setVariables(
                Map.of("dynamic_output_uuid", result("s2"))), null, Map.of());
        Map<String, Object> snapshot = ReflectionTestUtils.invokeMethod(tasks, "getSourceNodeSnapshot", "p", "model_image_generate");
        assertEquals(3, ((List<?>) ((Map<?, ?>) snapshot.get("dynamic_output_uuid")).get("styles")).size());
    }

    private Task task(String id, String user) {
        Task value = mock(Task.class);
        when(value.getId()).thenReturn(id);
        when(value.getAssignee()).thenReturn(user);
        when(value.getProcessInstanceId()).thenReturn("p");
        when(value.getProcessDefinitionId()).thenReturn("clothing_new_product:1:definition");
        when(value.getTaskDefinitionKey()).thenReturn("model_image_generate");
        when(value.getFormKey()).thenReturn("102");
        return value;
    }
    static Map<String, Object> source(String id) {
        return Map.of("id", id, "styleName", "款式" + id, "modelImages", List.of("https://images/" + id));
    }
    static Map<String, Object> result(String... sourceIds) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String source : sourceIds) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "local-" + source); row.put("sourceStyleId", source); row.put("sourceType", "UPSTREAM");
            row.put("styleName", "客户端改名"); row.put("status", "SUBMITTED");
            row.put("batches", List.of(Map.of("results", List.of(Map.of("id", "r-" + source, "url", "https://results/" + source)))));
            row.put("finalResultIds", List.of("r-" + source)); row.put("finalImageUrls", List.of("https://forged"));
            rows.add(row);
        }
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "styles", rows));
    }
    private BpmTaskApproveReqVO request(String... ids) {
        return new BpmTaskApproveReqVO().setVariables(new LinkedHashMap<>(Map.of("dynamic_output_uuid", result(ids))));
    }
    @Test
    void unifiedAndByStyleRequireExactlyTheSourceIds() {
        List<Map<String, Object>> sources = List.of(source("s1"), source("s2"));
        assertEquals(Map.of("s1", 3L, "s2", 3L), BpmStyleAssignmentService.resolveAssignees(sources,
                Map.of("mode", "UNIFIED", "unifiedAssigneeId", 3, "assignments", List.of(Map.of("itemId", "s1"), Map.of("itemId", "s2")))));
        assertEquals(Map.of("s1", 3L, "s2", 4L), BpmStyleAssignmentService.resolveAssignees(sources,
                Map.of("mode", "BY_STYLE", "assignments", List.of(Map.of("itemId", "s1", "assigneeId", 3), Map.of("itemId", "s2", "assigneeId", 4)))));
        for (List<?> entries : List.of(List.of(Map.of("itemId", "s1")),
                List.of(Map.of("itemId", "s1"), Map.of("itemId", "s1")),
                List.of(Map.of("itemId", "s1"), Map.of("itemId", "other")))) {
            assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.resolveAssignees(sources,
                    Map.of("mode", "UNIFIED", "unifiedAssigneeId", 3, "assignments", entries)));
        }
    }
    @Test
    void invalidOrMissingHandlerAndDuplicateSourcesAreRejected() {
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.resolveAssignees(List.of(source("s1")),
                Map.of("mode", "BY_STYLE", "assignments", List.of(Map.of("itemId", "s1")))));
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.resolveAssignees(List.of(source("s1"), source("s1")), Map.of()));
    }
    @Test
    void fixedUsersSequentialOrEarlyCompletionAreRejected() {
        UserTask target = new UserTask();
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
        BpmnModelUtils.addCandidateElements(34, null, target);
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
        MultiInstanceLoopCharacteristics loop = new MultiInstanceLoopCharacteristics(); target.setLoopCharacteristics(loop);
        loop.setSequential(true);
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
        loop.setSequential(false); loop.setCompletionCondition("${ nrOfCompletedInstances > 0 }");
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
        loop.setCompletionCondition("${ nrOfCompletedInstances >= nrOfInstances }");
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateTarget(target));
        loop.setCompletionCondition("${ nrOfCompletedInstances/nrOfInstances >= 1 }");
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateTarget(target));
        BpmnModelUtils.addAssignStartUserHandlerType(2, target);
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
        target.getExtensionElements().remove("assignStartUserHandlerType");
        BpmnModelUtils.addAssignStartUserHandlerType(1, target);
        assertDoesNotThrow(() -> BpmStyleAssignmentService.validateTarget(target));
        target.setSkipExpression("${true}");
        assertThrows(ServiceException.class, () -> BpmStyleAssignmentService.validateTarget(target));
    }
    @Test
    void renderOnlyOwnSnapshotWithoutGlobalOrOldResults() {
        Map<String, Object> variables = new HashMap<>(Map.of("otherData", result("s2"), "dynamic_output_uuid", result("s2")));
        Map<String, Object> slots = new HashMap<>(Map.of("source", Map.of("styles", batch.getStylesJson()), "otherSlot", result("s2")));
        // 模拟槽位已被物化为只读来源组件，仍不得残留其他人的完整素材。
        List<String> fields = new ArrayList<>(form.getFields());
        fields.add("{\"type\":\"ClothingStyleImages\",\"field\":\"otherSlot\"}");
        form.setFields(fields);
        variables.put("otherSlot", result("s2"));
        service.scopeForm(task, form, variables, slots);
        assertEquals(Set.of("source"), variables.keySet());
        assertEquals(Set.of("source"), slots.keySet());
        assertTrue(JsonUtils.toJsonString(variables).contains("s1"));
        assertFalse(JsonUtils.toJsonString(variables).contains("s2"));
        assertTrue(form.getFields().get(1).contains("\"assignmentScoped\":true"));
        assertTrue(form.getFields().get(1).contains("\"allowAddStyle\":false"));
        verify(mapper, never()).previousRound(any());
    }

    private BpmStyleAssignmentBatchDO prepareGeneratorRework() {
        BpmStyleAssignmentBatchDO previous = JsonUtils.parseObject(JsonUtils.toJsonString(batch), BpmStyleAssignmentBatchDO.class);
        previous.setStatus("INVALID").setResultsJson(Map.of("ta", result("s1", "s3"), "tb", result("s2")));
        batch.setId(2L).setReworkSourceTaskId("review-1");
        when(mapper.previousRound(batch)).thenReturn(previous);
        return previous;
    }

    @SuppressWarnings("unchecked")
    @Test
    void reworkRestoresOwnParametersBatchesAndSelectionsButRequiresFreshConfirmation() {
        BpmStyleAssignmentBatchDO previous = prepareGeneratorRework();
        Map<String, Object> oldValue = (Map<String, Object>) previous.getResultsJson().get("ta");
        for (Map<String, Object> style : (List<Map<String, Object>>) oldValue.get("styles")) {
            Map<String, Object> config = Map.of("prompt", "保留提示词", "modelKey", "123", "generateCount", 2,
                    "resolution", "2K", "aspectRatio", "3:4", "sourceImages", List.of("https://images/original"),
                    "referenceImages", List.of("https://images/reference"));
            style.put("config", config);
            Map<String, Object> generated = new LinkedHashMap<>(((List<Map<String, Object>>) style.get("batches")).get(0));
            generated.putAll(Map.of("id", "batch-" + style.get("id"), "imageId", 7, "status", "SUCCESS",
                    "requestKey", "old-key", "request", config));
            style.put("batches", List.of(generated, Map.of("id", "upload-" + style.get("id"), "status", "SUCCESS",
                    "results", List.of(Map.of("id", "upload-" + style.get("id"), "url", "https://images/upload",
                            "source", "REFINED_UPLOAD")))));
        }
        String snapshot = JsonUtils.toJsonString(previous);
        Map<String, Object> variables = new HashMap<>(Map.of("dynamic_output_uuid", result("s2")));
        service.scopeForm(task, form, variables, new HashMap<>());
        Map<String, Object> restored = (Map<String, Object>) variables.get("dynamic_output_uuid");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) restored.get("styles");
        assertEquals(List.of("s1", "s3"), rows.stream().map(row -> row.get("sourceStyleId")).toList());
        for (int i = 0; i < rows.size(); i++) {
            var old = ((List<Map<String, Object>>) oldValue.get("styles")).get(i);
            assertEquals("READY", rows.get(i).get("status"));
            assertEquals(old.get("config"), rows.get(i).get("config"));
            assertEquals(JsonUtils.toJsonString(old.get("batches")), JsonUtils.toJsonString(rows.get(i).get("batches")));
            assertEquals(old.get("finalResultIds"), rows.get(i).get("finalResultIds"));
            assertEquals("款式" + rows.get(i).get("sourceStyleId"), rows.get(i).get("styleName"));
        }
        assertTrue(form.getFields().get(1).contains("\"reworkSourceTaskId\":\"review-1\""));
        assertTrue(batch.getResultsJson().isEmpty());
        assertTrue(service.aggregate("p", "model_image_generate").isEmpty());
        assertThrows(ServiceException.class, () -> service.beforeApprove(task,
                new BpmTaskApproveReqVO().setVariables(Map.of("dynamic_output_uuid", restored)), null, Map.of()));
        assertTrue(batch.getResultsJson().isEmpty());
        rows.forEach(row -> row.put("status", "SUBMITTED"));
        service.beforeApprove(task, new BpmTaskApproveReqVO().setVariables(Map.of("dynamic_output_uuid", restored)), null, Map.of());
        assertEquals(Set.of("ta"), batch.getResultsJson().keySet());
        assertEquals("ACTIVE", batch.getStatus());
        ((Map<String, Object>) rows.get(0).get("config")).put("prompt", "返工修改");
        assertEquals(snapshot, JsonUtils.toJsonString(previous));
    }

    @SuppressWarnings("unchecked")
    @Test
    void reworkDoesNotRestoreRemovedNewlyAssignedOrForeignStyles() {
        BpmStyleAssignmentBatchDO previous = prepareGeneratorRework();
        batch.setAssigneesJson(Map.of("s1", 2L, "s2", 1L, "s3", 1L));
        // 即使上一轮本人提交中混入其他人的款式，也必须同时校验两轮归属。
        previous.setResultsJson(Map.of("ta", result("s1", "s2", "s3", "deleted")));
        Map<String, Object> variables = new HashMap<>();
        service.scopeForm(task, form, variables, new HashMap<>());
        var rows = (List<Map<String, Object>>) ((Map<?, ?>) variables.get("dynamic_output_uuid")).get("styles");
        assertEquals(List.of("s3"), rows.stream().map(row -> row.get("sourceStyleId")).toList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing", "version", "field", "active", "user", "results"})
    void incompatibleOrMissingPreviousRoundNeverFallsBackToGlobalResults(String mismatch) {
        BpmStyleAssignmentBatchDO previous = prepareGeneratorRework();
        switch (mismatch) {
            case "missing" -> when(mapper.previousRound(batch)).thenReturn(null);
            case "version" -> previous.setTargetFormVersionId(999L);
            case "field" -> previous.setResultField("other");
            case "active" -> previous.setStatus("ACTIVE");
            case "user" -> previous.setTaskIdsJson(Map.of("2", "tb"));
            case "results" -> previous.setResultsJson(Map.of());
        }
        Map<String, Object> variables = new HashMap<>(Map.of("dynamic_output_uuid", result("s2")));
        service.scopeForm(task, form, variables, new HashMap<>());
        assertFalse(variables.containsKey("dynamic_output_uuid"));
        assertTrue(batch.getResultsJson().isEmpty());
    }
    private BpmStyleAssignmentBatchDO prepareRetouchRework() {
        var previous = prepareGeneratorRework();
        form.setFields(List.of("{\"type\":\"FormInputSlot\",\"field\":\"source\"}",
                "{\"type\":\"ClothingRetouchSubmission\",\"field\":\"dynamic_output_uuid\",\"props\":{\"styleSourceField\":\"source\"}}"));
        previous.setResultsJson(Map.of("ta", retouchResult("s1", "s3"), "tb", retouchResult("s2")));
        return previous;
    }

    private static Map<String, Object> retouchResult(String... ids) {
        List<Map<String, Object>> items = Arrays.stream(ids).map(id -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("styleId", id);
            item.put("styleName", "old-" + id);
            item.put("retouchedImages", List.of("https://files.test/" + id + "-1.png",
                    "https://files.test/" + id + "-2.png"));
            return item;
        }).toList();
        return Map.of("schemaVersion", 1, "items", items);
    }

    @SuppressWarnings("unchecked")
    @Test
    void retouchReworkRestoresOwnUploadsWithoutChangingHistoryOrRecordingFreshResults() {
        var previous = prepareRetouchRework();
        var source = new LinkedHashMap<>(source("s1"));
        source.put("mainStyleNo", "MAIN-1");
        batch.setStylesJson(List.of(source, source("s2"), source("s3")));
        String snapshot = JsonUtils.toJsonString(previous);
        Map<String, Object> variables = new HashMap<>(Map.of("dynamic_output_uuid", retouchResult("s2")));
        service.scopeForm(task, form, variables, new HashMap<>());
        var items = (List<Map<String, Object>>) ((Map<?, ?>) variables.get("dynamic_output_uuid")).get("items");
        assertEquals(List.of("s1", "s3"), items.stream().map(row -> row.get("styleId")).toList());
        assertEquals("款式s1", items.get(0).get("styleName"));
        assertEquals("MAIN-1", items.get(0).get("mainStyleNo"));
        assertEquals(List.of("https://files.test/s1-1.png", "https://files.test/s1-2.png"),
                items.get(0).get("retouchedImages"));
        ((List<String>) items.get(0).get("retouchedImages")).clear();
        assertEquals(snapshot, JsonUtils.toJsonString(previous));
        assertTrue(batch.getResultsJson().isEmpty());
        assertTrue(service.aggregate("p", "model_image_generate").isEmpty());
    }

    @SuppressWarnings("unchecked")
    @Test
    void retouchReworkDoesNotRestoreRemovedNewlyAssignedOrForeignUploads() {
        var previous = prepareRetouchRework();
        batch.setAssigneesJson(Map.of("s1", 2L, "s2", 1L, "s3", 1L));
        previous.setResultsJson(Map.of("ta", retouchResult("s1", "s2", "s3", "deleted")));
        Map<String, Object> variables = new HashMap<>();
        service.scopeForm(task, form, variables, new HashMap<>());
        var items = (List<Map<String, Object>>) ((Map<?, ?>) variables.get("dynamic_output_uuid")).get("items");
        assertEquals(List.of("s3"), items.stream().map(row -> row.get("styleId")).toList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing", "version", "field", "active", "user", "results", "first"})
    void retouchWithoutCompatibleReworkHistoryNeverUsesGlobalUploads(String mismatch) {
        var previous = prepareRetouchRework();
        switch (mismatch) {
            case "missing" -> when(mapper.previousRound(batch)).thenReturn(null);
            case "version" -> previous.setTargetFormVersionId(999L);
            case "field" -> previous.setResultField("other");
            case "active" -> previous.setStatus("ACTIVE");
            case "user" -> previous.setTaskIdsJson(Map.of("2", "tb"));
            case "results" -> previous.setResultsJson(Map.of());
            case "first" -> batch.setReworkSourceTaskId(null);
        }
        Map<String, Object> variables = new HashMap<>(Map.of("dynamic_output_uuid", retouchResult("s2")));
        service.scopeForm(task, form, variables, new HashMap<>());
        assertFalse(variables.containsKey("dynamic_output_uuid"));
        assertTrue(batch.getResultsJson().isEmpty());
    }

    @Test
    void rejectForgedMissingDuplicateAndManualStyles() {
        for (String[] ids : List.of(new String[]{"s1", "s2", "s3"}, new String[]{"s1"}, new String[]{"s1", "s1", "s3"})) {
            assertThrows(ServiceException.class, () -> service.beforeApprove(task, request(ids), null, Map.of()));
        }
        Map<String, Object> value = result("s1", "s3");
        ((List<Map<String, Object>>) value.get("styles")).get(0).put("sourceType", "MANUAL");
        assertThrows(ServiceException.class, () -> service.beforeApprove(task,
                new BpmTaskApproveReqVO().setVariables(Map.of("dynamic_output_uuid", value)), null, Map.of()));
        assertTrue(batch.getResultsJson().isEmpty());
    }
    @Test
    void validatesActualResultsNotClientValidationMarkers() {
        Map<String, Object> value = result("s1", "s3");
        ((List<Map<String, Object>>) value.get("styles")).get(0).put("finalResultIds", List.of("nonexistent"));
        value.put("_finalImageMin", 0);
        assertThrows(ServiceException.class, () -> service.beforeApprove(task,
                new BpmTaskApproveReqVO().setVariables(Map.of("dynamic_output_uuid", value)), null, Map.of()));
    }
    @Test
    void storesIndependentlyAndAggregatesOnlyAfterEveryHandlerSubmitted() {
        BpmTaskApproveReqVO first = request("s1", "s3");
        first.getVariables().put("PROCESS_APPROVE_USER_SELECT_ASSIGNEES", Map.of("malicious", List.of(9)));
        service.beforeApprove(task, first, null, Map.of());
        assertEquals("ACTIVE", batch.getStatus());
        assertEquals(Map.of(), service.aggregate("p", "model_image_generate"));
        assertEquals(Set.of("dynamic_output_uuid"), first.getVariables().keySet());
        Map<String, Object> globals = new HashMap<>(first.getVariables()); service.scopeProcessVariables(task, globals);
        assertFalse(globals.containsKey("dynamic_output_uuid"));
        service.beforeApprove(task("tb", "2"), request("s2"), null, Map.of());
        assertEquals("COMPLETED", batch.getStatus());
        String merged = JsonUtils.toJsonString(service.aggregate("p", "model_image_generate"));
        assertTrue(merged.contains("s1") && merged.contains("s2") && merged.contains("s3"));
        assertFalse(merged.contains("https://forged"));
        assertFalse(merged.contains("客户端改名"));
        assertEquals(2, batch.getResultsJson().size());
        verify(mapper, atLeast(2)).latest("p", "model_image_generate", true);
    }
    @Test
    void duplicateSubmissionAndStaleTaskCannotOverwrite() {
        service.beforeApprove(task, request("s1", "s3"), null, Map.of());
        assertThrows(ServiceException.class, () -> service.beforeApprove(task, request("s1", "s3"), null, Map.of()));
        assertThrows(ServiceException.class, () -> service.beforeApprove(task("old", "1"), request("s1", "s3"), null, Map.of()));
        assertEquals(1, batch.getResultsJson().size());
    }
    @Test
    void actionInputCannotInjectOtherPeoplesStylesOrOverrideSourceSlot() {
        Map<String, Object> input = service.scopeAction(task, form, Map.of("source", result("s2"), "stray", result("s2")));
        assertFalse(JsonUtils.toJsonString(input).contains("s2"));
        assertThrows(ServiceException.class, () -> service.scopeAction(task, form, Map.of("dynamic_output_uuid", result("s2"))));
    }
    @Test
    void returnInvalidatesWholeBatchAndPreventsReassignment() {
        assertThrows(ServiceException.class, () -> service.checkReassignment(task));
        assertThrows(ServiceException.class, () -> service.beforeReturn(task, "styling_output"));
        assertThrows(ServiceException.class, () -> service.beforeReturn(task, "model_image_generate"));
        service.beforeReturn(task, "image_dispatch");
        assertEquals("INVALID", batch.getStatus());
        assertThrows(ServiceException.class, () -> service.beforeApprove(task, request("s1", "s3"), null, Map.of()));
        assertEquals(Map.of(), service.aggregate("p", "model_image_generate"));
    }
    @Test
    void historyAndProcessDetailsAreMaskedAndUnknownViewersGetNoImages() {
        Map<String, Object> data = Map.of("upstream", Map.of("styles", batch.getStylesJson()), "generation", result("s1", "s2"),
                "actionImages", List.of("https://images/s2"), "styleNo", "123");
        String visible = JsonUtils.toJsonString(BpmStyleAssignmentService.maskVariables(data, service.viewerStyleIds("p", 1L)));
        assertFalse(visible.contains("s2")); assertTrue(visible.contains("s1"));
        String unknown = JsonUtils.toJsonString(BpmStyleAssignmentService.maskVariables(data, service.viewerStyleIds("p", 999L)));
        assertFalse(unknown.contains("https://"));
        assertTrue(unknown.contains("123"));
    }
    @Test
    void dynamicBatchDoesNotScopeOrAggregateAnotherNode() {
        batch.setTargetNodeKey("Activity_new_generate");
        when(mapper.latest(eq("p"), eq("model_image_generate"), anyBoolean())).thenReturn(null);
        when(mapper.latest(eq("p"), eq("Activity_new_generate"), anyBoolean())).thenReturn(batch);
        when(task.getTaskDefinitionKey()).thenReturn("Activity_new_generate");
        assertTrue(service.isScoped(task));
        assertFalse(service.isScoped(task("unrelated", "1")));
        assertNull(service.aggregate("p", "model_image_generate"));
        service.beforeApprove(task, request("s1", "s3"), null, Map.of());
        Task second = task("tb", "2");
        when(second.getTaskDefinitionKey()).thenReturn("Activity_new_generate");
        service.beforeApprove(second, request("s2"), null, Map.of());
        assertEquals(3, ((List<?>) ((Map<?, ?>) service.aggregate("p", "Activity_new_generate")
                .get("dynamic_output_uuid")).get("styles")).size());
    }

    @Test
    void downloadScopeUsesOnlyBatchUpstreamOfItsReviewAndNeverFallsBackToInvalidOldRound() {
        BpmStyleAssignmentBatchDO unrelated = new BpmStyleAssignmentBatchDO().setTargetNodeKey("other_generate")
                .setStatus("ACTIVE").setAssigneesJson(Map.of("secret", 1L));
        when(mapper.latestPerNode("p", false)).thenReturn(List.of(unrelated, batch));
        assertEquals(Set.of("s1", "s3"), service.assignedStyleIds("p", 1L, Set.of("model_image_generate", "review")));
        assertEquals(Set.of(), service.assignedStyleIds("p", 1L, Set.of("unknown")));
        batch.setStatus("INVALID");
        assertEquals(Set.of(), service.assignedStyleIds("p", 1L, Set.of("model_image_generate")));
    }

    @Test
    void unrelatedAssignmentFormKeepsOriginalApprovalBehavior() {
        when(task.getTaskDefinitionKey()).thenReturn("retouch_dispatch_custom");
        when(task.getFormKey()).thenReturn("103");
        BpmFormVersionDO assignmentForm = new BpmFormVersionDO().setId(103L).setFields(List.of(
                "{\"type\":\"ClothingTaskAssignment\",\"field\":\"assignment\"}"));
        when(formService.getFormVersion(103L)).thenReturn(assignmentForm);
        org.flowable.engine.RuntimeService runtime = mock(org.flowable.engine.RuntimeService.class);
        when(runtime.getVariables("p")).thenReturn(Map.of());
        ReflectionTestUtils.setField(service, "runtimeService", runtime);
        org.flowable.bpmn.model.BpmnModel model = new org.flowable.bpmn.model.BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process();
        process.setId("clothing_new_product"); model.addProcess(process);
        UserTask dispatch = new UserTask(); dispatch.setId("retouch_dispatch_custom"); dispatch.setFormKey("103"); process.addFlowElement(dispatch);
        var loop = new MultiInstanceLoopCharacteristics(); loop.setCompletionCondition("${nrOfCompletedInstances>0}");
        dispatch.setLoopCharacteristics(loop);
        UserTask next = new UserTask(); next.setId("retouch_custom"); next.setFormKey("104"); process.addFlowElement(next);
        org.flowable.bpmn.model.SequenceFlow flow = new org.flowable.bpmn.model.SequenceFlow(dispatch.getId(), next.getId());
        flow.setId("link"); flow.setTargetFlowElement(next); flow.setSourceFlowElement(dispatch);
        dispatch.getOutgoingFlows().add(flow); next.getIncomingFlows().add(flow); process.addFlowElement(flow);
        when(formService.getFormVersion(104L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingRetouchSubmit\",\"field\":\"result\"}")));
        BpmTaskApproveReqVO request = new BpmTaskApproveReqVO().setVariables(new HashMap<>(Map.of("assignment", Map.of())));
        service.beforeApprove(task, request, model, Map.of());
        verify(mapper, never()).insert(any(BpmStyleAssignmentBatchDO.class));
        assertNull(request.getNextAssignees());
        assertEquals(Set.of("assignment"), request.getVariables().keySet());
        assertNull(service.getOrSignDispatchSource(task, dispatch.getId(), model));
        // 未接管的历史表单也不因新发布检查被限制审批方式。
        loop.setCompletionCondition("${nrOfCompletedInstances/nrOfInstances>=0.5}");
        var definition = mock(org.flowable.engine.repository.Model.class);
        when(definition.getKey()).thenReturn("clothing_new_product");
        assertDoesNotThrow(() -> service.validate(1L, definition, model));
    }

}
