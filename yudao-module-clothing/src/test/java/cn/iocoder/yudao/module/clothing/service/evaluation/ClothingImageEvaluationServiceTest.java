package cn.iocoder.yudao.module.clothing.service.evaluation;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.clothing.controller.admin.evaluation.ClothingImageEvaluationController.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.evaluation.ClothingImageEvaluationMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingWorkflowTransferGuard;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.*;
import org.flowable.task.api.*;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingImageEvaluationServiceTest {
    @InjectMocks ClothingImageEvaluationService service;
    @Mock ClothingImageEvaluationMapper mapper;
    @Mock ClothingTaskMapper businessMapper;
    @Mock ClothingTaskService businessService;
    @Mock ClothingWorkflowTransferGuard workflowGuard;
    @Mock cn.iocoder.yudao.module.clothing.service.nodepage.ClothingTaskClaimService claimService;
    @Mock BpmTaskService bpmTaskService;
    @Mock cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService styleAssignmentService;
    @Mock BpmFormService formService;
    @Mock TaskService taskService;
    @Mock HistoryService historyService;
    @Mock RepositoryService repositoryService;
    @Mock AdminUserApi userApi;
    @Mock cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper imageMapper;
    @Mock cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper generationMapper;
    @Mock cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper fileMapper;
    @Mock cn.iocoder.yudao.module.system.api.permission.PermissionApi permissionApi;
    @Mock cn.iocoder.yudao.module.clothing.dal.mysql.resource.ClothingReferenceMapper referenceMapper;
    AutoCloseable mocks;
    Task task;
    BpmTaskRespVO visible;
    List<ClothingImageEvaluationDO> saved;
    Map<String, Object> sourceStyle;
    Map<String, Object> ruleProps;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this); TenantContextHolder.setTenantId(1L);
        task = mock(Task.class);
        when(task.getId()).thenReturn("review-1"); when(task.getAssignee()).thenReturn("7");
        when(task.getFormKey()).thenReturn("12"); when(task.getTaskDefinitionKey()).thenReturn("review");
        when(task.getProcessInstanceId()).thenReturn("p"); when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:2:def");
        var query = mock(TaskQuery.class, RETURNS_SELF);
        when(taskService.createTaskQuery()).thenReturn(query); when(query.singleResult()).thenReturn(task);
        when(workflowGuard.evaluationTask(7L, "review-1")).thenReturn(task);
        when(businessMapper.selectOne(any(com.baomidou.mybatisplus.core.toolkit.support.SFunction.class), any()))
                .thenReturn(new ClothingTaskDO().setId(9L).setProcessInstanceId("p").setStyleNo(" MAIN-001 "));
        BpmnModel model = new BpmnModel();
        org.flowable.bpmn.model.Process process = new org.flowable.bpmn.model.Process();
        UserTask node = new UserTask(); node.setId("review"); process.addFlowElement(node); model.addProcess(process);
        when(repositoryService.getBpmnModel(anyString())).thenReturn(model);
        ruleProps = new HashMap<>(Map.of("resultSourceField", "source", "candidateScope", "FINAL"));
        when(formService.getFormVersion(12L)).thenAnswer(call -> new BpmFormVersionDO().setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "ClothingAiImageReview", "field", "reviewField", "props", ruleProps)))));
        sourceStyle = new HashMap<>(Map.of("id", "s1", "status", "SUBMITTED", "finalResultIds", List.of("r1"), "batches", List.of(
                Map.of("id", "batch-1", "results", List.of(Map.of("id", "r1", "url", "https://test/image.png"), Map.of("id", "r2", "url", "https://test/other.png"))))));
        visible = new BpmTaskRespVO().setInputSlotValues(Map.of("source", Map.of("styles", List.of(sourceStyle)))).setFormVariables(Map.of());
        when(bpmTaskService.getTodoTask(7L, "review-1", "p")).thenReturn(visible);
        saved = new ArrayList<>();
        when(mapper.forMainImageLabels(anyString(), anyCollection())).thenAnswer(call -> List.copyOf(saved));
        when(mapper.forTask(anyString(), anyLong())).thenAnswer(call -> saved.stream().filter(row -> row.getTaskId().equals(call.getArgument(0)) && row.getUserId().equals(call.getArgument(1))).toList());
        when(mapper.forTaskForUpdate(anyString(), anyLong())).thenAnswer(call -> saved.stream().filter(row -> row.getTaskId().equals(call.getArgument(0)) && row.getUserId().equals(call.getArgument(1))).toList());
        when(mapper.insert(any(ClothingImageEvaluationDO.class))).thenAnswer(call -> {
            ClothingImageEvaluationDO row = call.getArgument(0); row.setId((long) saved.size() + 1); saved.add(row); return 1;
        });
    }
    @AfterEach void cleanup() throws Exception { TenantContextHolder.clear(); mocks.close(); }
    private Save request() {
        Image image = new Image().setStyleId("s1").setSourceStyleId("upstream").setResultId("r1").setUrl("https://test/image.png").setBatchId("batch-1").setBatchNo(1);
        return new Save().setTaskId("review-1").setField("reviewField").setImage(image).setRating(4).setCommentText("领口需要调整").setVersion(0);
    }
        @Test void downloadUsesCompleteReviewLabelsAndExcludesLaterRounds() {
        var cutoff = java.time.LocalDateTime.of(2026, 11, 6, 12, 0);
        var first = new ClothingImageEvaluationDO().setId(1L).setTaskId("review").setField("images")
            .setUserId(7L).setStatus("SUBMITTED").setStage("REVIEW").setMainImageNo(1)
            .setSubmittedAt(cutoff.minusMinutes(1));
        var second = new ClothingImageEvaluationDO().setId(2L).setTaskId("review").setField("images")
            .setUserId(7L).setStatus("SUBMITTED").setStage("REVIEW").setMainImageNo(1)
            .setSubmittedAt(cutoff.minusMinutes(1));
        var future = new ClothingImageEvaluationDO().setId(3L).setTaskId("later").setField("images")
            .setUserId(7L).setStatus("SUBMITTED").setStage("REVIEW").setMainImageNo(2)
            .setSubmittedAt(cutoff.plusMinutes(1));
        saved.addAll(List.of(first, second));
        when(mapper.forRetouchSourceImages(eq("p"), anySet(), anySet())).thenReturn(List.of(future, second));
        var rows = service.downloadEvaluations("p", Set.of("s2"), Set.of("url"), cutoff);
        assertEquals(List.of(second), rows);
        assertEquals("主图1-2", rows.get(0).getMainImageLabel());
        assertTrue(service.downloadEvaluations("p", Set.of("s2"), Set.of("url"), null).isEmpty());
        }
    private Map<String, Object> submitted(int version) {
        return Map.of("reviewField", Map.of("styles", List.of(Map.of("id", "s1", "candidates", List.of(Map.of("id", "r1", "url", "https://test/image.png")), "evaluationVersions", Map.of("r1", version)))));
    }
    @Test void scoreAndCommentSavedIndependentlyFromSelection() {
        var row = service.save(7L, request());
        assertEquals(4, row.getRating()); assertEquals("领口需要调整", row.getCommentText());
        assertEquals("REVIEW", row.getStage()); assertEquals("DRAFT", row.getStatus()); assertEquals(1, row.getVersion());
        verify(taskService, never()).complete(anyString());
        verify(workflowGuard).evaluationTask(7L, "review-1");
    }
    @Test void clearingRatingPreservesCommentAndIncrementsVersion() {
        service.save(7L, request());
        var row = service.save(7L, request().setVersion(1).setRating(null));
        assertNull(row.getRating()); assertEquals("领口需要调整", row.getCommentText()); assertEquals(2, row.getVersion());
    }
    @Test void mainImageNumberSavesClearsAndRequiresReconfirmation() {
        var row = service.save(7L, request().setMainImageNo(3));
        assertEquals(3, row.getMainImageNo());
        assertEquals(4, row.getRating());
        assertEquals("领口需要调整", row.getCommentText());
        row = service.save(7L, request().setVersion(1).setMainImageNo(null));
        assertNull(row.getMainImageNo());
        assertEquals(2, row.getVersion());
        assertThrows(ServiceException.class, () -> service.submit(7L, task, submitted(1), "APPROVE"));
        service.submit(7L, task, submitted(2), "APPROVE");
        assertEquals("SUBMITTED", row.getStatus());
    }
    @Test void mainImageNumberRejectsInvalidRangeAndNonReviewStages() {
        assertThrows(ServiceException.class, () -> service.save(7L, request().setMainImageNo(0)));
        assertThrows(ServiceException.class, () -> service.save(7L, request().setMainImageNo(6)));
        assertThrows(ServiceException.class, () -> service.save(7L, generationRequest().setMainImageNo(1)));
        assertThrows(ServiceException.class, () -> service.save(7L, retouchRequest().setMainImageNo(1)));
        verifyNoInteractions(mapper);
    }
    @Test void mainStyleNumberComesFromBusinessTaskForAllStylesOnSaveAndReload() {
        Save second = anotherStyleRequest().setMainImageNo(2);
        var firstRow = service.save(7L, request().setMainImageNo(1));
        var secondRow = service.save(7L, second);
        assertEquals("MAIN-001", firstRow.getMainStyleNo());
        assertEquals("MAIN-001", secondRow.getMainStyleNo());
        assertTrue(JsonUtils.toJsonString(firstRow).contains("\"mainStyleNo\":\"MAIN-001\""));
        // 重新查询时从业务任务补充，不能使用旧记录或款式自身的标识作为任务主款号。
        firstRow.setMainStyleNo("wrong-style");
        secondRow.setMainStyleNo(null);
        when(mapper.forImages(eq("p"), anyCollection())).thenReturn(List.of(firstRow, secondRow));
        var result = service.list(7L, new Query().setTaskId("review-1").setField("reviewField")
                .setImages(List.of(request().getImage(), second.getImage())));
        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(row -> "MAIN-001".equals(row.getMainStyleNo())));
    }
    @Test void missingBusinessStyleNumberDoesNotFallBackToCandidateIdentifiers() {
        when(businessMapper.selectOne(any(com.baomidou.mybatisplus.core.toolkit.support.SFunction.class), any()))
                .thenReturn(new ClothingTaskDO().setId(9L).setProcessInstanceId("p"));
        assertEquals("", service.save(7L, request().setMainImageNo(1)).getMainStyleNo());
    }
    private Save anotherStyleRequest() {
        Map<String, Object> second = Map.of("id", "s2", "status", "SUBMITTED", "finalResultIds", List.of("r2"),
                "batches", List.of(Map.of("id", "batch-2", "results", List.of(Map.of("id", "r2", "url", "https://test/other.png")))));
        visible.setInputSlotValues(Map.of("source", Map.of("styles", List.of(sourceStyle, second))));
        var request = request();
        request.getImage().setStyleId("s2").setResultId("r2").setUrl("https://test/other.png");
        return request;
    }
    @Test void mainImageNumbersAllowMultipleStylesAndLabelsFollowStableRecordOrder() {
        Save second = anotherStyleRequest().setMainImageNo(1);
        assertEquals("主图1", service.save(7L, request().setMainImageNo(1)).getMainImageLabel());
        assertEquals("主图1-2", service.save(7L, second).getMainImageLabel());
        assertEquals(2, saved.size());
        assertEquals("主图1-1", service.save(7L, request().setVersion(1).setMainImageNo(1).setRating(5)).getMainImageLabel());
        assertNull(service.save(7L, request().setVersion(2).setMainImageNo(null)).getMainImageLabel());
        assertEquals("主图1", service.save(7L, second.setVersion(1)).getMainImageLabel());
        assertNull(saved.get(0).getMainImageNo());
    }
    @Test void mainImageNumbersAllowMultipleImagesWithinOneStyle() {
        ruleProps.put("candidateScope", "ALL");
        service.save(7L, request().setMainImageNo(2));
        Save second = request().setMainImageNo(2);
        second.getImage().setResultId("r2").setUrl("https://test/other.png");
        assertEquals("主图2-2", service.save(7L, second).getMainImageLabel());
        assertEquals("主图3", service.save(7L, second.setVersion(1).setMainImageNo(3)).getMainImageLabel());
    }
    @Test void mainImageLabelsDoNotMixOtherTasksFieldsOrAuthors() {
        saved.add(new ClothingImageEvaluationDO().setTaskId("old-task").setUserId(7L)
                .setField("reviewField").setImageKey("old-image").setMainImageNo(1));
        saved.add(new ClothingImageEvaluationDO().setTaskId("review-1").setUserId(8L)
                .setField("reviewField").setImageKey("other-author-image").setMainImageNo(1));
        saved.add(new ClothingImageEvaluationDO().setTaskId("review-1").setUserId(7L)
                .setField("otherField").setImageKey("other-field-image").setMainImageNo(1));
        assertEquals("主图1", service.save(7L, request().setMainImageNo(1)).getMainImageLabel());
    }
    @Test void mainImageCheckUsesCurrentReadAfterAcquiringBusinessLock() {
        service.save(7L, request().setMainImageNo(1));
        var order = inOrder(workflowGuard, mapper);
        order.verify(workflowGuard).evaluationTask(7L, "review-1");
        order.verify(mapper).forTaskForUpdate("review-1", 7L);
        order.verify(mapper).insert(any(ClothingImageEvaluationDO.class));
    }
    @Test void approvalAllowsRepeatedMainImageNumbersAcrossStyles() {
        Save second = anotherStyleRequest().setMainImageNo(1);
        var firstRow = service.save(7L, request().setMainImageNo(1));
        var secondRow = service.save(7L, second);
        Map<String, Object> variables = Map.of("reviewField", Map.of("styles", List.of(
                Map.of("id", "s1", "candidates", List.of(Map.of("id", "r1", "url", "https://test/image.png")), "evaluationVersions", Map.of("r1", 1)),
                Map.of("id", "s2", "candidates", List.of(Map.of("id", "r2", "url", "https://test/other.png")), "evaluationVersions", Map.of("r2", 1)))));
        service.submit(7L, task, variables, "APPROVE");
        assertEquals("SUBMITTED", firstRow.getStatus());
        assertEquals("SUBMITTED", secondRow.getStatus());
    }

    @Test void partialImageQueriesKeepFullReviewNumbering() {
        Save second = anotherStyleRequest().setMainImageNo(1);
        var firstRow = service.save(7L, request().setMainImageNo(1));
        var secondRow = service.save(7L, second);
        when(mapper.forImages(eq("p"), anyCollection())).thenReturn(List.of(secondRow));
        var result = service.list(7L, new Query().setTaskId("review-1").setField("reviewField").setImages(List.of(second.getImage())));
        assertEquals(1, result.size());
        assertEquals("主图1-2", result.get(0).getMainImageLabel());
        when(mapper.forImages(eq("p"), anyCollection())).thenReturn(List.of(secondRow, firstRow));
        result = service.list(7L, new Query().setTaskId("review-1").setField("reviewField").setImages(List.of(second.getImage(), request().getImage())));
        assertEquals(List.of("主图1-2", "主图1-1"), result.stream().map(ClothingImageEvaluationDO::getMainImageLabel).toList());
    }

    @Test void sourceImageLabelKeepsPositionAcrossAssignedStylesAndIgnoresDraftsAndFutureRecords() {
        var request = retouchSourceRequest();
        var source = sourceEvaluation("REVIEW", "SUBMITTED").setId(2L).setTaskId("action-review")
                .setField("review").setUserId(7L).setMainImageNo(1);
        var otherStyle = sourceEvaluation("REVIEW", "SUBMITTED").setId(1L).setTaskId("action-review")
                .setField("review").setUserId(7L).setSourceStyleId("s2").setMainImageNo(1);
        var draft = sourceEvaluation("REVIEW", "DRAFT").setId(3L).setTaskId("action-review")
                .setField("review").setUserId(7L).setMainImageNo(1);
        var future = sourceEvaluation("REVIEW", "SUBMITTED").setId(4L).setTaskId("action-review")
                .setField("review").setUserId(7L).setMainImageNo(1).setSubmittedAt(java.time.LocalDateTime.of(2026, 11, 5, 11, 0));
        when(mapper.forRetouchSourceImages(eq("p"), anyCollection(), anyCollection())).thenReturn(List.of(source));
        when(mapper.forMainImageLabels(eq("p"), eq(Set.of("action-review")))).thenReturn(List.of(otherStyle, source, draft, future));
        var result = service.retouchContext(7L, request);
        assertEquals(List.of(source), result.getSourceImages().get(0).getRecords());
        assertEquals("主图1-2", source.getMainImageLabel());
    }
    @Test void duplicateNumbersDoNotPreventReturningForCorrectionOrSubmittingWithoutRemovedImages() {
        Save second = anotherStyleRequest().setMainImageNo(2);
        var firstRow = service.save(7L, request().setMainImageNo(1));
        var secondRow = service.save(7L, second);
        secondRow.setMainImageNo(1);
        service.submit(7L, task, submitted(1), "APPROVE");
        assertEquals("SUBMITTED", firstRow.getStatus());
        assertEquals("DRAFT", secondRow.getStatus());
        service.submit(7L, task, Map.of(), "RETURN");
        assertEquals("SUBMITTED", secondRow.getStatus());
    }
    @Test void optimisticVersionRejectsStalePage() {
        service.save(7L, request());
        assertThrows(ServiceException.class, () -> service.save(7L, request()));
        verify(mapper, never()).updateById(any(ClothingImageEvaluationDO.class));
    }
    @Test void anotherReviewerDoesNotOverwriteOriginalAuthor() {
        service.save(7L, request());
        when(workflowGuard.evaluationTask(8L, "review-1")).thenReturn(task);
        when(bpmTaskService.getTodoTask(8L, "review-1", "p")).thenReturn(visible);
        service.save(8L, request().setRating(2));
        assertEquals(2, saved.size()); assertEquals(7L, saved.get(0).getUserId()); assertEquals(4, saved.get(0).getRating());
        assertEquals(8L, saved.get(1).getUserId());
    }
    @Test void candidateScopeAndTrustedUrlCannotBeForged() {
        var request = request(); request.getImage().setUrl("https://evil.test/image.png");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        Save outside = request(); outside.getImage().setResultId("r2").setUrl("https://test/other.png");
        assertThrows(ServiceException.class, () -> service.save(7L, outside));
        verify(mapper, never()).insert(any(ClothingImageEvaluationDO.class));
    }
    @Test void allScopeAllowsCommentsOnUnselectedImages() {
        ruleProps.put("candidateScope", "ALL");
        var request = request(); request.getImage().setResultId("r2").setUrl("https://test/other.png");
        assertEquals("r2", service.save(7L, request).getResultId());
    }
    @Test void readonlyFieldCannotEvaluate() {
        ruleProps.put("readonly", true);
        assertThrows(ServiceException.class, () -> service.save(7L, request()));
        verify(mapper, never()).insert(any(ClothingImageEvaluationDO.class));
    }
    @Test void claimAndTaskOwnershipCannotBeBypassed() {
        doThrow(new ServiceException(100, "请先领取任务")).when(workflowGuard).evaluationTask(7L, "review-1");
        assertThrows(ServiceException.class, () -> service.save(7L, request()));
        verifyNoInteractions(mapper);
    }
    @Test void submitFreezesCurrentAuthorsExactVersion() {
        var row = service.save(7L, request());
        service.submit(7L, task, submitted(1), "APPROVE");
        assertEquals("SUBMITTED", row.getStatus()); assertEquals("APPROVE", row.getOutcome()); assertNotNull(row.getSubmittedAt());
        assertThrows(ServiceException.class, () -> service.save(7L, request().setVersion(1)));
    }
    @Test void submissionFromStaleTabRequiresReconfirmation() {
        service.save(7L, request()); service.save(7L, request().setVersion(1).setRating(2));
        assertThrows(ServiceException.class, () -> service.submit(7L, task, submitted(1), "APPROVE"));
        assertEquals("DRAFT", saved.get(0).getStatus());
    }
    @Test void returnSubmitsCommentsWithoutRequiringSelectionOrConfirmation() {
        var row = service.save(7L, request().setRating(null));
        service.submit(7L, task, Map.of(), "RETURN");
        assertEquals("SUBMITTED", row.getStatus()); assertEquals("RETURN", row.getOutcome());
    }
    @Test void removedImageAndOtherAuthorsDraftsAreNotSubmitted() {
        var row = service.save(7L, request());
        service.submit(8L, task, submitted(1), "APPROVE"); assertEquals("DRAFT", row.getStatus());
        service.submit(7L, task, Map.of(), "APPROVE"); assertEquals("DRAFT", row.getStatus());
    }
    @Test void sameUrlInDifferentResultsDoesNotShareEvaluationIdentity() {
        var image = request().getImage();
        String first = ClothingImageEvaluationService.imageKey("p", image);
        assertNotEquals(first, ClothingImageEvaluationService.imageKey("other-process", image));
        image.setResultId("different-result"); assertNotEquals(first, ClothingImageEvaluationService.imageKey("p", image));
    }
    private Save generationRequest() {
        ruleProps = new HashMap<>(Map.of("materialSourceField", "materials"));
        when(formService.getFormVersion(12L)).thenAnswer(call -> new BpmFormVersionDO().setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "ClothingAiImageGenerator", "field", "reviewField", "props", ruleProps)))));
        visible.setFormVariables(Map.of("materials", Map.of("styles", List.of(Map.of("id", "review-internal-id", "sourceStyleId", "upstream")))));
        var request = request().setCommentText("");
        request.getImage().setSource("AI_GENERATED").setImageId(5L);
        var job = new cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO().setImageId(5L)
                .setRequestSnapshot(JsonUtils.toJsonString(Map.of("serverWorkflowValidated", 1, "notificationContext", Map.of("field", "reviewField", "styleId", "s1", "batchId", "batch-1"))));
        when(generationMapper.selectWorkflowTasks(1L, List.of("review-1"))).thenReturn(List.of(job));
        when(imageMapper.selectById(5L)).thenReturn(new cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO().setPicUrls(List.of("https://test/image.png")));
        return request;
    }
    @Test void generatedImageRequiresTrustedJobStyleBatchAndActualOutput() {
        var request = generationRequest();
        assertEquals("GENERATION", service.save(7L, request).getStage());
        request.getImage().setBatchId("another-batch");
        assertThrows(ServiceException.class, () -> service.save(7L, request.setVersion(1)));
    }
    @Test void generationCannotRateAnotherAssigneesStyle() {
        var request = generationRequest(); request.getImage().setSourceStyleId("someone-else");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        verifyNoInteractions(mapper);
    }
    @Test void newGenerationSnapshotMustMatchBothInternalAndSourceStyleIdentity() {
        var request = generationRequest();
        var job = new cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO().setImageId(5L);
        job.setRequestSnapshot(JsonUtils.toJsonString(Map.of("serverWorkflowValidated", 1, "notificationContext",
                Map.of("field", "reviewField", "styleId", "s1", "sourceStyleId", "upstream", "batchId", "batch-1"))));
        when(generationMapper.selectWorkflowTasks(1L, List.of("review-1"))).thenReturn(List.of(job));
        assertEquals("GENERATION", service.save(7L, request).getStage());
        job.setRequestSnapshot(JsonUtils.toJsonString(Map.of("serverWorkflowValidated", 1, "notificationContext",
                Map.of("field", "reviewField", "styleId", "s1", "sourceStyleId", "other-source", "batchId", "batch-1"))));
        assertThrows(ServiceException.class, () -> service.save(7L, request.setVersion(1)));
    }
    @Test void uploadedImageMustBeOwnedByCurrentHandler() {
        var request = generationRequest(); request.getImage().setSource("REFINED_UPLOAD").setImageId(null);
        when(fileMapper.selectCount(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(0L);
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        when(fileMapper.selectCount(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1L);
        assertEquals("GENERATION", service.save(7L, request).getStage());
    }
    @Test void sharedGeneratedResourceUsesExistingLibraryPermissions() {
        var request = generationRequest(); request.getImage().setSource("MANUAL_UPLOAD").setImageId(null);
        when(permissionApi.hasAnyPermissions(7L, "clothing:reference:query")).thenReturn(true);
        when(referenceMapper.selectCount(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1L);
        assertEquals("GENERATION", service.save(7L, request).getStage());
        when(permissionApi.hasAnyPermissions(7L, "clothing:reference:query")).thenReturn(false);
        assertThrows(ServiceException.class, () -> service.save(7L, request.setVersion(1)));
    }
    @Test void reworkRestoredImageCanBeRatedWithoutReassigningOriginalGenerationOwner() {
        var request = generationRequest();
        visible.setFormVariables(Map.of("materials", Map.of("styles", List.of(Map.of("id", "upstream"))), "reviewField", Map.of("styles", List.of(sourceStyle))));
        assertEquals("GENERATION", service.save(7L, request).getStage());
        verifyNoInteractions(imageMapper, generationMapper);
    }
    @Test void anotherParallelTasksDraftCannotAppearAsFormalReview() {
        var current = service.save(7L, request());
        var other = new ClothingImageEvaluationDO().setTaskId("parallel-task").setUserId(8L).setField("reviewField").setStatus("DRAFT");
        var previous = new ClothingImageEvaluationDO().setTaskId("previous-task").setUserId(8L).setField("reviewField").setStatus("SUBMITTED");
        when(mapper.forImages(eq("p"), anyCollection())).thenReturn(List.of(current, other, previous));
        var result = service.list(7L, new Query().setTaskId("review-1").setField("reviewField").setImages(List.of(request().getImage())));
        assertEquals(List.of(current, previous), result);
    }

    private Save retouchRequest() {
        when(task.getTaskDefinitionKey()).thenReturn("retouch_review");
        when(task.getName()).thenReturn("修图审核");
        when(formService.getFormVersion(12L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "FormInputSlot", "field", "reviewField")))));
        visible.setFormFields(List.of(JsonUtils.toJsonString(Map.of("type", "ClothingRetouchSubmission",
                "field", "reviewField", "props", Map.of("readonly", true, "disabled", true)))));
        Map<String, Object> results = Map.of("items", List.of(Map.of("styleId", "s1", "retouchedImages", List.of("https://test/image.png"))));
        visible.setInputSlotValues(Map.of("reviewField", results)).setFormVariables(Map.of("reviewField", results));
        Save request = request().setRating(null);
        request.getImage().setResultId("retouch:" + cn.hutool.crypto.digest.DigestUtil.sha256Hex(request.getImage().getUrl()));
        return request;
    }
    @Test void readonlySourceRetouchImageAllowsCommentWithoutUnlockingImageOrRating() {
        Save request = retouchRequest();
        var row = service.save(7L, request);
        assertEquals("RETOUCH_REVIEW", row.getStage()); assertNull(row.getRating());
        assertEquals("领口需要调整", row.getCommentText());
        assertEquals("s1", row.getSourceStyleId()); assertEquals("", row.getBatchId());
        verify(taskService, never()).complete(anyString());
        assertThrows(ServiceException.class, () -> service.save(7L, request.setVersion(1).setRating(5)));
    }
    @Test void retouchCommentCannotForgeStyleUrlOrImageIdentity() {
        Save request = retouchRequest();
        request.getImage().setStyleId("someone-else");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        request.getImage().setStyleId("s1").setUrl("https://evil.test/image.png");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        request.getImage().setUrl("https://test/image.png").setResultId("r1");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        verify(mapper, never()).insert(any(ClothingImageEvaluationDO.class));
    }
    @Test void retouchCommentStillRequiresClaimAndCurrentHandler() {
        Save request = retouchRequest();
        doThrow(new ServiceException(100, "请先领取任务")).when(workflowGuard).evaluationTask(7L, "review-1");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        doThrow(new ServiceException(100, "请先领取任务")).when(claimService).checkClaimedForRead(7L, task);
        assertFalse(service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField")).isCanComment());
        verify(mapper, never()).insert(any(ClothingImageEvaluationDO.class));
    }
    @Test void retouchSubmissionUsesTrustedSourceInsteadOfClientApprovalVariables() {
        var row = service.save(7L, retouchRequest());
        service.submit(7L, task, Map.of(), "APPROVE");
        assertEquals("SUBMITTED", row.getStatus()); assertEquals("APPROVE", row.getOutcome());
        assertNotNull(row.getSubmittedAt());
    }
    @Test void retouchReturnSubmitsCommentsForNextReworkRound() {
        var row = service.save(7L, retouchRequest());
        service.submit(7L, task, Map.of(), "RETURN");
        assertEquals("SUBMITTED", row.getStatus()); assertEquals("RETURN", row.getOutcome());
    }
    @Test void retouchRemovedSourceCannotBecomeFormalComment() {
        var row = service.save(7L, retouchRequest());
        visible.setInputSlotValues(Map.of());
        assertThrows(ServiceException.class, () -> service.submit(7L, task, Map.of(), "APPROVE"));
        assertEquals("DRAFT", row.getStatus());
    }
    @Test void pageProductionAndUnrelatedNodeDoNotGainRetouchComments() {
        Save request = retouchRequest();
        visible.setFormFields(List.of(JsonUtils.toJsonString(Map.of("type", "ClothingRetouchSubmission", "field", "reviewField", "props", Map.of("pageProduction", true)))));
        assertThrows(ServiceException.class, () -> service.save(7L, request));
        retouchRequest();
        when(task.getTaskDefinitionKey()).thenReturn("page_review"); when(task.getName()).thenReturn("页面审核");
        assertThrows(ServiceException.class, () -> service.save(7L, request));
    }
    @Test void retouchHistoryIncludesReplacedImagesButExcludesOtherDraftsAndUnassignedStyles() {
        retouchRequest();
        var own = new ClothingImageEvaluationDO().setTaskId("review-1").setField("reviewField").setUserId(7L).setStatus("DRAFT");
        var other = new ClothingImageEvaluationDO().setTaskId("parallel").setField("reviewField").setUserId(8L).setStatus("DRAFT");
        var old = new ClothingImageEvaluationDO().setTaskId("previous").setField("reviewField").setUserId(8L).setStatus("SUBMITTED").setImageUrl("https://test/replaced.png");
        when(mapper.forRetouchStyles(eq("p"), eq(Set.of("s1")))).thenReturn(List.of(own, other, old));
        var result = service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField"));
        assertTrue(result.isCanComment()); assertEquals(List.of(own, old), result.getRecords());
        verify(mapper).forRetouchStyles("p", Set.of("s1"));
    }
    @Test void retouchNamesRestoreCurrentAndHistoricalImagesFromResourceNamesOnly() {
        retouchRequest();
        String name = "JEN64640_主图1_1_JEN64640红色唐装马甲主拍（主）+JKN65129宝蓝色裤子搭配.jpg";
        var current = new cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO();
        current.setUrl("https://test/image.png"); current.setName(name);
        var old = new cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO();
        old.setUrl("https://test/replaced.png"); old.setName("JEN64640_主图2_1_旧图.jpg");
        var historical = new ClothingImageEvaluationDO().setTaskId("previous").setStatus("SUBMITTED")
                .setImageUrl(old.getUrl()).setStyleId("s1");
        when(mapper.forRetouchStyles(eq("p"), eq(Set.of("s1")))).thenReturn(List.of(historical));
        when(referenceMapper.selectByUrls(eq(Set.of(current.getUrl(), old.getUrl())))).thenReturn(List.of(current, old));
        var result = service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField"));
        assertEquals(Map.of(current.getUrl(), name, old.getUrl(), old.getName()), result.getImageNames());
        verify(referenceMapper).selectByUrls(Set.of(current.getUrl(), old.getUrl()));
    }

    @Test void retouchNamesAreOptionalForLegacyMissingResources() {
        retouchRequest();
        var result = service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField"));
        assertTrue(result.getImageNames().isEmpty());
        assertFalse(result.getRecords().iterator().hasNext());
    }

    @Test void retouchExecutionReadsOwnStylesHistoryAndCannotWriteComment() {
        Save request = retouchRequest();
        when(task.getTaskDefinitionKey()).thenReturn("retouch"); when(task.getName()).thenReturn("修图");
        visible.setFormFields(List.of(JsonUtils.toJsonString(Map.of("type", "ClothingRetouchSubmission", "field", "reviewField", "props", Map.of("styleSourceField", "materials")))));
        visible.setFormVariables(Map.of("materials", Map.of("styles", List.of(Map.of("id", "s1"))))).setInputSlotValues(Map.of());
        var result = service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField"));
        assertFalse(result.isCanComment()); verify(mapper).forRetouchStyles("p", Set.of("s1"));
        assertThrows(ServiceException.class, () -> service.save(7L, request));
    }
    private RetouchQuery retouchSourceRequest() {
        retouchRequest();
        when(task.getTaskDefinitionKey()).thenReturn("retouch"); when(task.getName()).thenReturn("修图");
        when(task.getCreateTime()).thenReturn(java.util.Date.from(java.time.LocalDateTime.of(2026, 11, 5, 10, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant()));
        visible.setFormFields(List.of(JsonUtils.toJsonString(Map.of("type", "ClothingRetouchSubmission",
                "field", "reviewField", "props", Map.of("styleSourceField", "materials")))));
        visible.setInputSlotValues(Map.of("materials", Map.of("styles", List.of(Map.of(
                "id", "s1", "sourceStyleId", "s1", "status", "CONFIRMED",
                "selectedResultIds", List.of("r1", "r2"),
                "selectedImageUrls", List.of("https://test/image.png", "https://test/unrated.png"),
                "candidates", List.of(Map.of("id", "r1", "url", "https://test/image.png"),
                        Map.of("id", "r2", "url", "https://test/unrated.png"),
                        Map.of("id", "unselected", "url", "https://test/not-selected.png")))))));
        return new RetouchQuery().setTaskId("review-1").setField("reviewField");
    }

    private ClothingImageEvaluationDO sourceEvaluation(String stage, String status) {
        return new ClothingImageEvaluationDO().setStyleId("generated-style-id").setSourceStyleId("s1")
                .setResultId("r1").setImageUrl("https://test/image.png").setStage(stage).setStatus(status)
                .setSubmittedAt(java.time.LocalDateTime.of(2026, 11, 5, 9, 0));
    }

    @Test void retouchSourceIncludesSelectedAndUnselectedCandidatesWithRatingsAndComments() {
        var request = retouchSourceRequest();
        var review = sourceEvaluation("REVIEW", "SUBMITTED").setRating(5).setMainImageNo(1).setCommentText("调整袖口");
        var generation = sourceEvaluation("GENERATION", "SUBMITTED").setRating(4);
        var unselected = sourceEvaluation("REVIEW", "SUBMITTED").setId(3L).setResultId("unselected")
                .setImageUrl("https://test/not-selected.png").setRating(4).setCommentText("未勾选图仍需参考袖口细节");
        when(mapper.forRetouchSourceImages(eq("p"), eq(Set.of("s1")),
                eq(Set.of("https://test/image.png", "https://test/unrated.png", "https://test/not-selected.png"))))
                .thenReturn(List.of(review, generation, unselected));
        var result = service.retouchContext(7L, request);
        assertEquals(3, result.getSourceImages().size());
        assertTrue(result.getSourceImages().get(0).isSelected());
        assertTrue(result.getSourceImages().get(1).isSelected());
        assertFalse(result.getSourceImages().get(2).isSelected());
        assertEquals(List.of(unselected), result.getSourceImages().get(2).getRecords());
        assertEquals(4, result.getSourceImages().get(2).getRecords().get(0).getRating());
        assertEquals("未勾选图仍需参考袖口细节", result.getSourceImages().get(2).getRecords().get(0).getCommentText());
        assertEquals("s1", result.getSourceImages().get(0).getStyleId());
        assertEquals(List.of(review, generation), result.getSourceImages().get(0).getRecords());
        assertEquals("MAIN-001", review.getMainStyleNo());
        assertTrue(result.getSourceImages().get(1).getRecords().isEmpty());
        assertTrue(result.getRecords().isEmpty()); assertFalse(result.isCanComment());
    }

    @Test void retouchReviewShowsFrozenOriginalsAndUsesExecutionCutoffInsteadOfReviewStart() {
        var request = retouchSourceRequest();
        var styles = (List<Map<String, Object>>) ((Map<?, ?>) visible.getInputSlotValues().get("materials")).get("styles");
        Date startedAt = task.getCreateTime();
        retouchRequest();
        when(task.getCreateTime()).thenReturn(new Date(startedAt.getTime() + 3600000));
        when(styleAssignmentService.retouchReviewSource(eq(task), eq("reviewField"), eq(Set.of("s1")), any()))
                .thenReturn(new cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService.RetouchSourceSnapshot(styles, startedAt));
        var valid = sourceEvaluation("REVIEW", "SUBMITTED").setRating(5).setCommentText("修整袖口");
        var later = sourceEvaluation("REVIEW", "SUBMITTED").setSubmittedAt(java.time.LocalDateTime.of(2026, 11, 5, 10, 30));
        var unselected = sourceEvaluation("REVIEW", "SUBMITTED").setResultId("unselected")
                .setImageUrl("https://test/not-selected.png").setRating(4);
        when(mapper.forRetouchSourceImages(eq("p"), eq(Set.of("s1")), anyCollection()))
                .thenReturn(List.of(valid, later, unselected));
        var result = service.retouchContext(7L, request);
        assertEquals(3, result.getSourceImages().size());
        assertEquals(List.of(valid), result.getSourceImages().get(0).getRecords());
        assertFalse(result.getSourceImages().get(2).isSelected());
        assertEquals(List.of(unselected), result.getSourceImages().get(2).getRecords());
        assertTrue(result.getRecords().isEmpty());
        assertTrue(result.isCanComment());
        verify(styleAssignmentService).retouchReviewSource(eq(task), eq("reviewField"), eq(Set.of("s1")), any());
    }

    @Test void retouchSourceExcludesDraftFutureOtherStyleAndReplacedIdentity() {
        var request = retouchSourceRequest();
        var valid = sourceEvaluation("REVIEW", "SUBMITTED");
        var draft = sourceEvaluation("REVIEW", "DRAFT");
        var future = sourceEvaluation("REVIEW", "SUBMITTED").setSubmittedAt(java.time.LocalDateTime.of(2026, 11, 5, 10, 1));
        var otherStyle = sourceEvaluation("REVIEW", "SUBMITTED").setSourceStyleId("s2");
        var otherResult = sourceEvaluation("REVIEW", "SUBMITTED").setResultId("replaced-result");
        var otherUrl = sourceEvaluation("REVIEW", "SUBMITTED").setImageUrl("https://test/replaced.png");
        var retouch = sourceEvaluation("RETOUCH_REVIEW", "SUBMITTED");
        when(mapper.forRetouchSourceImages(eq("p"), anyCollection(), anyCollection()))
                .thenReturn(List.of(valid, draft, future, otherStyle, otherResult, otherUrl, retouch));
        var result = service.retouchContext(7L, request);
        assertEquals(List.of(valid), result.getSourceImages().get(0).getRecords());
    }

    @Test void retouchSourceLegacySnapshotShowsImageWithoutGuessingIdentity() {
        var request = retouchSourceRequest();
        visible.setInputSlotValues(Map.of("materials", Map.of("styles", List.of(Map.of(
                "id", "s1", "status", "CONFIRMED", "selectedImageUrls", List.of("https://test/image.png"))))));
        var result = service.retouchContext(7L, request);
        assertEquals(1, result.getSourceImages().size());
        assertEquals("", result.getSourceImages().get(0).getResultId());
        assertTrue(result.getSourceImages().get(0).isSelected());
        assertTrue(result.getSourceImages().get(0).getRecords().isEmpty());
    }

    @Test void retouchCandidatesWithSameUrlKeepSeparateIdentityAndSelection() {
        var request = retouchSourceRequest();
        visible.setInputSlotValues(Map.of("materials", Map.of("styles", List.of(Map.of(
                "id", "s1", "status", "CONFIRMED", "selectedResultIds", List.of("r1"),
                "selectedImageUrls", List.of("https://test/image.png"),
                "candidates", List.of(Map.of("id", "r1", "url", "https://test/image.png"),
                        Map.of("id", "r2", "url", "https://test/image.png")))))));
        var result = service.retouchContext(7L, request);
        assertEquals(2, result.getSourceImages().size());
        assertEquals(List.of("r1", "r2"), result.getSourceImages().stream().map(RetouchSourceImage::getResultId).toList());
        assertTrue(result.getSourceImages().get(0).isSelected());
        assertFalse(result.getSourceImages().get(1).isSelected());
    }

    @Test void retouchReadonlyInputPermissionAllowsCommentButHiddenPermissionDoesNot() {
        Save request = retouchRequest();
        BpmnModel model = new BpmnModel();
        var process = new org.flowable.bpmn.model.Process();
        var node = new UserTask(); node.setId("retouch_review"); process.addFlowElement(node); model.addProcess(process);
        when(repositoryService.getBpmnModel(anyString())).thenReturn(model);
        cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.addFormFieldsPermission(
                List.of(Map.of("field", "reviewField", "permission", "1")), node);
        assertEquals("RETOUCH_REVIEW", service.save(7L, request).getStage());
        node.getExtensionElements().clear();
        cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.addFormFieldsPermission(
                List.of(Map.of("field", "reviewField", "permission", "3")), node);
        assertThrows(ServiceException.class, () -> service.save(7L, request.setVersion(1)));
        assertThrows(ServiceException.class, () -> service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField")));
    }
    @Test void historicRetouchPageDoesNotShowFutureRoundsOrAllowCommenting() {
        retouchRequest();
        var historic = mock(org.flowable.task.api.history.HistoricTaskInstance.class);
        when(historic.getId()).thenReturn("review-1"); when(historic.getAssignee()).thenReturn("7");
        when(historic.getFormKey()).thenReturn("12"); when(historic.getTaskDefinitionKey()).thenReturn("retouch_review");
        when(historic.getProcessInstanceId()).thenReturn("p"); when(historic.getProcessDefinitionId()).thenReturn("clothing_new_product:2:def");
        when(historic.getTaskLocalVariables()).thenReturn(Map.of());
        var cutoff = java.time.LocalDateTime.of(2026, 11, 3, 10, 0);
        when(historic.getEndTime()).thenReturn(java.util.Date.from(cutoff.atZone(java.time.ZoneId.systemDefault()).toInstant()));
        when(taskService.createTaskQuery().singleResult()).thenReturn(null);
        var query = mock(org.flowable.task.api.history.HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(historyService.createHistoricTaskInstanceQuery()).thenReturn(query); when(query.singleResult()).thenReturn(historic);
        doAnswer(call -> {
            BpmTaskRespVO response = call.getArgument(1);
            response.setFormFields(visible.getFormFields()).setFormVariables(visible.getFormVariables()).setInputSlotValues(visible.getInputSlotValues());
            return null;
        }).when(bpmTaskService).populateHistoricTaskForm(eq(historic), any(), anyList());
        var old = new ClothingImageEvaluationDO().setTaskId("previous").setField("reviewField").setUserId(8L).setStatus("SUBMITTED").setSubmittedAt(cutoff.minusMinutes(1));
        var future = new ClothingImageEvaluationDO().setTaskId("next").setField("reviewField").setUserId(8L).setStatus("SUBMITTED").setSubmittedAt(cutoff.plusMinutes(1));
        // 数据库/引擎结束时间只有毫秒精度，本待办自己的正式意见不可因纳秒差被隐藏。
        var sameTask = new ClothingImageEvaluationDO().setTaskId("review-1").setField("reviewField").setUserId(8L).setStatus("SUBMITTED").setSubmittedAt(cutoff.plusNanos(1));
        when(mapper.forRetouchStyles(eq("p"), eq(Set.of("s1")))).thenReturn(List.of(old, future, sameTask));
        var result = service.retouchContext(7L, new RetouchQuery().setTaskId("review-1").setField("reviewField"));
        assertFalse(result.isCanComment()); assertEquals(List.of(old, sameTask), result.getRecords());
    }
}
