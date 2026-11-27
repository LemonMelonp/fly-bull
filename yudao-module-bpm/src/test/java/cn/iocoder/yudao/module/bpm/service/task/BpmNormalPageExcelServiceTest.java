package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import org.flowable.bpmn.model.*;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE;
import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** 真实历史任务验证 Excel 来源、最新审核轮次、冻结版本以及旧模型隔离。 */
class BpmNormalPageExcelServiceTest {
    static ProcessEngine engine;
    BpmNormalPageExcelService service;
    BpmApprovedStyleOutputService approvals;
    BpmStyleAssignmentBatchMapper mapper;
    BpmnModel model;
    String deployment, instance;
    final BpmNormalPageExcelService.Config config = new BpmNormalPageExcelService.Config(
            "copy", 140L, "excel", "review", "review_excel", "dispatch", "make", "page_review", "source");
    static final String URL = "https://files.test/copy.xlsx";

    @BeforeAll static void start() {
        var cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setJdbcUrl("jdbc:h2:mem:normal_excel_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        cfg.setAsyncExecutorActivate(false);
        engine = cfg.buildProcessEngine();
    }
    @AfterAll static void close() { if (engine != null) engine.close(); }
    @AfterEach void cleanup() { engine.getRepositoryService().deleteDeployment(deployment, true); }
    @BeforeEach void setup() {
        deployment = engine.getRepositoryService().createDeployment().addString("test.bpmn20.xml", """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:flowable="http://flowable.org/bpmn" targetNamespace="tests">
              <process id="clothing_new_product" isExecutable="true">
                <startEvent id="start"/><sequenceFlow id="f1" sourceRef="start" targetRef="copy"/>
                <userTask id="copy" flowable:formKey="140"/><sequenceFlow id="f2" sourceRef="copy" targetRef="review"/>
                <userTask id="review" flowable:formKey="141"/><sequenceFlow id="f3" sourceRef="review" targetRef="dispatch"/>
                <userTask id="dispatch"/><sequenceFlow id="f4" sourceRef="dispatch" targetRef="make"/>
                <userTask id="make"/><sequenceFlow id="f5" sourceRef="make" targetRef="page_review"/>
                <userTask id="page_review"/><sequenceFlow id="f6" sourceRef="page_review" targetRef="end"/><endEvent id="end"/>
              </process>
            </definitions>
            """).deploy().getId();
        instance = engine.getRuntimeService().startProcessInstanceByKey("clothing_new_product", Map.of("visualLevel", "NORMAL")).getId();
        model = engine.getRepositoryService().getBpmnModel(task().getProcessDefinitionId());
        for (String key : List.of("dispatch", "make", "page_review")) {
            var attr = new ExtensionAttribute(BpmNormalPageExcelService.ATTRIBUTE, JsonUtils.toJsonString(config));
            attr.setNamespace(NAMESPACE); attr.setNamespacePrefix("flowable");
            model.getMainProcess().getFlowElement(key).addAttribute(attr);
        }
        approvals = new BpmApprovedStyleOutputService();
        ReflectionTestUtils.setField(approvals, "taskService", engine.getTaskService());
        ReflectionTestUtils.setField(approvals, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(approvals, "runtimeService", engine.getRuntimeService());
        mapper = mock(BpmStyleAssignmentBatchMapper.class);
        service = new BpmNormalPageExcelService();
        ReflectionTestUtils.setField(service, "runtimeService", engine.getRuntimeService());
        ReflectionTestUtils.setField(service, "approvedOutputService", approvals);
        ReflectionTestUtils.setField(service, "batchMapper", mapper);
        ReflectionTestUtils.setField(service, "businessStyleProviders", List.of((BpmBusinessStyleProvider) id -> Set.of("123", "ABC123")));
    }
    Task task() { return engine.getTaskService().createTaskQuery().processInstanceId(instance).singleResult(); }
    void complete(Map<String, Object> values) {
        Task task = task();
        engine.getTaskService().setVariablesLocal(task.getId(), values);
        engine.getTaskService().setVariableLocal(task.getId(), TASK_VARIABLE_STATUS, BpmTaskStatusEnum.APPROVE.getStatus());
        engine.getTaskService().complete(task.getId());
    }
    void approvedCopy() { complete(Map.of("excel", URL)); complete(Map.of()); }

    @Test void normalDispatchNeedsOnlyApprovedExcelAndBusinessStyles() {
        approvedCopy();
        assertTrue(service.replaces(task(), model, "source"));
        var source = service.dispatchSource(task(), model);
        List<?> rows = (List<?>) source.get("styles");
        assertEquals(2, rows.size());
        assertEquals("excel-page:123", ((Map<?, ?>) rows.get(0)).get("id"));
        assertFalse(((Map<?, ?>) rows.get(0)).containsKey("retouchedImages"));
    }
    @Test void highGradeAndOldModelKeepImageBinding() {
        approvedCopy();
        for (String grade : List.of("S", "SA")) {
            engine.getRuntimeService().setVariable(instance, "visualLevel", grade);
            assertFalse(service.replaces(task(), model, "source"));
        }
        engine.getRuntimeService().setVariable(instance, "visualLevel", "NORMAL");
        model.getMainProcess().getFlowElement("dispatch").getAttributes().clear();
        assertFalse(service.enabled(task(), model));
    }
    @Test void taskInputResolverReplacesOnlyNormalPageMaterialSlot() {
        approvedCopy();
        var tasks = new BpmTaskServiceImpl();
        var models = mock(cn.iocoder.yudao.module.bpm.service.definition.BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(anyString())).thenReturn(model);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        ReflectionTestUtils.setField(tasks, "normalPageExcelService", service);
        var imageApproval = mock(BpmApprovedStyleOutputService.class);
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", imageApproval);
        var binding = new cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding()
                .setTargetField("source").setSourceNodeKey("unfinished_retouch")
                .setSourceField("__bpm_approved_styles_output");
        Map<String, Object> slots = ReflectionTestUtils.invokeMethod(tasks, "resolveInputSlotValues", task(), List.of(binding));
        assertEquals(2, ((List<?>) ((Map<?, ?>) slots.get("source")).get("styles")).size());
        verifyNoInteractions(imageApproval);
        assertFalse(service.replaces(task(), model, "another_slot"));
        Map<String, Object> clean = ReflectionTestUtils.invokeMethod(tasks, "removeInputSlotVariables", task(),
                Map.of(BpmNormalPageExcelService.FIELD, "forged", "result", "keep"));
        assertEquals(Map.of("result", "keep"), clean);
    }
    @Test void requiresApprovedReviewAndIgnoresForgedGlobalFile() {
        complete(Map.of("excel", URL));
        engine.getRuntimeService().setVariable(instance, "excel", "https://files.test/forged.xlsx");
        assertThrows(ServiceException.class, () -> service.approvedExcel(task(), model, config));
        complete(Map.of());
        assertEquals(List.of(URL), service.currentExcel(task(), model).get("files"));
    }

    @Test void normalApprovalCapturesMaterialsBeforeBatchCompletionButSavesNormalizedResults() {
        approvedCopy();
        Task dispatch = task();
        var tasks = spy(new BpmTaskServiceImpl());
        doReturn(dispatch).when(tasks).validateTask(1L, dispatch.getId());
        var instances = mock(BpmProcessInstanceService.class);
        when(instances.getProcessInstance(instance)).thenReturn(mock(org.flowable.engine.runtime.ProcessInstance.class));
        var models = mock(cn.iocoder.yudao.module.bpm.service.definition.BpmModelService.class);
        when(models.getBpmnModelByDefinitionId(anyString())).thenReturn(model);
        var assignments = mock(BpmStyleAssignmentService.class);
        var reviews = mock(BpmAiImageReviewService.class);
        var formUsers = mock(BpmFormUserAssignmentService.class);
        var outputs = mock(BpmApprovedStyleOutputService.class);
        ReflectionTestUtils.setField(tasks, "aiImageReviewService", reviews);
        ReflectionTestUtils.setField(tasks, "formUserAssignmentService", formUsers);
        ReflectionTestUtils.setField(tasks, "approvedStyleOutputService", outputs);
        ReflectionTestUtils.setField(tasks, "processInstanceService", instances);
        ReflectionTestUtils.setField(tasks, "modelService", models);
        ReflectionTestUtils.setField(tasks, "styleAssignmentService", assignments);
        ReflectionTestUtils.setField(tasks, "normalPageExcelService", service);
        ReflectionTestUtils.setField(tasks, "taskService", engine.getTaskService());
        var visible = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO()
                .setFormFields(List.of("{\"type\":\"UploadFile\",\"field\":\"__bpm_page_excel\",\"props\":{\"disabled\":true}}",
                        "{\"type\":\"ClothingRetouchSubmission\",\"field\":\"result\"}"))
                .setFormVariables(Map.of(BpmNormalPageExcelService.FIELD, List.of(URL)))
                .setInputSlotValues(Map.of(BpmNormalPageExcelService.FIELD, List.of(URL)));
        doReturn(visible).when(tasks).getTodoTask(1L, dispatch.getId(), instance);
        Map<String, Object> canonical = Map.of("items", List.of(Map.of("styleId", "123", "styleName", "123")));
        doAnswer(call -> {
            var req = (cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO) call.getArgument(1);
            req.getVariables().put("result", canonical);
            return null;
        }).when(assignments).beforeApprove(any(), any(), any(), anyMap());
        when(formUsers.prepareVariables(any(), any(), any(), any(), anyMap())).thenAnswer(call -> call.getArgument(4));
        // 在规范化、快照保存后中断后续审批；真实服务在同一事务内执行。
        doThrow(new IllegalStateException("stop after snapshot")).when(outputs).hasOutput(any(), any());
        var request = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO()
                .setId(dispatch.getId()).setVariables(new HashMap<>(Map.of(BpmNormalPageExcelService.FIELD, "forged",
                        "result", Map.of("styleName", "forged"))));
        assertThrows(IllegalStateException.class, () -> tasks.approveTask(1L, request));
        var order = inOrder(tasks, assignments);
        order.verify(tasks).getTodoTask(1L, dispatch.getId(), instance);
        order.verify(assignments).beforeApprove(any(), any(), any(), anyMap());
        String frozen = (String) engine.getTaskService().getVariableLocal(dispatch.getId(),
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_FORM_HISTORY);
        assertNotNull(frozen);
        Map<?, ?> snapshot = JsonUtils.parseObject(frozen, Map.class);
        assertEquals(List.of(URL), ((Map<?, ?>) snapshot.get("slots")).get(BpmNormalPageExcelService.FIELD));
        assertFalse(frozen.contains("forged"));
        assertEquals(canonical, ((Map<?, ?>) snapshot.get("variables")).get("result"));
        complete(Map.of());
        var history = engine.getHistoryService().createHistoricTaskInstanceQuery().taskId(dispatch.getId())
                .includeTaskLocalVariables().singleResult();
        var response = new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO();
        tasks.populateHistoricTaskForm(history, response, List.of(history));
        assertEquals(List.of(URL), response.getInputSlotValues().get(BpmNormalPageExcelService.FIELD));
        assertEquals(visible.getFormFields(), response.getFormFields());
    }
    @Test void missingExcelCannotBeReplacedByGlobalVariable() {
        complete(Map.of()); complete(Map.of());
        engine.getRuntimeService().setVariable(instance, "excel", URL);
        assertThrows(ServiceException.class, () -> service.dispatchSource(task(), model));
    }
    @Test void returnedCopyInvalidatesPreviousApprovalEvenBeforeNextReviewStarts() {
        approvedCopy();
        Task dispatch = task();
        approvals.invalidateFrom(instance, "copy", model);
        assertThrows(ServiceException.class, () -> service.dispatchSource(dispatch, model));
    }
    @Test void newCopyCannotReuseOldReview() {
        approvedCopy();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveExecutionToActivityId(task().getExecutionId(), "copy").changeState();
        complete(Map.of("excel", "https://files.test/new.xlsx"));
        assertThrows(ServiceException.class, () -> service.approvedExcel(task(), model, config));
    }
    @Test void makeDisplaysFrozenExcelReadOnlyAndRejectsDifferentBatch() {
        approvedCopy();
        Map<String, Object> snapshot = service.currentExcel(task(), model);
        complete(Map.of());
        var batch = new BpmStyleAssignmentBatchDO().setStatus("ACTIVE")
                .setStylesJson(List.of(new LinkedHashMap<>(Map.of("pageExcelSnapshot", snapshot))));
        when(mapper.latest(eq(instance), eq("make"), eq(false))).thenReturn(batch);
        var form = new BpmFormVersionDO().setFields(List.of("{\"type\":\"ClothingRetouchSubmission\",\"field\":\"result\"}"));
        Map<String, Object> variables = new HashMap<>(), slots = new HashMap<>();
        service.decorate(task(), model, form, variables, slots);
        assertEquals(List.of(URL), slots.get(BpmNormalPageExcelService.FIELD));
        Map<?, ?> download = JsonUtils.parseObject(form.getFields().get(0), Map.class);
        assertEquals(true, ((Map<?, ?>) download.get("props")).get("disabled"));
        assertEquals(2, form.getFields().size());
        batch.getStylesJson().get(0).put("pageExcelSnapshot", Map.of("files", List.of(URL)));
        assertThrows(ServiceException.class, () -> service.currentExcel(task(), model));
    }
    @Test void rejectsNonExcelOrExecutableUrls() {
        assertThrows(ServiceException.class, () -> BpmNormalPageExcelService.fileUrls("javascript:alert(1)"));
        assertThrows(ServiceException.class, () -> BpmNormalPageExcelService.fileUrls("https://files.test/file.png"));
        assertEquals(List.of(URL + "?token=1"), BpmNormalPageExcelService.fileUrls(List.of(URL + "?token=1")));
    }
}
