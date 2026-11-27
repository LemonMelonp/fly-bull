package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskNodeSnapshotMapper;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.service.file.FileService;
import org.flowable.bpmn.model.*;
import org.flowable.engine.*;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageDownloadServiceTest {
    @InjectMocks ClothingNodePageDownloadService service;
    @Mock ClothingNodePageService pages;
    @Mock ClothingTaskService tasks;
    @Mock TaskService flowable;
    @Mock HistoryService history;
    @Mock RepositoryService repository;
    @Mock BpmTaskNodeSnapshotMapper snapshots;
    @Mock BpmFormService forms;
    @Mock BpmStyleAssignmentService assignments;
    @Mock FileMapper files;
    @Mock FileService storage;
    @Mock cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService evaluationService;
    @Mock cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper downloadBatchMapper;
    AutoCloseable mocks;
    ClothingNodePageConfig config;
    ClothingNodePageRespVO page;
    HistoricTaskInstance source;
    Task target;
    TaskQuery query;
    HistoricTaskInstanceQuery historic;
    BpmnModel model;
    static Map<String,Object> style(String id, String status, List<String> urls) {
        return Map.of("id",id,"styleName","款式../测试-" + id,"status",status,"selectedImageUrls",urls,
                "candidates",List.of(Map.of("url","https://never-download/unselected.png")));
    }
    @BeforeEach void setup() throws Exception {
        mocks = MockitoAnnotations.openMocks(this);
        config=ClothingNodePageConfigTest.config("download").setShowDownload(true).setDownloadNodeKey("review").setDownloadField("review_result");
        model=ClothingNodePageConfigTest.model("retouch",config);
        var upstream=new UserTask(); upstream.setId("review"); model.getMainProcess().addFlowElement(upstream);
        FlowNode downstream=(FlowNode)model.getMainProcess().getFlowElement("retouch");
        SequenceFlow flow=new SequenceFlow(); flow.setId("flow"); flow.setSourceRef("review"); flow.setTargetRef("retouch");
        flow.setSourceFlowElement(upstream); flow.setTargetFlowElement(downstream); downstream.getIncomingFlows().add(flow);
        model.getMainProcess().addFlowElement(flow);
        page=new ClothingNodePageRespVO().setNodeKey("retouch").setConfig(config).setCanDownload(true);
        when(pages.getConfig(7L,"model","download")).thenReturn(page);
        when(pages.validateDownloadTask(7L,page,1L)).thenReturn(new ClothingTaskRespVO().setProcessInstanceId("p"));
        query=mock(TaskQuery.class,RETURNS_SELF); when(flowable.createTaskQuery()).thenReturn(query);
        historic=mock(HistoricTaskInstanceQuery.class,RETURNS_SELF); when(history.createHistoricTaskInstanceQuery()).thenReturn(historic);
        target=mock(Task.class); when(target.getProcessDefinitionId()).thenReturn("def"); when(target.getCreateTime()).thenReturn(new Date(200));
        when(query.list()).thenReturn(List.of(target)); when(query.count()).thenReturn(0L);
        when(repository.getBpmnModel("def")).thenReturn(model);
        source=mock(HistoricTaskInstance.class); when(source.getId()).thenReturn("review-task");
        when(source.getTaskDefinitionKey()).thenReturn("review"); when(source.getCreateTime()).thenReturn(new Date(100));
        when(source.getEndTime()).thenReturn(new Date(200));
        when(source.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,BpmTaskStatusEnum.APPROVE.getStatus()));
        when(historic.list()).thenReturn(List.of(source));
        when(snapshots.selectByTaskId("review-task")).thenReturn(new BpmTaskNodeSnapshotDO().setTaskId("review-task")
                .setProcessInstanceId("p").setNodeKey("review").setFormVersionId(9L)
                .setFormDataJson(Map.of("review_result",Map.of("styles",List.of(style("s1","CONFIRMED",List.of("https://registered/one.png")),style("s2","CONFIRMED",List.of("https://registered/two.png")))))));
        when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(Map.of("type","ClothingAiImageReview","field","review_result")))));
        when(assignments.assignedStyleIds(eq("p"),eq(7L),anySet())).thenReturn(Set.of("s1"));
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setType("image/png").setSize(3L));
        when(storage.getFileContent(3L,"image.png")).thenReturn(new byte[]{1,2,3});
    }
    @AfterEach void close() throws Exception { mocks.close(); }

    @Test void productionSubmissionLayoutsCoverDispatchDirectAndWholeTaskSources() throws Exception {
        String first = "红色马甲主拍（主）+杏色裤子搭配+米白毛衣搭配";
        String second = "蓝色马甲主拍（主）+黑色裤子搭配+白色毛衣搭配";
        var value = Map.of("items", List.of(
            Map.of("styleId", "s1", "styleName", first, "retouchedImages", List.of("https://registered/one.png")),
            Map.of("styleId", "s2", "styleName", second, "retouchedImages", List.of("https://registered/two.png"))));
        when(pages.validateDownloadTask(7L, page, 1L)).thenReturn(new ClothingTaskRespVO()
            .setProcessInstanceId("p").setStyleNo("JRN65653"));
        when(assignments.assignedStyleIds(eq("p"), eq(7L), anySet())).thenReturn(Set.of("s1", "s2"));
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
            .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setName("原文件.JPG").setType("image/jpeg"));
        when(storage.getFileContentStream(3L, "image.png"))
            .thenAnswer(call -> new ByteArrayInputStream(new byte[]{1,2,3}));
        for (String path : List.of("分发", "直接审核", "整单")) {
            if ("分发".equals(path)) {
                dispatchSource();
                when(assignments.dispatchedDownloadResult(target, 7L, model, "review", "review_result", "review-task", false))
                    .thenReturn(new HashMap<>(value));
            } else {
                when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                    "{\"type\":\"ClothingRetouchSubmission\",\"field\":\"review_result\"}")));
                snapshots.selectByTaskId("review-task").setFormDataJson(Map.of("review_result", value));
                if ("整单".equals(path)) wholeTaskSource();
            }
            var plan = service.plan(7L, "model", "download", 1L);
            assertEquals(ClothingNodePageDownloadService.ZipLayout.STYLE_FLAT, plan.layout(), path);
            String expected = String.join("\n",
                first + "/JRN65653_未标主图_1_" + first + ".JPG",
                second + "/JRN65653_未标主图_2_" + second + ".JPG", "manifest.json");
            byte[] bytes = service.zip(plan);
            assertEquals(expected, zipNames(bytes), path);
            assertFalse(zipNames(bytes).contains("未评价"), path);
            var streamed = new java.io.ByteArrayOutputStream();
            service.writeZip(streamed, plan);
            assertEquals(expected, zipNames(streamed.toByteArray()), path);
            for (byte[] archive : List.of(bytes, streamed.toByteArray())) {
                try (var zip = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
                    for (int i = 0; i < 2; i++) {
                        assertNotNull(zip.getNextEntry());
                        assertArrayEquals(new byte[]{1,2,3}, zip.readAllBytes());
                    }
                }
            }
        }
    }

    @Test void cacheKeyIncludesLayoutAndNewVersion() throws Exception {
        var rated = service.plan(7L, "model", "download", 1L);
        var flat = new ClothingNodePageDownloadService.DownloadPlan(rated.businessId(), rated.styleNo(),
            rated.instanceId(), rated.nodeKey(), rated.scope(), rated.sourceNodeKey(), rated.sourceTaskId(),
            rated.manifestHash(), rated.fileName(), rated.images(), rated.roundVersion(),
            ClothingNodePageDownloadService.ZipLayout.STYLE_FLAT);
        var packages = new ClothingNodePageDownloadPackageServiceImpl();
        cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.setTenantId(1L);
        try {
            String ratedKey = org.springframework.test.util.ReflectionTestUtils.invokeMethod(packages, "packageKey", rated);
            String flatKey = org.springframework.test.util.ReflectionTestUtils.invokeMethod(packages, "packageKey", flat);
            assertNotEquals(ratedKey, flatKey);
            String oldKey = cn.hutool.crypto.digest.DigestUtil.sha256Hex(JsonUtils.toJsonString(Arrays.asList(
                "full-style-folder-rating-label-v3", rated.styleNo(), 1L, rated.businessId(), rated.instanceId(),
                rated.nodeKey(), rated.scope(), rated.sourceNodeKey(), rated.sourceTaskId(), rated.manifestHash(), rated.roundVersion())));
            assertNotEquals(oldKey, ratedKey);
        } finally {
            cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.clear();
            packages.shutdown();
        }
    }

        @Test void zipGroupsStarsWithoutRenumberingAndPreservesFullNameExtensionAndBytes() throws Exception {
        String combination = "JEN64640红色唐装马甲主拍（主）+JKN65129宝蓝色裤子搭配+JMB65828花杏色毛衣搭配";
        var images = List.of(
            new ClothingNodePageDownloadService.Image("s1", combination, "one", "r1", 5, 1, "主图1-1", 1, "1"),
            new ClothingNodePageDownloadService.Image("s2", combination, "two", "r2", 4, 1, "主图1-2", 2, "2"),
            new ClothingNodePageDownloadService.Image("s3", combination, "three", "r3", 2, null, null, 3, "3"),
            new ClothingNodePageDownloadService.Image("s4", combination, "four", "", null, null, null, 4, ""));
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
            .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setName("原图.JPG").setType("image/jpeg"));
        when(storage.getFileContentStream(3L, "image.png")).thenAnswer(call -> new ByteArrayInputStream(new byte[]{1,2,3}));
        var plan = new ClothingNodePageDownloadService.DownloadPlan(1L, "JEN64640", "p", "node", "ALL",
            "review", "task", ClothingNodePageDownloadService.manifestHash(images), "test.zip", images);
        byte[] bytes = service.zip(plan);
        String names = zipNames(bytes);
        assertTrue(names.contains(combination + "/五星/JEN64640_主图1_1_" + combination + ".JPG"));
        assertTrue(names.contains(combination + "/四星/JEN64640_主图1_2_" + combination + ".JPG"));
        assertTrue(names.contains(combination + "/二星/JEN64640_未标主图_3_" + combination + ".JPG"));
        assertTrue(names.contains(combination + "/未评价/JEN64640_未标主图_4_" + combination + ".JPG"));
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            for (int i = 0; i < 4; i++) { assertNotNull(zip.getNextEntry()); assertArrayEquals(new byte[]{1,2,3}, zip.readAllBytes()); }
        }
        var streamed = new java.io.ByteArrayOutputStream();
        service.writeZip(streamed, plan);
        assertEquals(names, zipNames(streamed.toByteArray()));
        assertEquals("三星", ClothingNodePageDownloadService.ratingFolder(3));
        assertEquals("一星", ClothingNodePageDownloadService.ratingFolder(1));
        assertEquals("其他星级", ClothingNodePageDownloadService.ratingFolder(9));
        }

    @Test void zipUsesParallelFullStyleFoldersInsteadOfTaskMainStyle() throws Exception {
        String first = "JEN64640红色唐装马甲主拍（主）+JKG65521杏色裤子搭配+JMG65511米白色毛衣搭配";
        String second = "JEN64640蓝色唐装马甲主拍（主）+JKG65521黑色裤子搭配+JMG65511白色毛衣搭配";
        var images = List.of(
            new ClothingNodePageDownloadService.Image("s1", first, "one", "r1", 5, 1, "主图1-3", 1, "1"),
            new ClothingNodePageDownloadService.Image("s2", second, "two", "r2", 4, 2, "主图2-1", 2, "2"));
        var plan = new ClothingNodePageDownloadService.DownloadPlan(1L, "JRN65653", "p", "node", "ALL",
            "review", "task", ClothingNodePageDownloadService.manifestHash(images), "test.zip", images);
        String expected = String.join("\n",
            first + "/五星/JRN65653_主图1_3_" + first + ".png",
            second + "/四星/JRN65653_主图2_1_" + second + ".png", "manifest.json");
        assertEquals(expected, zipNames(service.zip(plan)));
        when(storage.getFileContentStream(3L, "image.png"))
            .thenAnswer(call -> new ByteArrayInputStream(new byte[]{1,2,3}));
        var streamed = new java.io.ByteArrayOutputStream();
        service.writeZip(streamed, plan);
        assertEquals(expected, zipNames(streamed.toByteArray()));
    }

    @Test void zipFallsBackForNullAndBlankStyleNamesWithoutChangingFilenames() throws Exception {
        var images = List.of(
            new ClothingNodePageDownloadService.Image("s1", null, "one"),
            new ClothingNodePageDownloadService.Image("s2", "  ", "two"),
            new ClothingNodePageDownloadService.Image(null, "", "three"));
        var plan = new ClothingNodePageDownloadService.DownloadPlan(1L, "JRN65653", "p", "node", "ALL",
            "review", "task", ClothingNodePageDownloadService.manifestHash(images), "test.zip", images);
        assertEquals(String.join("\n",
            "未命名款式-s1/未评价/JRN65653_未标主图_1_未命名款式.png",
            "未命名款式-s2/未评价/JRN65653_未标主图_2_未命名.png",
            "未命名款式/未评价/JRN65653_未标主图_3_未命名.png", "manifest.json"), zipNames(service.zip(plan)));
    }

        @Test void evaluationAssociationRequiresIdentityAndManifestTracksEvaluationChanges() throws Exception {
        var image = new ClothingNodePageDownloadService.Image("s1", "完整组合", "url", "r1", null, null, null, 0, "");
        var row = new cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO()
            .setId(1L).setSourceStyleId("s1").setResultId("r1").setImageUrl("url")
            .setRating(5).setMainImageNo(1).setMainImageLabel("主图1-3").setVersion(1);
        var before = ClothingNodePageDownloadService.decorateImages(List.of(image), List.of(row));
        assertEquals("主图1-3", before.get(0).mainImageLabel());
        row.setRating(4).setVersion(2);
        var after = ClothingNodePageDownloadService.decorateImages(List.of(image), List.of(row));
        assertNotEquals(ClothingNodePageDownloadService.manifestHash(before), ClothingNodePageDownloadService.manifestHash(after));
        row.setResultId("other");
        assertNull(ClothingNodePageDownloadService.decorateImages(List.of(image), List.of(row)).get(0).rating());
        row.setResultId("r1").setSourceStyleId("other");
        assertNull(ClothingNodePageDownloadService.decorateImages(List.of(image), List.of(row)).get(0).rating());
        }

        @Test void planUsesTaskMainStyleAndActualEvaluationLabelBeforeStyleFiltering() throws Exception {
        when(pages.validateDownloadTask(7L, page, 1L)).thenReturn(new ClothingTaskRespVO()
            .setProcessInstanceId("p").setStyleNo("JEN64640"));
        var first = new HashMap<String, Object>(style("s1", "CONFIRMED", List.of("https://registered/one.png")));
        first.put("candidates", List.of(Map.of("id", "r1", "url", "https://registered/one.png")));
        snapshots.selectByTaskId("review-task").setFormDataJson(Map.of("review_result", Map.of("styles", List.of(first,
            style("s2", "CONFIRMED", List.of("https://registered/two.png"))))));
        var row = new cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO()
            .setId(3L).setStage("REVIEW").setSourceStyleId("s1").setResultId("r1")
            .setImageUrl("https://registered/one.png").setRating(5).setMainImageNo(1).setMainImageLabel("主图1-3");
        when(evaluationService.downloadEvaluations(eq("p"), eq(Set.of("s1", "s2")), anySet(), any()))
            .thenReturn(List.of(row));
        var plan = service.plan(7L, "model", "download", 1L);
        assertEquals("JEN64640", plan.styleNo());
        assertEquals(1, plan.images().size());
        assertEquals("主图1-3", plan.images().get(0).mainImageLabel());
        assertTrue(zipNames(service.zip(plan)).contains("款式__测试-s1/五星/JEN64640_主图1_3_"));
        }

    @Test void orSignDispatchUsesWinnerSnapshotEvenWhenCanceledPeerFinishedLater() throws Exception {
        HistoricTaskInstance canceled = mock(HistoricTaskInstance.class);
        when(canceled.getId()).thenReturn("canceled-peer");
        when(canceled.getTaskDefinitionKey()).thenReturn("review");
        when(canceled.getEndTime()).thenReturn(new Date(300));
        when(historic.list()).thenReturn(List.of(canceled, source));
        when(snapshots.selectByTaskId("canceled-peer")).thenReturn(new BpmTaskNodeSnapshotDO()
                .setTaskId("canceled-peer").setProcessInstanceId("p").setNodeKey("review").setFormVersionId(9L)
                .setFormDataJson(Map.of("review_result", Map.of("styles", List.of(style("wrong", "CONFIRMED", List.of("https://wrong/peer.png")))))));
        when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "ClothingTaskAssignment", "field", "review_result")))));
        when(assignments.getOrSignDispatchSource(target, "review", model)).thenReturn(source);
        when(assignments.dispatchedDownloadResult(target, 7L, model, "review", "review_result", "review-task", false))
                .thenReturn(Map.of("styles", List.of(style("s1", "CONFIRMED", List.of("https://registered/one.png")))));
        var plan = service.plan(7L, "model", "download", 1L);
        assertEquals("review-task", plan.sourceTaskId());
        assertEquals(List.of("https://registered/one.png"), plan.images().stream().map(ClothingNodePageDownloadService.Image::url).toList());
        verify(assignments, never()).dispatchedDownloadResult(any(), anyLong(), any(), anyString(), anyString(), eq("canceled-peer"), anyBoolean());
    }

    @Test void missingWinnerSnapshotDoesNotFallBackToAnotherPeoplesSnapshot() {
        HistoricTaskInstance winner = mock(HistoricTaskInstance.class);
        when(winner.getId()).thenReturn("winner-without-snapshot");
        when(assignments.getOrSignDispatchSource(target, "review", model)).thenReturn(winner);
        assertThrows(ServiceException.class, () -> service.plan(7L, "model", "download", 1L));
        verifyNoInteractions(storage);
    }
    private void wholeTaskSource() {
        config.setDownloadScope("TASK");
        var node = (UserTask) model.getMainProcess().getFlowElement("retouch");
        node.getExtensionElements().get("clothingNodePage").get(0).setElementText(JsonUtils.toJsonString(config));
        BpmnModelUtils.addCandidateElements(BpmTaskCandidateStrategyEnum.FORM_USER.getStrategy(), "publishAssignee", node);
        when(target.getAssignee()).thenReturn("7");
        when(assignments.aggregate("p", "review")).thenReturn(null); // 真实服务在来源节点没有款式分发批次时返回 null。
    }
    @Test void wholeTaskDownloadsAllApprovedStylesWithoutBorrowingUpstreamAssignments() throws Exception {
        wholeTaskSource();
        String entries = zipNames(service.download(7L, "model", "download", 1L));
        assertTrue(entries.contains("s1")); assertTrue(entries.contains("s2"));
        verify(assignments, never()).assignedStyleIds(anyString(), anyLong(), anySet());
        verify(assignments, never()).dispatchedDownloadResult(any(), anyLong(), any(), anyString(), anyString(), anyString(), anyBoolean());
        verify(assignments, never()).retouchDownloadResult(any(), anyLong(), any(), anyString(), anyString(), anyBoolean());
        verify(tasks, never()).validateManagerAccess(anyLong(), anyLong());
    }
    @Test void wholeTaskSupportsPageSubmissionImagesFromAnotherMaker() throws Exception {
        wholeTaskSource();
        when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingRetouchSubmission\",\"field\":\"review_result\"}")));
        when(snapshots.selectByTaskId("review-task")).thenReturn(new BpmTaskNodeSnapshotDO().setTaskId("review-task")
                .setProcessInstanceId("p").setNodeKey("review").setFormVersionId(9L)
                .setFormDataJson(Map.of("review_result", Map.of("items", List.of(
                        Map.of("styleId", "s2", "styleName", "页面成果", "retouchedImages", List.of("https://registered/two.png")))))));
        String entries = zipNames(service.download(7L, "model", "download", 1L)); assertTrue(entries.contains("_页面成果.png")); assertFalse(entries.contains("s2"));
        verify(assignments, never()).assignedStyleIds(anyString(), anyLong(), anySet());
    }
    @Test void wholeTaskUsesAllMakersCompletedBatchInsteadOfTheLastPersonalSnapshot() throws Exception {
        wholeTaskSource();
        when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingRetouchSubmission\",\"field\":\"review_result\"}")));
        when(assignments.aggregate("p", "review")).thenReturn(Map.of("review_result", Map.of("items", List.of(
                Map.of("styleId", "maker-one", "styleName", "第一款", "retouchedImages", List.of("https://registered/one.png")),
                Map.of("styleId", "maker-two", "styleName", "第二款", "retouchedImages", List.of("https://registered/two.png"))))));
        String entries = zipNames(service.download(7L, "model", "download", 1L));
        assertTrue(entries.contains("_第一款.png")); assertTrue(entries.contains("_第二款.png")); assertFalse(entries.contains("maker-one"));
        verify(storage, times(2)).getFileContent(3L, "image.png");
    }
    @Test void wholeTaskFallsBackToSourceSnapshotWhenWholeBatchIsUnavailable() throws Exception {
        wholeTaskSource();
        when(assignments.aggregate("p", "review")).thenReturn(Map.of());
        String entries = zipNames(service.download(7L, "model", "download", 1L));
        assertTrue(entries.contains("s1")); assertTrue(entries.contains("s2"));
        // 批次成果字段不一致时同样退回来源快照，不再拒绝下载。
        when(assignments.aggregate("p", "review")).thenReturn(Map.of("another_field", Map.of("items", List.of())));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
    }
    @Test void wholeTaskAllowsAnyViewerRegardlessOfAssignee() throws Exception {
        wholeTaskSource();
        for (String assignee : new String[] {"7", "8", null, ""}) {
            when(target.getAssignee()).thenReturn(assignee);
            String entries = zipNames(service.download(7L, "model", "download", 1L));
            assertTrue(entries.contains("s1")); assertTrue(entries.contains("s2"));
        }
    }
    @Test void wholeTaskIgnoresExistingStyleBatchScope() throws Exception {
        wholeTaskSource();
        when(assignments.isScoped(target)).thenReturn(true);
        String entries = zipNames(service.download(7L, "model", "download", 1L));
        assertTrue(entries.contains("s1")); assertTrue(entries.contains("s2"));
    }
    @Test void wholeTaskRejectsDispatchSourceWithoutFallingBack() {
        dispatchSource(); wholeTaskSource();
        assertThrows(ServiceException.class, () -> service.download(7L, "model", "download", 1L));
        verify(assignments, never()).dispatchedDownloadResult(any(), anyLong(), any(), anyString(), anyString(), anyString(), anyBoolean());
        verifyNoInteractions(storage);
    }
    @Test void wholeTaskCanDownloadExistingSnapshotsRegardlessOfApprovalStatus() throws Exception {
        wholeTaskSource();
        when(source.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS, BpmTaskStatusEnum.REJECT.getStatus()));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
        when(source.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS, BpmTaskStatusEnum.APPROVE.getStatus()));
        when(source.getEndTime()).thenReturn(new Date(300));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
    }
    @Test void wholeTaskRejectsADeploymentConfigurationMismatch() {
        wholeTaskSource(); config.setDownloadScope("MINE");
        assertThrows(ServiceException.class, () -> service.download(7L, "model", "download", 1L));
        verifyNoInteractions(storage);
    }

    @Test void productionDownloadsFrozenDispatchImagesAndNeverUsesUpstreamAssignees() throws Exception {
        dispatchSource();
        when(assignments.dispatchedDownloadResult(target,7L,model,"review","review_result","review-task",false))
                .thenReturn(Map.of("items",List.of(Map.of("styleId","s2","styleName","页面制作款式2",
                        "retouchedImages",List.of("https://registered/frozen.png")))));
        byte[] bytes=service.download(7L,"model","download",1L);
        String manifest=zipNames(bytes);
        assertTrue(manifest.contains("_页面制作款式2.png")); assertFalse(manifest.contains("s2")); assertFalse(manifest.contains("s1"));
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
        verify(assignments,never()).retouchDownloadResult(any(),anyLong(),any(),anyString(),anyString(),anyBoolean());
        verify(storage,times(1)).getFileContent(3L,"image.png");
    }
    @Test void invalidProductionDispatchDoesNotFallBackToUploadedSource() {
        dispatchSource();
        when(assignments.dispatchedDownloadResult(target,7L,model,"review","review_result","review-task",false))
                .thenThrow(new ServiceException(999,"分发已失效"));
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verifyNoInteractions(storage);
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
    }
    @Test void productionAllScopeStillRequiresManagerAuthorization() throws Exception {
        dispatchSource(); config.setDownloadScope("ALL");
        // 与实际部署配置保持一致。
        ((UserTask)model.getMainProcess().getFlowElement("retouch")).getExtensionElements().values().iterator().next().get(0)
                .setElementText(cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(config));
        doThrow(new ServiceException(999,"无管理权限")).when(tasks).validateManagerAccess(7L,1L);
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verify(assignments,never()).dispatchedDownloadResult(any(),anyLong(),any(),anyString(),anyString(),anyString(),anyBoolean());
        verifyNoInteractions(storage);
    }
    @Test void dispatchSourceCanDownloadPreviouslySupportedConfirmedAiImages() throws Exception {
        dispatchSource();
        when(assignments.dispatchedDownloadResult(target,7L,model,"review","review_result","review-task",false))
                .thenReturn(Map.of("styles",List.of(style("s2","CONFIRMED",List.of("https://registered/frozen.png")))));
        var plan = service.plan(7L,"model","download",1L);
        assertEquals(ClothingNodePageDownloadService.ZipLayout.STYLE_RATING, plan.layout());
        assertTrue(zipNames(service.zip(plan)).contains("/未评价/"));
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
    }
    @Test void productionDownloadAllowsDuplicateFileRegistrations() throws Exception {
        assertLatestRegisteredFileDownloaded(true);
    }
    @Test void retouchDownloadAllowsDuplicateFileRegistrations() throws Exception {
        assertLatestRegisteredFileDownloaded(false);
    }
    private void assertLatestRegisteredFileDownloaded(boolean dispatch) throws Exception {
        String url = dispatch ? "https://registered/frozen.png" : "https://registered/one.png";
        if (dispatch) {
            dispatchSource();
            when(assignments.dispatchedDownloadResult(target, 7L, model, "review", "review_result", "review-task", false))
                    .thenReturn(Map.of("items", List.of(Map.of("styleId", "s1", "styleName", "页面制作款式1",
                            "retouchedImages", List.of(url)))));
        } else {
            when(assignments.isRetouchScoped(target)).thenReturn(true);
            when(assignments.retouchDownloadResult(target, 7L, model, "review", "review_result", false))
                    .thenReturn(Map.of("styles", List.of(style("s1", "CONFIRMED", List.of(url)))));
        }
        // 使用真实 MyBatis + H2，不能用单条文件记录的 mock 掩盖 selectOne 的重复记录异常。
        var dataSource = new org.apache.ibatis.datasource.unpooled.UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:download-files-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment("test",
                new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), dataSource));
        configuration.addMapper(FileMapper.class);
        var factory = new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(configuration);
        try (var session = factory.openSession(true); var statement = session.getConnection().createStatement()) {
            statement.execute("CREATE TABLE infra_file (id BIGINT PRIMARY KEY, config_id BIGINT, name VARCHAR(255), "
                    + "path VARCHAR(255), url VARCHAR(1024), type VARCHAR(255), size BIGINT, "
                    + "creator VARCHAR(64), updater VARCHAR(64), create_time TIMESTAMP, update_time TIMESTAMP, "
                    + "deleted BOOLEAN DEFAULT FALSE)");
            try (var insert = session.getConnection().prepareStatement(
                    "INSERT INTO infra_file(id,config_id,path,url,type,size,deleted) VALUES(?,?,?,?,?,?,?)")) {
                for (int i = 1; i <= 4; i++) {
                    insert.setLong(1, i); insert.setLong(2, i + 1);
                    insert.setString(3, i == 2 ? "image.png" : "other-" + i + ".png");
                    insert.setString(4, i == 4 ? "https://registered/unrelated.png" : url);
                    insert.setString(5, "image/png"); insert.setLong(6, 3); insert.setBoolean(7, i == 3);
                    insert.executeUpdate();
                }
            }
            org.springframework.test.util.ReflectionTestUtils.setField(service, "fileMapper", session.getMapper(FileMapper.class));
            byte[] bytes = service.download(7L, "model", "download", 1L);
            assertTrue(zipNames(bytes).contains(dispatch ? "_页面制作款式1.png" : "_款式__测试-s1.png"));
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
                assertNotNull(zip.getNextEntry());
                assertArrayEquals(new byte[]{1, 2, 3}, zip.readAllBytes());
            }
            verify(storage).getFileContent(3L, "image.png");
            verifyNoMoreInteractions(storage);
        }
    }
    private void dispatchSource() {
        when(forms.getFormVersion(9L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                "{\"type\":\"ClothingTaskAssignment\",\"field\":\"review_result\"}")));
    }

    @Test void retouchDownloadsUseCurrentDispatchRatherThanGenerationOwners() throws Exception {
        when(assignments.isRetouchScoped(target)).thenReturn(true);
        when(assignments.retouchDownloadResult(target,7L,model,"review","review_result",false)).thenReturn(Map.of("styles",List.of(style("s2","CONFIRMED",List.of("https://registered/frozen.png")))));
        byte[] bytes=service.download(7L,"model","download",1L);
        String manifest=zipNames(bytes);
        assertTrue(manifest.contains("s2")); assertFalse(manifest.contains("s1"));
        assertTrue(manifest.contains("/未评价/"));
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
        verify(storage,times(1)).getFileContent(3L,"image.png");
    }
    @Test void retouchPrefersOwnTaskWhenOtherWorkersAppearFirst() throws Exception {
        Task other=mock(Task.class); when(other.getAssignee()).thenReturn("99");
        when(target.getAssignee()).thenReturn("7");
        when(query.list()).thenReturn(List.of(other,target));
        when(assignments.isRetouchScoped(target)).thenReturn(true);
        when(assignments.retouchDownloadResult(target,7L,model,"review","review_result",false)).thenReturn(Map.of("styles",List.of(style("s1","CONFIRMED",List.of("https://registered/frozen.png")))));
        assertTrue(service.download(7L,"model","download",1L).length>0);
        verify(assignments).retouchDownloadResult(target,7L,model,"review","review_result",false);
        verify(assignments,never()).isRetouchScoped(other);
    }
    @Test void invalidRetouchDispatchNeverFallsBackToGenerationOrReadsFiles() {
        when(assignments.isRetouchScoped(target)).thenReturn(true);
        when(assignments.retouchDownloadResult(target,7L,model,"review","review_result",false))
                .thenThrow(new ServiceException(400,"修图分发批次已失效"));
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
        verifyNoInteractions(files,storage);
    }
    @Test void allRetouchDownloadsStillValidateManagerAndCurrentBatch() throws Exception {
        config.setDownloadScope("ALL");
        model=ClothingNodePageConfigTest.model("retouch",config);
        var review=new UserTask(); review.setId("review"); model.getMainProcess().addFlowElement(review);
        var flow=new SequenceFlow(); flow.setSourceFlowElement(review);
        ((FlowNode)model.getMainProcess().getFlowElement("retouch")).getIncomingFlows().add(flow);
        when(repository.getBpmnModel("def")).thenReturn(model);
        when(assignments.isRetouchScoped(target)).thenReturn(true);
        when(assignments.retouchDownloadResult(target,7L,model,"review","review_result",true)).thenReturn(Map.of("styles",List.of(style("s2","CONFIRMED",List.of("https://registered/frozen.png")))));
        String manifest=zipNames(service.download(7L,"model","download",1L));
        assertTrue(manifest.contains("s2")); assertFalse(manifest.contains("s1"));
        verify(tasks).validateManagerAccess(7L,1L);
        verify(assignments,never()).assignedStyleIds(anyString(),anyLong(),anySet());
    }
    private static String zipNames(byte[] bytes) throws Exception {
        List<String> names=new ArrayList<>();
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8)) {
            java.util.zip.ZipEntry entry;
            while((entry=zip.getNextEntry())!=null) names.add(entry.getName());
        }
        return String.join("\n",names);
    }
    @Test void downloadsOnlyAssignedApprovedSelectionWithSafeZipPaths() throws Exception {
        byte[] bytes=service.download(7L,"model","download",1L);
        List<String> entries=new ArrayList<>();
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8)) {
            java.util.zip.ZipEntry entry;
            while((entry=zip.getNextEntry())!=null) { entries.add(entry.getName()); assertFalse(entry.getName().contains("..")); }
        }
        assertEquals(2,entries.size()); assertTrue(entries.contains("manifest.json"));
        verify(storage,times(1)).getFileContent(3L,"image.png");
        verify(tasks,never()).validateManagerAccess(anyLong(),anyLong());
    }
    @Test void queryPermissionAloneCannotDownload() {
        page.setCanDownload(false);
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verifyNoInteractions(storage,snapshots);
    }
    @Test void frozenTaskCanStillDownloadApprovedImages() throws Exception {
        when(pages.validateDownloadTask(7L,page,1L)).thenReturn(new ClothingTaskRespVO().setProcessInstanceId("p").setFrozen(true));
        assertTrue(service.download(7L,"model","download",1L).length>0);
    }
    @Test void existingSnapshotCanBeDownloadedAfterRejection() throws Exception {
        when(source.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,BpmTaskStatusEnum.REJECT.getStatus()));
        assertTrue(service.download(7L,"model","download",1L).length > 0);
    }
    @Test void returningUpstreamKeepsExistingSnapshotDownloadable() throws Exception {
        var rerun=mock(HistoricTaskInstance.class); when(rerun.getTaskDefinitionKey()).thenReturn("review");
        when(rerun.getCreateTime()).thenReturn(new Date(300));
        when(historic.list()).thenReturn(List.of(source,rerun));
        assertTrue(service.download(7L,"model","download",1L).length > 0);
    }
    @Test void allStylesRequireManagerDataScope() throws Exception {
        config.setDownloadScope("ALL"); model=ClothingNodePageConfigTest.model("retouch",config);
        var review=new UserTask(); review.setId("review"); model.getMainProcess().addFlowElement(review);
        var flow=new SequenceFlow(); flow.setSourceFlowElement(review);
        ((FlowNode)model.getMainProcess().getFlowElement("retouch")).getIncomingFlows().add(flow);
        when(repository.getBpmnModel("def")).thenReturn(model);
        doThrow(new ServiceException(999,"无管理权限")).when(tasks).validateManagerAccess(7L,1L);
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verifyNoInteractions(storage);
    }
    @Test void cannotFetchArbitraryUnregisteredUrl() {
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        assertThrows(ServiceException.class,()->service.download(7L,"model","download",1L));
        verifyNoInteractions(storage);
    }
    @Test void latestRegistrationStillRequiresSafeImageType() {
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setType("application/pdf").setSize(3L));
        assertThrows(ServiceException.class, () -> service.download(7L, "model", "download", 1L));
        verifyNoInteractions(storage);
    }
    @Test void originalImageSizeIsNotLimited() throws Exception {
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setType("image/png").setSize(20L * 1024 * 1024 + 1));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
    }
    @Test void emptyScopeIsNotTreatedAsFullAccess() {
        assertTrue(ClothingNodePageDownloadService.approvedImages(Map.of("styles",List.of(style("s1","CONFIRMED",List.of("one")))),Set.of()).isEmpty());
        assertThrows(ServiceException.class,()->ClothingNodePageDownloadService.approvedImages(Map.of("styles",List.of(style("s1","PENDING",List.of("one")))),null));
    }
    @Test void retouchReviewAdapterExportsOnlyApprovedSnapshotResults() {
        var result=ClothingNodePageDownloadService.approvedRetouchImages(Map.of("items",List.of(
                Map.of("styleId","s1","styleName","款式1","retouchedImages",List.of("one","one")),
                Map.of("styleId","s2","retouchedImages",List.of("two")))),Set.of("s1"));
        assertEquals(1,result.size()); assertEquals("one",result.get(0).url());
    }
    @Test void invalidDownloadSourceIsRejectedButEarlyCompletionIsAllowed() {
        config.setDownloadNodeKey("retouch");
        assertThrows(ServiceException.class,()->ClothingNodePageDownloadService.validateSource(model,"retouch",config));
        config.setDownloadNodeKey("review");
        var loop = new MultiInstanceLoopCharacteristics(); loop.setSequential(true);
        loop.setCompletionCondition("${nrOfCompletedInstances>0}");
        ((UserTask)model.getMainProcess().getFlowElement("review")).setLoopCharacteristics(loop);
        assertDoesNotThrow(()->ClothingNodePageDownloadService.validateSource(model,"retouch",config));
    }
    private void orReviewSource() {
        var loop = new MultiInstanceLoopCharacteristics(); loop.setCompletionCondition("${nrOfCompletedInstances>0}");
        ((UserTask) model.getMainProcess().getFlowElement("review")).setLoopCharacteristics(loop);
        snapshots.selectByTaskId("review-task").setOutputRefsJson(Map.of(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF,
                Map.of("executionId", "round", "instanceCount", 2)));
        when(target.getCreateTime()).thenReturn(new Date(220));
    }
    @Test void orReviewIgnoresLaterCanceledPeerButDownloadsApprovedSnapshot() throws Exception {
        orReviewSource();
        var canceled = mock(HistoricTaskInstance.class);
        when(canceled.getId()).thenReturn("canceled-peer"); when(canceled.getTaskDefinitionKey()).thenReturn("review");
        when(canceled.getCreateTime()).thenReturn(new Date(100)); when(canceled.getEndTime()).thenReturn(new Date(210));
        when(canceled.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,
                BpmTaskStatusEnum.CANCEL.getStatus()));
        when(historic.list()).thenReturn(List.of(source, canceled));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
        verify(snapshots).selectByTaskId("canceled-peer");
    }
    @Test void orReviewCanDownloadExistingSnapshotAfterANewerRejection() throws Exception {
        orReviewSource();
        var rejected = mock(HistoricTaskInstance.class);
        when(rejected.getTaskDefinitionKey()).thenReturn("review");
        when(rejected.getCreateTime()).thenReturn(new Date(205)); when(rejected.getEndTime()).thenReturn(new Date(210));
        when(rejected.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,
                BpmTaskStatusEnum.REJECT.getStatus()));
        when(historic.list()).thenReturn(List.of(source, rejected));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
    }
    @Test void orReviewCanDownloadExistingSnapshotWhenANewRoundWasCanceled() throws Exception {
        orReviewSource();
        var canceled = mock(HistoricTaskInstance.class);
        when(canceled.getTaskDefinitionKey()).thenReturn("review"); when(canceled.getCreateTime()).thenReturn(new Date(205));
        when(canceled.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,
                BpmTaskStatusEnum.CANCEL.getStatus()));
        when(historic.list()).thenReturn(List.of(source, canceled));
        assertTrue(service.download(7L, "model", "download", 1L).length > 0);
    }
    @Test void anyMultiInstanceCompletionConditionCanBePublished() {
        for (String condition : List.of("", "${ nrOfCompletedInstances >= nrOfInstances }",
                "${nrOfCompletedInstances==nrOfInstances}", "${nrOfCompletedInstances/nrOfInstances>=1}",
                "${ nrOfCompletedInstances/nrOfInstances >= 1.0 }", "${nrOfCompletedInstances/nrOfInstances>=0.6}",
                "${nrOfCompletedInstances>0}")) {
            for (boolean sequential : List.of(true, false)) {
                var loop = new MultiInstanceLoopCharacteristics(); loop.setSequential(sequential);
                loop.setCompletionCondition(condition);
                ((UserTask) model.getMainProcess().getFlowElement("review")).setLoopCharacteristics(loop);
                assertDoesNotThrow(() -> ClothingNodePageDownloadService.validateSource(model, "retouch", config));
            }
        }
    }

}
