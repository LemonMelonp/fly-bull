package cn.iocoder.yudao.module.clothing.service.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.launchnode.ClothingLaunchNodeDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.launchnode.ClothingLaunchNodeMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO.ImportImage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingLaunchNodeImportTest {

    @InjectMocks private ClothingLaunchNodeServiceImpl service;
    @Mock private ClothingLaunchNodeMapper launchNodeMapper;
    @Mock private ClothingTaskMapper taskMapper;
    @Mock private ClothingTaskService taskService;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private FileApi fileApi;
    @Mock private AdminUserApi adminUserApi;
    private AutoCloseable mocks;
    private ClothingTaskDO inserted;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "clock", java.time.Clock.fixed(
                java.time.Instant.parse("2026-10-20T04:00:00Z"), java.time.ZoneId.of("Asia/Shanghai")));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(taskMapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            inserted = invocation.getArgument(0);
            inserted.setId(1L);
            return 1;
        });
        when(taskService.getPlanNodes()).thenReturn(List.of(
                Map.of("nodeKey", "styling_dispatch", "nodeName", "AI搭配方案任务分配"),
                Map.of("nodeKey", "styling_review", "nodeName", "AI搭配方案审核"),
                Map.of("nodeKey", "action_image_review", "nodeName", "AI图片审核任务(动作图)"),
                Map.of("nodeKey", "action_image_generate", "nodeName", "AI图片生成任务(动作图)"),
                Map.of("nodeKey", "retouch_review", "nodeName", "修图审核"),
                Map.of("nodeKey", "page_review", "nodeName", "页面审核"),
                Map.of("nodeKey", "listing", "nodeName", "上新")));
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
        } finally {
            mocks.close();
        }
    }

    @Test
    void savesSameMappedDatesToImportRecordAndTaskAsDraftWithoutStartingProcess() {
        var response = service.importLaunchNodeList(7L, List.of(row()), request());
        assertEquals(List.of("JJG1"), response.getCreateStyleNos());
        assertTrue(response.getFailureStyleNos().isEmpty());
        var record = ArgumentCaptor.forClass(ClothingLaunchNodeDO.class);
        verify(launchNodeMapper).insert(record.capture());
        assertEquals(row().getListingTime(), record.getValue().getListingTime());
        assertEquals(row().getListingTime(), inserted.getListingTime());
        assertEquals(row().getProductDeadline(), inserted.getProductDeadline());
        assertEquals("毛绒外套", inserted.getCategoryName());
        assertEquals("DRAFT", inserted.getBusinessStatus());
        assertFalse(inserted.getFrozen());
        assertNull(inserted.getProcessInstanceId());
        assertNull(inserted.getProcessStartTime());
        verify(transactionManager).commit(any());
    }

    @Test
    void mixedValidAndInvalidRowsCommitOnlyValidDraftWithoutStartingProcess() {
        var invalid = row();
        invalid.setStyleNo("JJG2");
        invalid.setDevelopmentSeason("");
        var response = service.importLaunchNodeList(7L, List.of(row(), invalid), request());
        assertEquals(List.of("JJG1"), response.getCreateStyleNos());
        assertTrue(response.getUpdateStyleNos().isEmpty());
        assertEquals(1, response.getFailureStyleNos().size());
        assertTrue(response.getFailureStyleNos().get("JJG2").contains("开发年份季节"));
        assertEquals("DRAFT", inserted.getBusinessStatus());
        assertNull(inserted.getProcessInstanceId());
        assertNull(inserted.getProcessStartTime());
        verify(taskMapper).insert(any(ClothingTaskDO.class));
        verify(transactionManager).commit(any());
    }

    @Test
    void runningTaskCannotBeOverwrittenOrStartedAgain() {
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(new ClothingTaskDO().setBusinessStatus("RUNNING")));
        var response = service.importLaunchNodeList(7L, List.of(row()), request());
        assertTrue(response.getFailureStyleNos().containsKey("JJG1"));
        verify(launchNodeMapper, never()).insert(any(ClothingLaunchNodeDO.class));
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));
        verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
    }

    @Test
    void missingDevelopmentSeasonReportsRowFailureBeforeAnyWrite() {
        var row = row();
        row.setDevelopmentSeason("");
        var response = service.importLaunchNodeList(7L, List.of(row), request());
        assertTrue(response.getFailureStyleNos().get("JJG1").contains("开发年份季节"));
        verifyNoInteractions(launchNodeMapper, fileApi);
        verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));
    }

    @Test
    void previewShowsCurrentNodesImagesAndMissingDatesWithoutWritingOrStarting() {
        var row = row();
        row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 28, 0, 0),
                "retouch_review", LocalDateTime.of(2026, 11, 11, 0, 0)));
        row.setImageFiles(Map.of("images", List.of(new ImportImage("photo.png", "image/png", new byte[]{1, 2}))));
        var result = service.preview(7L, List.of(row), request());
        assertEquals(1, result.getValidCount());
        var preview = result.getRows().get(0);
        assertEquals(1, preview.getImageCount());
        assertEquals(7, preview.getNodePlans().size());
        assertEquals("2026-10-21 23:59:59", preview.getNodePlans().get(0).get("endTime"));
        assertEquals("2026-10-28 23:59:59", preview.getNodePlans().get(1).get("endTime"));
        assertNull(preview.getNodePlans().get(3).get("endTime"));
        assertEquals("2026-10-21 00:00:00", preview.getNodePlans().get(1).get("startTime"));
        assertFalse(preview.getWarnings().isEmpty());
        verifyNoInteractions(fileApi, transactionManager);
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));
        verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
    }

    @Test
    void previewAndImportBothFillDispatchFromReviewDateThroughNextDay() {
        when(taskService.getPlanNodes()).thenReturn(List.of(
                Map.of("nodeKey", "styling_review", "nodeName", "AI搭配方案审核"),
                Map.of("nodeKey", "image_dispatch", "nodeName", "AI图片生成任务分发")));
        var row = row();
        row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 28, 0, 0)));
        var preview = service.preview(7L, List.of(row), request());
        assertEquals("2026-10-28 00:00:00", preview.getRows().get(0).getNodePlans().get(1).get("startTime"));
        assertEquals("2026-10-29 23:59:59", preview.getRows().get(0).getNodePlans().get(1).get("endTime"));
        service.importLaunchNodeList(7L, List.of(row), request());
        assertEquals(preview.getRows().get(0).getNodePlans(), inserted.getNodePlans());

        var old = new ClothingTaskDO().setBusinessStatus("DRAFT").setNodePlans(List.of(
                Map.of("nodeKey", "image_dispatch", "nodeName", "AI图片生成任务分发",
                        "startTime", "2026-11-01 09:00:00", "endTime", "2026-11-01 17:00:00")));
        old.setCreator("7");
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
        var kept = service.preview(7L, List.of(row), request()).getRows().get(0).getNodePlans();
        assertEquals("2026-11-01 09:00:00", kept.get(0).get("startTime"));
    }

    @Test
    void previewPreservesExistingManualPlanEvenWhenSourceDatesChange() {
        var old = new ClothingTaskDO().setBusinessStatus("DRAFT")
                .setNodePlans(List.of(Map.of("nodeKey", "styling_review", "nodeName", "AI搭配方案审核",
                        "startTime", "2026-10-20 00:00:00", "endTime", "2026-10-27 00:00:00")));
        old.setCreator("7");
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
        var valid = row();
        valid.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 28, 0, 0)));
        var preview = service.preview(7L, List.of(valid), request());
        assertEquals(1, preview.getValidCount());
        var plan = preview.getRows().get(0).getNodePlans().get(0);
        assertEquals("2026-10-20 00:00:00", plan.get("startTime"));
        assertEquals("2026-10-27 00:00:00", plan.get("endTime"));

        var invalid = row();
        invalid.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 19, 0, 0)));
        var rejected = service.preview(7L, List.of(invalid), request());
        assertEquals(1, rejected.getValidCount());
        assertEquals(plan, rejected.getRows().get(0).getNodePlans().get(0));
        verifyNoInteractions(fileApi, transactionManager);
        verify(taskMapper, never()).updateById(any(ClothingTaskDO.class));
    }

    @Test
    void storesUploadedImagesAndExtensionsAlongsideCurrentNodePlans() {
        var row = row();
        row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 28, 0, 0)));
        row.setExtension(Map.of("model", "AI-100女童", "season", "春款"));
        row.setImageFiles(Map.of("images", List.of(new ImportImage("photo.png", "image/png", new byte[]{1, 2})),
                "matchingReference", List.of(new ImportImage("match.png", "image/png", new byte[]{3, 4}))));
        when(fileApi.createFile(any(byte[].class), eq("photo.png"), eq("clothing/task"), eq("image/png")))
                .thenReturn("https://files.test/photo.png");
        when(fileApi.createFile(any(byte[].class), eq("match.png"), eq("clothing/task"), eq("image/png")))
                .thenReturn("https://files.test/match.png");
        var result = service.importLaunchNodeList(7L, List.of(row), request());
        assertTrue(result.getFailureStyleNos().isEmpty());
        assertEquals(List.of("https://files.test/photo.png"), inserted.getImages());
        assertEquals(List.of("https://files.test/match.png"), inserted.getExtension().get("matchingReference"));
        assertEquals("AI-100女童", inserted.getExtension().get("model"));
        assertEquals("2026-10-28 23:59:59", inserted.getNodePlans().get(1).get("endTime"));
        assertEquals("2026-10-21 00:00:00", inserted.getNodePlans().get(1).get("startTime"));
    }

    @Test
    void updateRequiresOptInEvenWhenOnlyTaskExistsAndMergesDraftData() {
        var old = new ClothingTaskDO().setId(9L).setStyleNo("JJG1").setBusinessStatus("DRAFT")
                .setExtension(Map.of("keep", "原资料", "model", "旧模特"))
                .setNodePlans(List.of(Map.of("nodeKey", "styling_review", "nodeName", "AI搭配方案审核",
                        "startTime", "2026-10-20 00:00:00", "endTime", "2026-10-27 00:00:00")));
        old.setCreator("7");
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
        var noUpdate = ClothingLaunchNodeImportReqVO.builder().updateSupport(false).build();
        assertEquals(List.of("JJG1"), service.importLaunchNodeList(7L, List.of(row()), noUpdate).getCreateStyleNos());
        assertFalse(inserted.getExtension().containsKey("keep"));
        verifyNoInteractions(fileApi);
        var row = row();
        row.setExtension(Map.of("model", "新模特"));
        row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 28, 0, 0)));
        var result = service.importLaunchNodeList(7L, List.of(row), request());
        assertEquals(List.of("JJG1"), result.getUpdateStyleNos());
        var saved = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(taskMapper).updateById(saved.capture());
        assertEquals("原资料", saved.getValue().getExtension().get("keep"));
        assertEquals("新模特", saved.getValue().getExtension().get("model"));
        assertNull(saved.getValue().getImages()); // 未提供图片，不覆盖已有图片。
        assertEquals("2026-10-20 00:00:00", saved.getValue().getNodePlans().get(0).get("startTime"));
        assertEquals("2026-10-27 00:00:00", saved.getValue().getNodePlans().get(0).get("endTime"));
    }

    @Test
    void defaultImportAlwaysAppendsNewRecordLinkedToItsTask() {
        var noUpdate = ClothingLaunchNodeImportReqVO.builder().updateSupport(false).build();
        var preview = service.preview(7L, List.of(row()), noUpdate);
        assertEquals(1, preview.getValidCount());
        assertTrue(preview.getRows().get(0).getErrors().isEmpty());
        verifyNoInteractions(transactionManager, fileApi);
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));

        var result = service.importLaunchNodeList(7L, List.of(row()), noUpdate);
        assertEquals(List.of("JJG1"), result.getCreateStyleNos());
        assertTrue(result.getUpdateStyleNos().isEmpty());
        assertTrue(result.getFailureStyleNos().isEmpty());
        verify(taskMapper).insert(any(ClothingTaskDO.class));
        var record = ArgumentCaptor.forClass(ClothingLaunchNodeDO.class);
        verify(launchNodeMapper).insert(record.capture());
        assertNull(record.getValue().getId());
        assertEquals(inserted.getId(), record.getValue().getExtension().get("taskId"));
        verify(launchNodeMapper, never()).updateById(any(ClothingLaunchNodeDO.class));
        assertEquals("DRAFT", inserted.getBusinessStatus());
        assertNull(inserted.getProcessInstanceId());
    }

    @Test
    void existingRunningTaskDoesNotBlockNewIndependentImport() {
        var old = new ClothingTaskDO().setId(9L).setStyleNo("JJG1").setBusinessStatus("RUNNING")
                .setProcessInstanceId("old-process").setExtension(Map.of("keep", "旧资料"));
        old.setCreator("8");
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
        var noUpdate = ClothingLaunchNodeImportReqVO.builder().updateSupport(false).build();
        assertEquals(1, service.preview(7L, List.of(row()), noUpdate).getValidCount());
        var result = service.importLaunchNodeList(7L, List.of(row()), noUpdate);
        assertEquals(List.of("JJG1"), result.getCreateStyleNos());
        assertTrue(result.getFailureStyleNos().isEmpty());
        assertEquals("DRAFT", inserted.getBusinessStatus());
        assertNull(inserted.getProcessInstanceId());
        assertFalse(inserted.getExtension().containsKey("keep"));
        verify(taskMapper, never()).updateById(any(ClothingTaskDO.class));
        verify(launchNodeMapper).insert(any(ClothingLaunchNodeDO.class));
        verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
    }

    @Test
    void duplicateRowsCreateSeparateTasksAndImportRecordsByDefault() {
        var noUpdate = ClothingLaunchNodeImportReqVO.builder().updateSupport(false).build();
        var first = row();
        first.setDevelopmentSeason("2027春");
        var second = row();
        second.setDevelopmentSeason("2027夏");
        second.setMainPlatform("抖音");
        second.setVisualLevel("SA");
        assertEquals(2, service.preview(7L, List.of(first, second), noUpdate).getValidCount());
        when(taskMapper.insert(any(ClothingTaskDO.class))).thenAnswer(invocation -> {
            var task = invocation.<ClothingTaskDO>getArgument(0);
            task.setId(task.getDevelopmentSeason().equals("2027春") ? 11L : 12L);
            return 1;
        });
        var result = service.importLaunchNodeList(7L, List.of(first, second), noUpdate);
        assertEquals(List.of("JJG1", "JJG1"), result.getCreateStyleNos());
        assertTrue(result.getFailureStyleNos().isEmpty());
        var tasks = ArgumentCaptor.forClass(ClothingTaskDO.class);
        verify(taskMapper, times(2)).insert(tasks.capture());
        assertEquals(List.of(11L, 12L), tasks.getAllValues().stream().map(ClothingTaskDO::getId).toList());
        assertEquals("抖音", tasks.getAllValues().get(1).getMainPlatform());
        assertEquals("SA", tasks.getAllValues().get(1).getVisualLevel());
        var records = ArgumentCaptor.forClass(ClothingLaunchNodeDO.class);
        verify(launchNodeMapper, times(2)).insert(records.capture());
        assertEquals(List.of(11L, 12L), records.getAllValues().stream().map(record -> record.getExtension().get("taskId")).toList());
        verify(taskMapper, never()).updateById(any(ClothingTaskDO.class));
        verify(launchNodeMapper, never()).updateById(any(ClothingLaunchNodeDO.class));
    }

    @Test
    void duplicateRowsAreRejectedBeforeAnyWrite() {
        var result = service.importLaunchNodeList(7L, List.of(row(), row()), request());
        assertTrue(result.getCreateStyleNos().isEmpty());
        assertTrue(result.getFailureStyleNos().get("JJG1").contains("款号重复"));
        verifyNoInteractions(transactionManager, fileApi, launchNodeMapper);
    }

    @Test
    void updatingAmbiguousStyleNoRequiresChoosingTaskByIdInsteadOfOverwriting() {
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(
                new ClothingTaskDO().setId(1L).setBusinessStatus("DRAFT"),
                new ClothingTaskDO().setId(2L).setBusinessStatus("DRAFT")));
        var preview = service.preview(7L, List.of(row()), request());
        assertEquals(0, preview.getValidCount());
        assertTrue(preview.getRows().get(0).getErrors().get(0).contains("存在多条任务"));
        var result = service.importLaunchNodeList(7L, List.of(row()), request());
        assertTrue(result.getFailureStyleNos().get("JJG1").contains("任务编号"));
        assertTrue(result.getCreateStyleNos().isEmpty());
        assertTrue(result.getUpdateStyleNos().isEmpty());
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));
        verify(taskMapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(launchNodeMapper, fileApi);
    }

    @Test
    void updatingAnotherUsersDraftIsStillForbidden() {
        var old = new ClothingTaskDO().setId(9L).setBusinessStatus("DRAFT");
        old.setCreator("8");
        when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
        assertEquals(0, service.preview(7L, List.of(row()), request()).getValidCount());
        var result = service.importLaunchNodeList(7L, List.of(row()), request());
        assertFalse(result.getFailureStyleNos().isEmpty());
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));
        verify(taskMapper, never()).updateById(any(ClothingTaskDO.class));
        verifyNoInteractions(launchNodeMapper, fileApi);
    }

    @Test
    void rollsBackWholeRowWhenSecondBusinessWriteFails() {
        doThrow(new IllegalStateException("数据库写入失败")).when(launchNodeMapper).insert(any(ClothingLaunchNodeDO.class));
        var result = service.importLaunchNodeList(7L, List.of(row()), request());
        assertTrue(result.getCreateStyleNos().isEmpty());
        assertTrue(result.getFailureStyleNos().get("JJG1").contains("数据库写入失败"));
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verify(taskService, never()).startExistingTaskProcess(anyLong(), anyLong());
    }

    @Test
    void previewAndImportKeepEachStylesFieldsAndApplyOnlyFixedBlankDefaults() {
        var first = row();
        first.setStyleNo("STYLE1");
        first.setDevelopmentSeason("2027春");
        first.setMainPlatform("抖音");
        first.setVisualLevel("SA");
        var second = row();
        second.setStyleNo("STYLE2");
        second.setDevelopmentSeason("2027夏");
        second.setMainPlatform("  ");
        second.setVisualLevel(null);
        var third = row();
        third.setStyleNo("STYLE3");
        third.setDevelopmentSeason("2027冬");
        third.setMainPlatform(null);
        third.setVisualLevel("S");
        var rows = List.of(first, second, third);
        var request = request();
        request.setDefaultDevelopmentSeason("错误批次季节");
        request.setDefaultMainPlatform("错误批次平台");
        request.setDefaultVisualLevel("SA");

        var preview = service.preview(7L, rows, request);
        assertEquals(3, preview.getValidCount());
        assertEquals(List.of("2027春", "2027夏", "2027冬"), preview.getRows().stream().map(item -> item.getDevelopmentSeason()).toList());
        assertEquals(List.of("抖音", "天猫唯品", "天猫唯品"), preview.getRows().stream().map(item -> item.getMainPlatform()).toList());
        assertEquals(List.of("SA", "NORMAL", "S"), preview.getRows().stream().map(item -> item.getVisualLevel()).toList());
        verify(taskMapper, never()).insert(any(ClothingTaskDO.class));

        var result = service.importLaunchNodeList(7L, rows, request);
        assertEquals(List.of("STYLE1", "STYLE2", "STYLE3"), result.getCreateStyleNos());
        assertTrue(result.getFailureStyleNos().isEmpty());
        var tasks = ArgumentCaptor.forClass(ClothingTaskDO.class);
        var records = ArgumentCaptor.forClass(ClothingLaunchNodeDO.class);
        verify(taskMapper, times(3)).insert(tasks.capture());
        verify(launchNodeMapper, times(3)).insert(records.capture());
        for (int i = 0; i < rows.size(); i++) {
            var expected = preview.getRows().get(i);
            var task = tasks.getAllValues().get(i);
            var record = records.getAllValues().get(i);
            assertEquals(expected.getStyleNo(), task.getStyleNo());
            assertEquals(expected.getDevelopmentSeason(), task.getDevelopmentSeason());
            assertEquals(expected.getMainPlatform(), task.getMainPlatform());
            assertEquals(expected.getVisualLevel(), task.getVisualLevel());
            assertEquals(expected.getStyleNo(), record.getStyleNo());
            assertEquals(expected.getDevelopmentSeason(), record.getDevelopmentSeason());
            assertEquals(expected.getMainPlatform(), record.getMainPlatform());
            assertEquals(expected.getVisualLevel(), record.getVisualLevel());
        }
    }

    @Test
    void missingSeasonStillRequiresThatStylesExcelCellInsteadOfBatchFallback() {
        var missing = row();
        missing.setDevelopmentSeason(" ");
        var request = request();
        request.setDefaultDevelopmentSeason("错误批次季节");
        var preview = service.preview(7L, List.of(missing), request);
        assertEquals(0, preview.getValidCount());
        assertTrue(preview.getRows().get(0).getErrors().stream().anyMatch(error -> error.contains("开发年份季节")));
        assertTrue(preview.getRows().get(0).getErrors().stream().noneMatch(error -> error.contains("批次补充值")));
    }

    @Test
    void rejectsStalePreviewDateBeforeReadingModelOrWritingAnything() {
        var request = request();
        request.setPreviewDate(java.time.LocalDate.of(2026, 10, 19));
        var error = assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                () -> service.importLaunchNodeList(7L, List.of(row()), request));
        assertTrue(error.getMessage().contains("重新解析预览"));
        verifyNoInteractions(transactionManager, fileApi, taskMapper, launchNodeMapper);
        verify(taskService, never()).getPlanNodes();
    }

    @Test
    void reversedDatesFailOnlyTheirRowBeforeUploadingImages() {
        var invalid = row();
        invalid.setStyleNo("BAD");
        // 真正阶段倒挂：动作图截止早于 AI 方案截止，不能因允许补录而放行。
        invalid.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 19, 0, 0),
            "action_image_review", LocalDateTime.of(2026, 10, 18, 0, 0)));
        invalid.setImageFiles(Map.of("images", List.of(new ImportImage("bad.png", "image/png", new byte[]{1}))));
        var valid = row();
        valid.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 19, 0, 0)));
        var preview = service.preview(7L, List.of(invalid, valid), request());
        assertEquals(java.time.LocalDate.of(2026, 10, 20), preview.getImportDate());
        assertEquals(1, preview.getValidCount());
        assertTrue(preview.getRows().get(0).getErrors().stream().anyMatch(e -> e.contains("早于开始时间")));
        var request = request();
        request.setPreviewDate(preview.getImportDate());
        var result = service.importLaunchNodeList(7L, List.of(invalid, valid), request);
        assertEquals(List.of("JJG1"), result.getCreateStyleNos());
        assertTrue(result.getFailureStyleNos().get("BAD").contains("AI图片审核任务(动作图)"));
        assertEquals("2026-10-19 00:00:00", inserted.getNodePlans().get(1).get("startTime"));
        assertEquals("2026-10-19 23:59:59", inserted.getNodePlans().get(1).get("endTime"));
        assertEquals(preview.getRows().get(1).getNodePlans(), inserted.getNodePlans());
        verifyNoInteractions(fileApi);
        verify(taskMapper, times(1)).insert(any(ClothingTaskDO.class));
    }

    @Test
    void todayDeadlinePreviewAndImportKeepOriginalEnd() {
        var row = row();
        row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 20, 12, 0)));
        var preview = service.preview(7L, List.of(row), request());
        assertEquals(1, preview.getValidCount());
        var result = service.importLaunchNodeList(7L, List.of(row), request());
        assertEquals(List.of("JJG1"), result.getCreateStyleNos());
        assertTrue(result.getFailureStyleNos().isEmpty());
        assertEquals(preview.getRows().get(0).getNodePlans(), inserted.getNodePlans());
        assertEquals("2026-10-20 00:00:00", inserted.getNodePlans().get(1).get("startTime"));
        assertEquals("2026-10-20 23:59:59", inserted.getNodePlans().get(1).get("endTime"));
        verifyNoInteractions(fileApi);
    }

    @Test
    void overdueUpdateFillsEmptyPlansButPreservesAnyManualEndpoint() {
        // 无计划、完整手工计划、仅有一端的手工计划都走真实预览与更新路径。
        for (var manual : List.<Map<String, Object>>of(Map.of(),
                Map.of("startTime", "2026-10-01 09:00:00", "endTime", "2026-10-02 17:00:00"),
                Map.of("startTime", "2026-10-22 09:00:00"),
                Map.of("endTime", "2026-10-02 17:00:00"))) {
            var plan = new java.util.LinkedHashMap<String, Object>(manual);
            plan.put("nodeKey", "styling_review");
            plan.put("nodeName", "AI搭配方案审核");
            var old = new ClothingTaskDO().setId(9L).setBusinessStatus("DRAFT").setNodePlans(List.of(plan));
            old.setCreator("7");
            when(taskMapper.selectStyleNoMatches("JJG1")).thenReturn(List.of(old));
            var row = row();
            row.setPlanDates(Map.of("styling_review", LocalDateTime.of(2026, 10, 19, 0, 0)));
            var preview = service.preview(7L, List.of(row), request());
            assertEquals(1, preview.getValidCount());
            var result = service.importLaunchNodeList(7L, List.of(row), request());
            assertEquals(List.of("JJG1"), result.getUpdateStyleNos());
            assertTrue(result.getFailureStyleNos().isEmpty());
            var saved = ArgumentCaptor.forClass(ClothingTaskDO.class);
            verify(taskMapper).updateById(saved.capture());
            assertEquals(preview.getRows().get(0).getNodePlans(), saved.getValue().getNodePlans());
            var actual = saved.getValue().getNodePlans().get(0);
            assertEquals(manual.isEmpty() ? "2026-10-19 00:00:00" : manual.get("startTime"), actual.get("startTime"));
            assertEquals(manual.isEmpty() ? "2026-10-19 23:59:59" : manual.get("endTime"), actual.get("endTime"));
            clearInvocations(taskMapper);
        }
        verifyNoInteractions(fileApi);
    }

    @Test
    void listingPreviewAndSavedPlanEndOnExcelLinkDateWithoutAddingADay() {
        when(taskService.getPlanNodes()).thenReturn(List.of(
                Map.of("nodeKey", "Activity_listing", "nodeName", "上新")));
        var row = row();
        row.setListingTime(LocalDateTime.of(2026, 12, 7, 0, 0));
        row.setPlanDates(Map.of("page_review", LocalDateTime.of(2026, 11, 29, 0, 0),
                "listing", LocalDateTime.of(2026, 11, 30, 12, 30)));
        var preview = service.preview(7L, List.of(row), request());
        assertEquals(1, preview.getValidCount());
        var plan = preview.getRows().get(0).getNodePlans().get(0);
        assertEquals("2026-11-30 00:00:00", plan.get("startTime"));
        assertEquals("2026-11-30 23:59:59", plan.get("endTime"));
        var result = service.importLaunchNodeList(7L, List.of(row), request());
        assertTrue(result.getFailureStyleNos().isEmpty());
        assertEquals(plan, inserted.getNodePlans().get(0));
        assertEquals(LocalDateTime.of(2026, 12, 7, 0, 0), inserted.getListingTime());
    }

    private ClothingLaunchNodeImportExcelVO row() {
        return ClothingLaunchNodeImportExcelVO.builder().styleNo(" JJG1 ")
                .developmentSeason("2026秋冬").categoryName("毛绒外套")
                .visualLevel("S").mainPlatform("天猫")
                .listingTime(LocalDateTime.of(2026, 10, 16, 0, 0))
                .productDeadline(LocalDateTime.of(2026, 10, 17, 0, 0)).build();
    }

    private ClothingLaunchNodeImportReqVO request() {
        return ClothingLaunchNodeImportReqVO.builder().updateSupport(true).build();
    }
}
