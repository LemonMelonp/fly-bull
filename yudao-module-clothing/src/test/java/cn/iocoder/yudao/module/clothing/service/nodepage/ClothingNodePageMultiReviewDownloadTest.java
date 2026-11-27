package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskActionStateMapper;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskNodeSnapshotMapper;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskActionServiceImpl;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.service.file.FileService;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 真实 Flowable 引擎验证：跨过分发节点后，可见用户即可下载本轮冻结的审核成果。 */
class ClothingNodePageMultiReviewDownloadTest {
    static ProcessEngine engine;
    ClothingNodePageDownloadService downloads;
    BpmTaskActionServiceImpl actions;
    BpmTaskNodeSnapshotMapper mapper;
    BpmStyleAssignmentService assignments;
    FileMapper files;
    FileService storage;
    BpmFormVersionDO form;
    final Map<String, BpmTaskNodeSnapshotDO> snapshots = new LinkedHashMap<>();
    String deployment, instance;
    static final String FROZEN_URL = "https://registered/frozen-selection.png";

    @BeforeAll static void startEngine() {
        var config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:review_download_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
    }
    @AfterAll static void closeEngine() { if (engine != null) engine.close(); }
    @AfterEach void cleanup() {
        if (deployment != null) engine.getRepositoryService().deleteDeployment(deployment, true);
    }
    @BeforeEach void setup() throws Exception {
        downloads = new ClothingNodePageDownloadService(); actions = new BpmTaskActionServiceImpl();
        ReflectionTestUtils.setField(downloads, "evaluationService",
            mock(cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService.class));
        mapper = mock(BpmTaskNodeSnapshotMapper.class);
        when(mapper.selectByTaskId(anyString())).thenAnswer(inv -> snapshots.get(inv.getArgument(0)));
        doAnswer(inv -> { BpmTaskNodeSnapshotDO snapshot = inv.getArgument(0); snapshots.put(snapshot.getTaskId(), snapshot); return 1; })
                .when(mapper).insert(any(BpmTaskNodeSnapshotDO.class));
        ReflectionTestUtils.setField(actions, "snapshotMapper", mapper);
        ReflectionTestUtils.setField(actions, "runtimeService", engine.getRuntimeService());
        var states = mock(BpmTaskActionStateMapper.class);
        when(states.selectListByTaskId(anyString())).thenReturn(List.of());
        ReflectionTestUtils.setField(actions, "actionStateMapper", states);
        ReflectionTestUtils.setField(downloads, "snapshotMapper", mapper);
        ReflectionTestUtils.setField(downloads, "flowableTaskService", engine.getTaskService());
        ReflectionTestUtils.setField(downloads, "historyService", engine.getHistoryService());
        ReflectionTestUtils.setField(downloads, "repositoryService", engine.getRepositoryService());
        ReflectionTestUtils.setField(downloads, "taskService", mock(ClothingTaskService.class));
        form = new BpmFormVersionDO().setId(9L).setFields(List.of(JsonUtils.toJsonString(
                Map.of("type", "ClothingAiImageReview", "field", "review_result"))));
        var forms = mock(BpmFormService.class); when(forms.getFormVersion(9L)).thenReturn(form);
        ReflectionTestUtils.setField(downloads, "formService", forms);
        assignments = mock(BpmStyleAssignmentService.class);
        when(assignments.isRetouchScoped(any())).thenReturn(true);
        when(assignments.retouchDownloadResult(any(), eq(7L), any(), eq("review"), eq("review_result"), eq(false)))
                .thenReturn(result(FROZEN_URL));
        ReflectionTestUtils.setField(downloads, "assignmentService", assignments);
        files = mock(FileMapper.class); storage = mock(FileService.class);
        when(files.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new FileDO().setConfigId(3L).setPath("image.png").setType("image/png").setSize(3L));
        when(storage.getFileContent(3L, "image.png")).thenReturn(new byte[]{1, 2, 3});
        ReflectionTestUtils.setField(downloads, "fileMapper", files);
        ReflectionTestUtils.setField(downloads, "fileService", storage);
        ReflectionTestUtils.setField(downloads, "downloadBatchMapper",
            mock(cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper.class));
    }
    private void start(boolean sequential, boolean multi) {
        start(sequential, multi, null);
    }
    private void start(boolean sequential, boolean multi, String condition) {
        var config = ClothingNodePageConfigTest.config("download").setShowDownload(true)
                .setDownloadNodeKey("review").setDownloadField("review_result");
        String loop = multi ? "<multiInstanceLoopCharacteristics isSequential=\"" + sequential
                + "\" flowable:collection=\"people\" flowable:elementVariable=\"person\">"
                + (condition == null ? "" : "<completionCondition><![CDATA[" + condition + "]]></completionCondition>")
                + "</multiInstanceLoopCharacteristics>" : "";
        deployment = engine.getRepositoryService().createDeployment().addString("review.bpmn20.xml", """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:flowable="http://flowable.org/bpmn" targetNamespace="test">
              <process id="review_download" isExecutable="true">
                <startEvent id="start"/>
                <sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                <userTask id="review" flowable:assignee="${person}" flowable:formKey="9">%s</userTask>
                <sequenceFlow id="b" sourceRef="review" targetRef="dispatch"/>
                <userTask id="dispatch"/>
                <sequenceFlow id="c" sourceRef="dispatch" targetRef="retouch"/>
                <userTask id="retouch" flowable:assignee="7">
                  <extensionElements><flowable:clothingNodePage><![CDATA[%s]]></flowable:clothingNodePage></extensionElements>
                </userTask>
              </process>
            </definitions>
            """.formatted(loop, JsonUtils.toJsonString(config))).deploy().getId();
        instance = engine.getRuntimeService().startProcessInstanceByKey("review_download",
                Map.of("people", List.of("1", "2"), "person", "1")).getId();
        var page = new ClothingNodePageRespVO().setNodeKey("retouch").setConfig(config).setCanDownload(true);
        var pages = mock(ClothingNodePageService.class);
        when(pages.getConfig(7L, "model", "download")).thenReturn(page);
        when(pages.validateDownloadTask(7L, page, 1L)).thenReturn(new ClothingTaskRespVO().setProcessInstanceId(instance));
        ReflectionTestUtils.setField(downloads, "pageService", pages);
    }
    private static Map<String, Object> result(String url) {
        return Map.of("styles", List.of(Map.of("id", "s1", "status", "CONFIRMED", "selectedImageUrls", List.of(url))));
    }
    private Task task(String key) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey(key).list().stream().findFirst().orElse(null);
    }
    private void approve(Task task, int status) {
        actions.createNodeSnapshot(task, form, Map.of("review_result", result("https://registered/personal-" + task.getId() + ".png")));
        engine.getTaskService().setVariableLocal(task.getId(), BpmnVariableConstants.TASK_VARIABLE_STATUS, status);
        engine.getTaskService().complete(task.getId());
    }
    private void finishReviews() {
        while (task("review") != null) approve(task("review"), BpmTaskStatusEnum.APPROVE.getStatus());
        engine.getTaskService().complete(task("dispatch").getId());
    }
    private byte[] download() throws Exception { return downloads.download(7L, "model", "download", 1L); }
    private void verifyFrozenFileLookup() {
        new com.baomidou.mybatisplus.core.MybatisConfiguration().addMapper(FileMapper.class);
        var capture = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(files).selectOne(capture.capture());
        var wrapper = capture.getValue();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("url ="));
        assertTrue(sql.contains("ORDER BY id DESC LIMIT 1"));
        assertEquals(List.of(FROZEN_URL), new ArrayList<>(wrapper.getParamNameValuePairs().values()));
    }
    private void denied(String message) {
        ServiceException error = assertThrows(ServiceException.class, this::download);
        assertTrue(error.getMessage().contains(message), error.getMessage());
        verifyNoInteractions(files, storage);
    }
    @ParameterizedTest @ValueSource(booleans = {true, false})
    void completeSequentialAndParallelRoundsDownloadFrozenDispatchSelection(boolean sequential) throws Exception {
        start(sequential, true); finishReviews();
        assertEquals(2, snapshots.size());
        var rounds = snapshots.values().stream().map(s -> s.getOutputRefsJson().get(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF)).toList();
        assertNotNull(rounds.get(0)); assertEquals(rounds.get(0), rounds.get(1));
        assertEquals(2, ((Map<?, ?>) rounds.get(0)).get("instanceCount"));
        assertTrue(download().length > 0);
        verifyFrozenFileLookup();
        verify(assignments, never()).assignedStyleIds(anyString(), anyLong(), anySet());
    }
    @Test void sequentialTaskAssignmentSourceDownloadsFrozenBatchAfterWholeRound() throws Exception {
        useDispatchSource();
        start(true, true); finishReviews();
        assertEquals(2, snapshots.size());
        assertTrue(snapshots.values().stream().allMatch(snapshot ->
                snapshot.getOutputRefsJson().containsKey(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF)));
        assertTrue(download().length > 0);
        verify(assignments).dispatchedDownloadResult(any(), eq(7L), any(), eq("review"),
                eq("review_result"), anyString(), eq(false));
        verifyFrozenFileLookup();
        verify(assignments, never()).retouchDownloadResult(any(), anyLong(), any(), anyString(), anyString(), anyBoolean());
    }
    @Test void sequentialTaskAssignmentSourceDownloadsEvenIfAnotherMemberSnapshotIsMissing() throws Exception {
        useDispatchSource();
        start(true, true); finishReviews();
        snapshots.remove(snapshots.keySet().iterator().next());
        assertTrue(download().length > 0);
        verify(assignments).dispatchedDownloadResult(any(), eq(7L), any(), eq("review"),
                eq("review_result"), anyString(), eq(false));
    }
    private void useDispatchSource() {
        form.setFields(List.of(JsonUtils.toJsonString(Map.of("type", "ClothingTaskAssignment", "field", "review_result"))));
        when(assignments.dispatchedDownloadResult(any(), eq(7L), any(), eq("review"), eq("review_result"),
                anyString(), eq(false))).thenReturn(Map.of("items", List.of(Map.of("styleId", "s1",
                        "styleName", "第一款", "retouchedImages", List.of(FROZEN_URL)))));
    }
    @Test void legacyMultiInstanceSnapshotsCanStillDownload() throws Exception {
        start(true, true); finishReviews(); snapshots.values().forEach(s -> s.setOutputRefsJson(Map.of()));
        assertTrue(download().length > 0);
    }
    @Test void orSignApprovalCancelsPeerAndDownloadsFrozenApprovedImages() throws Exception {
        start(false, true, "${nrOfCompletedInstances>0}");
        assertEquals(2, engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey("review").count());
        approve(task("review"), BpmTaskStatusEnum.APPROVE.getStatus());
        assertNull(task("review"));
        assertEquals(1, snapshots.size());
        engine.getTaskService().complete(task("dispatch").getId());
        assertTrue(download().length > 0);
        verifyFrozenFileLookup();
    }
    @Test void orSignRejectedResultWithSnapshotCanBeDownloaded() throws Exception {
        start(false, true, "${nrOfCompletedInstances>0}");
        approve(task("review"), BpmTaskStatusEnum.REJECT.getStatus());
        engine.getTaskService().complete(task("dispatch").getId());
        assertTrue(download().length > 0);
    }
    @Test void orSignReapprovalDownloadsNewWinnerInsteadOfPreviousRound() throws Exception {
        start(false, true, "${nrOfCompletedInstances>0}"); finishReviews();
        String previousTaskId = snapshots.keySet().iterator().next();
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance)
                .moveActivityIdTo("retouch", "review").changeState();
        String newTaskId = task("review").getId();
        assertNotEquals(previousTaskId, newTaskId);
        approve(task("review"), BpmTaskStatusEnum.APPROVE.getStatus());
        engine.getTaskService().complete(task("dispatch").getId());
        assertEquals(2, snapshots.size());
        when(assignments.isRetouchScoped(any())).thenReturn(false);
        when(assignments.assignedStyleIds(eq(instance), eq(7L), anySet())).thenReturn(Set.of("s1"));
        assertTrue(download().length > 0);
        new com.baomidou.mybatisplus.core.MybatisConfiguration().addMapper(FileMapper.class);
        var capture = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(files).selectOne(capture.capture());
        assertTrue(capture.getValue().getSqlSegment().contains("url ="));
        assertEquals(List.of("https://registered/personal-" + newTaskId + ".png"),
                new ArrayList<>(capture.getValue().getParamNameValuePairs().values()));
    }
    @Test void orSignLegacySnapshotWithoutRoundCanBeDownloaded() throws Exception {
        start(false, true, "${nrOfCompletedInstances>0}"); finishReviews();
        snapshots.values().forEach(snapshot -> snapshot.setOutputRefsJson(Map.of()));
        assertTrue(download().length > 0);
    }
    @Test void missingMemberSnapshotStillDownloads() throws Exception {
        start(false, true); finishReviews(); snapshots.remove(snapshots.keySet().iterator().next());
        assertTrue(download().length > 0);
    }
    @Test void differentRoundStillDownloads() throws Exception {
        start(true, true); finishReviews();
        snapshots.values().iterator().next().setOutputRefsJson(Map.of(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF,
                Map.of("executionId", "old-round", "instanceCount", 2)));
        assertTrue(download().length > 0);
    }
    @Test void rejectedMemberDoesNotBlockDownload() throws Exception {
        start(true, true); approve(task("review"), BpmTaskStatusEnum.REJECT.getStatus()); finishReviews();
        assertTrue(download().length > 0);
    }
    @Test void differentFormVersionsInSameRoundStillDownloads() throws Exception {
        start(true, true); finishReviews(); snapshots.values().iterator().next().setFormVersionId(10L);
        assertTrue(download().length > 0);
    }
    @Test void singleReviewerDoesNotRequireMultiInstanceMetadata() throws Exception {
        start(false, false); finishReviews();
        assertFalse(snapshots.values().iterator().next().getOutputRefsJson().containsKey(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF));
        assertTrue(download().length > 0);
    }
    @Test void taskNotYetReachedCannotDownload() {
        start(false, true); approve(task("review"), BpmTaskStatusEnum.APPROVE.getStatus());
        assertEquals(1, snapshots.size());
        assertNull(task("retouch"));
        assertThrows(ServiceException.class, this::download);
        verifyNoInteractions(files, storage);
    }
    @Test void inconsistentRoundSizeStillDownloads() throws Exception {
        start(true, true); finishReviews();
        var snapshot = snapshots.values().iterator().next();
        Map<?, ?> round = (Map<?, ?>) snapshot.getOutputRefsJson().get(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF);
        snapshot.setOutputRefsJson(Map.of(BpmTaskNodeSnapshotDO.APPROVAL_ROUND_REF,
                Map.of("executionId", round.get("executionId"), "instanceCount", 3)));
        assertTrue(download().length > 0);
    }

}
