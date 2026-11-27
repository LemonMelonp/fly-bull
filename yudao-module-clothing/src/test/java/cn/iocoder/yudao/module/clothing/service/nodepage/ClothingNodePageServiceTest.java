package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Model;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageServiceTest {
    @InjectMocks private ClothingNodePageService service;
    @Mock private ClothingReturnClaimResolver returnClaimResolver;
    @Mock private ClothingNodePageMenuService nodePageMenuService;
    @Mock private PermissionService permissionService;
    @Mock private MenuService menuService;
    @Mock private ClothingTaskService taskService;
    @Mock private TaskService flowableTaskService;
    @Mock private RepositoryService repositoryService;
    @Mock private org.flowable.engine.HistoryService historyService;
    @Mock private ClothingNodePageReturnPolicy returnPolicy;
    @Mock private cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper businessTaskMapper;
    @Mock private cn.iocoder.yudao.module.bpm.service.definition.BpmFormService formService;
    private AutoCloseable mocks;
    private ClothingNodePageConfig config;
    private MenuDO button;
    private Task task;

    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        Model model = mock(Model.class);
        when(nodePageMenuService.publishedModel("model-1")).thenReturn(model);
        config = ClothingNodePageConfigTest.config("test");
        when(nodePageMenuService.publishedPage(model, "test")).thenReturn(new ClothingNodePageConfig.NodePage("NewNode", "新增节点", config));
        when(nodePageMenuService.pageMenu("model-1", "test")).thenReturn(new MenuDO().setId(10L));
        when(permissionService.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(true);
        button = new MenuDO().setId(11L).setParentId(10L).setType(3).setStatus(0)
                .setPermission(ClothingNodePageMenuService.handlePermission("model-1", "test"));
        when(menuService.getMenuList()).thenReturn(List.of(button));
        when(menuService.filterDisableMenus(anyList())).thenAnswer(call -> ((List<MenuDO>) call.getArgument(0))
                .stream().filter(menu -> Integer.valueOf(0).equals(menu.getStatus())).toList());
        TaskQuery query = mock(TaskQuery.class, RETURNS_SELF);
        when(flowableTaskService.createTaskQuery()).thenReturn(query);
        task = mock(Task.class);
        when(query.singleResult()).thenReturn(task);
        when(task.getTaskDefinitionKey()).thenReturn("NewNode");
        when(task.getProcessDefinitionId()).thenReturn("definition-1");
        when(repositoryService.getBpmnModel("definition-1"))
                .thenReturn(ClothingNodePageConfigTest.model("NewNode", config));
    }
    @AfterEach void cleanup() throws Exception { mocks.close(); }

    @Test void configExposesBusinessIdentityWithoutChangingDynamicBindingOrPermissions() {
        Model model = nodePageMenuService.publishedModel("model-1");
        when(nodePageMenuService.publishedPage(model, "test")).thenReturn(
                new ClothingNodePageConfig.NodePage("Activity_123", "页面制作", config));
        var result = service.getConfig(7L, "model-1", "test");
        assertEquals("page_make", result.getBusinessNodeKey());
        assertEquals("Activity_123", result.getNodeKey());
        assertEquals("test", result.getPageCode());
        assertEquals(ClothingNodePageMenuService.queryPermission("model-1", "test"), result.getQueryPermission());
        when(permissionService.hasAnyPermissions(7L, result.getQueryPermission())).thenReturn(false);
        assertThrows(ServiceException.class, () -> service.getConfig(7L, "model-1", "test"));
    }

    @Test void businessIdentityPrefersStableKeyAndDoesNotUseMenuTitle() {
        Model model = nodePageMenuService.publishedModel("model-1");
        config.setTitle("页面制作");
        for (String key : List.of("page_make", "retouch", "page_dispatch", "page_review", "listing")) {
            when(nodePageMenuService.publishedPage(model, "test")).thenReturn(
                    new ClothingNodePageConfig.NodePage(key, "页面制作", config));
            assertEquals(key, service.getConfig(7L, "model-1", "test").getBusinessNodeKey());
        }
        when(nodePageMenuService.publishedPage(model, "test")).thenReturn(
                new ClothingNodePageConfig.NodePage("Activity_other", "其他节点", config));
        assertNull(service.getConfig(7L, "model-1", "test").getBusinessNodeKey());
    }

    private void approvalInstance(String key) {
        var query = mock(org.flowable.engine.history.HistoricProcessInstanceQuery.class, RETURNS_SELF);
        when(historyService.createHistoricProcessInstanceQuery()).thenReturn(query);
        var instance = mock(org.flowable.engine.history.HistoricProcessInstance.class);
        when(query.singleResult()).thenReturn(instance);
        when(instance.getProcessDefinitionId()).thenReturn("definition-1");
        var definition = mock(org.flowable.engine.repository.ProcessDefinition.class);
        when(repositoryService.getProcessDefinition("definition-1")).thenReturn(definition);
        when(definition.getKey()).thenReturn(key);
    }

    @Test void ordinaryProcessDoesNotResolveBusinessOrMenus() {
        approvalInstance("ordinary");
        assertFalse(service.resolveApproval(7L, "instance-1", "task-1").isClothing());
        verifyNoInteractions(businessTaskMapper, taskService);
    }

    private void approvalBusiness() {
        approvalInstance(ClothingTaskService.PROCESS_DEFINITION_KEY);
        when(taskService.getTask(7L, 9L)).thenReturn(
            new cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO()
                .setProcessInstanceId("instance-1").setStyleNo("安全款号"));
        when(businessTaskMapper.selectOne(any(com.baomidou.mybatisplus.core.toolkit.support.SFunction.class), eq("instance-1")))
                .thenReturn(new cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO().setId(9L));
    }

    @Test void staleTaskNeverFallsBackToGenericApproval() {
        approvalBusiness();
        when(flowableTaskService.createTaskQuery().list()).thenReturn(List.of());
        var result = service.resolveApproval(7L, "instance-1", "stale-task");
        assertTrue(result.isClothing());
        assertNull(result.getPage());
        assertNotNull(result.getMessage());
        assertEquals("安全款号", result.getBasicInfo().getStyleNo());
        verify(flowableTaskService.createTaskQuery()).taskId("stale-task");
        verify(flowableTaskService.createTaskQuery()).processInstanceId("instance-1");
        verify(flowableTaskService.createTaskQuery()).taskAssignee("7");
    }

    @Test void deniedBusinessCannotExposeBinding() {
        approvalBusiness();
        when(taskService.getTask(7L, 9L)).thenThrow(new ServiceException(403, "无权限"));
        var result = service.resolveApproval(7L, "instance-1", "task-1");
        assertTrue(result.isClothing());
        assertNull(result.getPage());
        assertNull(result.getBusinessId());
        assertNull(result.getBasicInfo());
    }

    @Test void exactTaskUsesDeploymentSnapshotAndAuthorizedPage() {
        approvalBusiness();
        when(flowableTaskService.createTaskQuery().list()).thenReturn(List.of(task));
        when(task.getId()).thenReturn("task-1");
        when(task.getAssignee()).thenReturn("7");
        when(task.getProcessInstanceId()).thenReturn("instance-1");
        when(taskService.getTask(7L, 9L)).thenReturn(
                new cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO().setProcessInstanceId("instance-1"));
        var query = mock(org.flowable.engine.repository.ModelQuery.class, RETURNS_SELF);
        when(repositoryService.createModelQuery()).thenReturn(query);
        var model = mock(Model.class);
        when(model.getId()).thenReturn("model-1");
        when(query.list()).thenReturn(List.of(model));
        var result = service.resolveApproval(7L, "instance-1", "task-1");
        assertTrue(result.isClothing());
        assertNotNull(result.getPage());
        assertEquals("NewNode", result.getPage().getNodeKey());
        assertEquals("task-1", result.getTaskId());
        assertEquals(9L, result.getBusinessId());
        assertNull(result.getMessage());
    }

    @Test void queryOnlyPermissionCannotHandle() {
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.handlePermission("model-1", "test"))).thenReturn(false);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanHandle());
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", request(), true));
        verifyNoInteractions(taskService);
    }

    @Test void approvalContextUsesDeployedFormAndDirectInsteadOfLatestMode() {
        for (String mode : List.of("FORM", "DIRECT")) {
            config.setHandleMode("FORM".equals(mode) ? "DIRECT" : "FORM");
            when(repositoryService.getBpmnModel("definition-1")).thenReturn(ClothingNodePageConfigTest.model(
                    "NewNode", ClothingNodePageConfigTest.config("test").setHandleMode(mode)));
            exactTaskUsesDeploymentSnapshotAndAuthorizedPage();
            assertEquals(mode, service.resolveApproval(7L, "instance-1", "task-1").getPage().getConfig().getHandleMode());
        }
    }

    @Test void oldNodeKeepsOnlyAuthorizedBasicInfo() {
        approvalBusiness();
        when(flowableTaskService.createTaskQuery().list()).thenReturn(List.of(task));
        when(task.getTaskDefinitionKey()).thenReturn("OldNode");
        var result = service.resolveApproval(7L, "instance-1", "task-1");
        assertNull(result.getPage());
        assertEquals("安全款号", result.getBasicInfo().getStyleNo());
        assertTrue(result.getMessage().contains("旧固定节点"));
    }

    @Test void approvalContextDeniedHandleDoesNotExposeEditablePage() {
        exactTaskUsesDeploymentSnapshotAndAuthorizedPage();
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.handlePermission("model-1", "test"))).thenReturn(false);
        var result = service.resolveApproval(7L, "instance-1", "task-1");
        assertNull(result.getPage());
        assertNotNull(result.getBasicInfo());
    }
    @Test void missingQueryPermissionCannotReadConfigOrHandle() {
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.queryPermission("model-1", "test"))).thenReturn(false);
        assertThrows(ServiceException.class, () -> service.getConfig(7L, "model-1", "test"));
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", request(), true));
    }
    @Test void unavailableMenuAndAnonymousRequestsAreRejected() {
        when(nodePageMenuService.pageMenu("model-1", "test")).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.getConfig(7L, "model-1", "test"));
        assertThrows(ServiceException.class, () -> service.getConfig(null, "model-1", "test"));
        assertThrows(ServiceException.class, () -> service.getConfig(7L, "../invalid", "test"));
    }
    @Test void disabledButtonAndReadOnlyPageCannotHandle() {
        button.setStatus(1);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanHandle());
        button.setStatus(0); config.setShowHandle(false);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanHandle());
    }
    @Test void unrelatedMenuCannotMasqueradeAsHandleButton() {
        button.setType(2);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanHandle());
        button.setType(3).setParentId(null);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanHandle());
    }
    @Test void cannotSubstituteAnotherNodesTask() {
        when(task.getTaskDefinitionKey()).thenReturn("OtherNode");
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", request(), true));
        verifyNoInteractions(taskService);
    }
    @Test void passesActualNodeToOriginalValidationAndApprovalChain() {
        var request = request();
        service.handle(7L, "model-1", "test", request, true);
        verify(taskService).approveTask(7L, "NewNode", request);
        request.setReason("需要调整");
        service.handle(7L, "model-1", "test", request, false);
        verify(taskService).rejectTask(7L, "NewNode", request);
    }
    @Test void pairedFreezeActionsStillRequireTheirOwnPermissionsAndEnabledResources() {
        config.setShowFreeze(true).setShowUnfreeze(true);
        String freezePermission = ClothingNodePageMenuService.actionPermission("model-1", "test", "freeze");
        String unfreezePermission = ClothingNodePageMenuService.actionPermission("model-1", "test", "unfreeze");
        var freeze = new MenuDO().setId(12L).setParentId(10L).setType(3).setStatus(0).setPermission(freezePermission);
        var unfreeze = new MenuDO().setId(13L).setParentId(10L).setType(3).setStatus(0).setPermission(unfreezePermission);
        when(menuService.getMenuList()).thenReturn(List.of(button, freeze, unfreeze));
        assertTrue(service.getConfig(7L, "model-1", "test").getCanFreeze());
        assertTrue(service.getConfig(7L, "model-1", "test").getCanUnfreeze());
        when(permissionService.hasAnyPermissions(7L, unfreezePermission)).thenReturn(false);
        assertTrue(service.getConfig(7L, "model-1", "test").getCanFreeze());
        assertFalse(service.getConfig(7L, "model-1", "test").getCanUnfreeze());
        assertThrows(ServiceException.class, () -> service.freeze(7L, "model-1", "test", 1L, null, false));
        when(permissionService.hasAnyPermissions(7L, unfreezePermission)).thenReturn(true);
        unfreeze.setStatus(1);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanUnfreeze());
        assertThrows(ServiceException.class, () -> service.freeze(7L, "model-1", "test", 1L, null, false));
        config.setShowFreeze(false).setShowUnfreeze(false);
        assertFalse(service.getConfig(7L, "model-1", "test").getCanFreeze());
        verifyNoInteractions(taskService);
    }
    @Test void optionalButtonsNeedConfigPermissionAndEnabledChildResource() {
        var download=new MenuDO().setId(12L).setParentId(10L).setType(3).setStatus(0)
                .setPermission(ClothingNodePageMenuService.actionPermission("model-1","test","download"));
        when(menuService.getMenuList()).thenReturn(List.of(button,download));
        assertFalse(service.getConfig(7L,"model-1","test").getCanDownload());
        config.setShowDownload(true); assertTrue(service.getConfig(7L,"model-1","test").getCanDownload());
        download.setStatus(1); assertFalse(service.getConfig(7L,"model-1","test").getCanDownload());
        download.setStatus(0);
        when(permissionService.hasAnyPermissions(7L,download.getPermission())).thenReturn(false);
        assertFalse(service.getConfig(7L,"model-1","test").getCanDownload());
        assertThrows(ServiceException.class,()->service.freeze(7L,"model-1","test",1L,"测试",true));
    }
    @Test void visibleReasonRejectsEmptyAndWhitespaceOnApprove() {
        assertBlankReasonsRejected(true);
    }
    @Test void visibleReasonRejectsEmptyAndWhitespaceOnReject() {
        assertBlankReasonsRejected(false);
    }
    private void assertBlankReasonsRejected(boolean approve) {
        setReasonVisible(true);
        for (String reason : new String[]{null, "", " ", "\t\n"}) {
            var error = assertThrows(ServiceException.class,
                    () -> service.handle(7L, "model-1", "test", request().setReason(reason), approve));
            assertEquals(approve ? cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.TASK_REASON_REQUIRE.getCode()
                    : cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.NODE_PAGE_INVALID.getCode(), error.getCode());
        }
        verifyNoInteractions(taskService);
    }
    @Test void visibleReasonIsTrimmedAndPassedToApprove() {
        setReasonVisible(true);
        var request = request().setReason("  同意  ");
        service.handle(7L, "model-1", "test", request, true);
        assertEquals("同意", request.getReason());
        verify(taskService).approveTask(7L, "NewNode", request);
    }
    @Test void visibleReasonIsTrimmedAndPassedToReject() {
        setReasonVisible(true);
        var request = request().setReason("  需要调整  ");
        service.handle(7L, "model-1", "test", request, false);
        assertEquals("需要调整", request.getReason());
        verify(taskService).rejectTask(7L, "NewNode", request);
    }
    @Test void hiddenReasonAllowsApprovalButReturnStillRequiresReason() {
        setReasonVisible(false);
        var approve = request();
        var reject = request();
        service.handle(7L, "model-1", "test", approve, true);
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", reject, false));
        assertEquals("", approve.getReason());
        verify(taskService).approveTask(7L, "NewNode", approve);
        verify(taskService, never()).rejectTask(anyLong(), anyString(), any());
    }
    @Test void hiddenApprovalReasonIsDiscardedButReturnReasonIsRetained() {
        setReasonVisible(false);
        var approve = request().setReason("上一次填写的意见");
        var reject = request().setReason("客户端伪造的意见");
        service.handle(7L, "model-1", "test", approve, true);
        service.handle(7L, "model-1", "test", reject, false);
        assertEquals("", approve.getReason());
        assertEquals("客户端伪造的意见", reject.getReason());
    }
    @Test void absentReasonSettingDefaultsToHidden() {
        var request = request().setReason("旧客户端传来的意见");
        service.handle(7L, "model-1", "test", request, true);
        assertEquals("", request.getReason());
        verify(taskService).approveTask(7L, "NewNode", request);
    }
    private void setReasonVisible(boolean visible) {
        var model = ClothingNodePageConfigTest.model("NewNode", config);
        BpmnModelUtils.addReasonRequire(visible, model.getFlowElement("NewNode"));
        when(repositoryService.getBpmnModel("definition-1")).thenReturn(model);
    }
    private ClothingTaskApproveReqVO request() {
        return new ClothingTaskApproveReqVO().setBusinessId(1L).setTaskId("task-1").setProcessInstanceId("process-1");
    }
    private cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleReqVO directRequest() {
        return new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleReqVO()
                .setBusinessId(1L).setTaskId("task-1").setProcessInstanceId("process-1");
    }
    private void directSetup(String actualMode) {
        when(task.getId()).thenReturn("task-1"); when(task.getAssignee()).thenReturn("7");
        when(task.getProcessInstanceId()).thenReturn("process-1");
        when(taskService.getTask(7L, 1L)).thenReturn(new cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO().setProcessInstanceId("process-1"));
        when(businessTaskMapper.selectForUpdate(1L)).thenReturn(new cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO()
                .setId(1L).setProcessInstanceId("process-1").setFrozen(false));
        when(repositoryService.getBpmnModel("definition-1")).thenReturn(ClothingNodePageConfigTest.model("NewNode",
                ClothingNodePageConfigTest.config("test").setHandleMode(actualMode).setActionLabel("确认上新").setConfirmBeforeHandle(true)));
    }
    @Test void handleModeUsesActualVersionNotLatestMenu() {
        directSetup("FORM"); config.setHandleMode("DIRECT");
        assertEquals("FORM", service.getHandleConfig(7L, "model-1", "test", directRequest()).getHandleMode());
        assertThrows(ServiceException.class, () -> service.completeDirect(7L, "model-1", "test", directRequest()));
        verify(taskService, never()).approveTask(anyLong(), anyString(), any());
        directSetup("DIRECT"); config.setHandleMode("FORM");
        var actual = service.getHandleConfig(7L, "model-1", "test", directRequest());
        assertEquals("DIRECT", actual.getHandleMode()); assertTrue(actual.getConfirmBeforeHandle());
        assertEquals("确认上新", actual.getActionLabel());
    }

    @Test void handleConfigUsesSameInheritedClaimAsListWithoutWritingOnRead() {
        directSetup("FORM");
        var values = java.util.Map.<String, Object>of("clothingClaimRequired", true, "clothingClaimAssignedAt", 1000L);
        when(task.getTaskLocalVariables()).thenReturn(values);
        when(returnClaimResolver.inherited(task, values, false)).thenReturn(java.util.Map.of(
                "clothingClaimedBy", "7", "clothingClaimedAt", 1000L));
        var claim = service.getHandleConfig(7L, "model-1", "test", directRequest()).getClaim();
        assertEquals("CLAIMED", claim.status()); assertEquals(0, claim.waitingDuration());
        verify(flowableTaskService, never()).setVariablesLocal(anyString(), anyMap());
    }
    @Test void directCompletionUsesOriginalApprovalChainWithServerOnlyEmptyPayload() {
        directSetup("DIRECT");
        service.completeDirect(7L, "model-1", "test", directRequest());
        var captor = ArgumentCaptor.forClass(ClothingTaskApproveReqVO.class);
        verify(taskService).approveTask(eq(7L), eq("NewNode"), captor.capture());
        var request = captor.getValue();
        assertEquals(1L, request.getBusinessId()); assertEquals("task-1", request.getTaskId());
        assertEquals("process-1", request.getProcessInstanceId()); assertEquals("", request.getReason());
        assertTrue(request.getVariables().isEmpty()); assertNull(request.getAttachments()); assertNull(request.getNextAssignees());
        InOrder order = inOrder(businessTaskMapper, flowableTaskService, taskService);
        order.verify(businessTaskMapper).selectForUpdate(1L);
        order.verify(flowableTaskService).createTaskQuery();
        order.verify(taskService).getTask(7L, 1L);
        order.verify(taskService).approveTask(eq(7L), eq("NewNode"), any());
    }
    @Test void directCompletionRejectsWrongAssigneeSuspensionAndInstance() {
        directSetup("DIRECT"); when(task.getAssignee()).thenReturn("8"); assertDirectRejected();
        when(task.getAssignee()).thenReturn("7"); when(task.isSuspended()).thenReturn(true); assertDirectRejected();
        when(task.isSuspended()).thenReturn(false); when(task.getProcessInstanceId()).thenReturn("other"); assertDirectRejected();
    }
    @Test void directCompletionRejectsFrozenAndStaleTasks() {
        directSetup("DIRECT");
        when(businessTaskMapper.selectForUpdate(1L)).thenReturn(new cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO()
                .setProcessInstanceId("process-1").setFrozen(true));
        assertDirectRejected();
        directSetup("DIRECT"); when(flowableTaskService.createTaskQuery().singleResult()).thenReturn(null); assertDirectRejected();
    }
    @Test void directCompletionRejectsDelegationAndSignTasks() {
        directSetup("DIRECT"); when(task.getDelegationState()).thenReturn(org.flowable.task.api.DelegationState.PENDING); assertDirectRejected();
        when(task.getDelegationState()).thenReturn(null); when(task.getParentTaskId()).thenReturn("parent"); assertDirectRejected();
        when(task.getParentTaskId()).thenReturn(null); when(task.getScopeType()).thenReturn("after"); assertDirectRejected();
        when(task.getScopeType()).thenReturn(null); when(flowableTaskService.getSubTasks("task-1")).thenReturn(List.of(mock(Task.class))); assertDirectRejected();
    }
    @Test void directCompletionRechecksReasonAndFormVersion() {
        directSetup("DIRECT");
        var model = repositoryService.getBpmnModel("definition-1");
        BpmnModelUtils.addReasonRequire(true, model.getFlowElement("NewNode")); assertDirectRejected();
        directSetup("DIRECT"); when(task.getFormKey()).thenReturn("forged-version"); assertDirectRejected();
    }
    @Test void directCompletionStillRequiresQueryAndHandlePermissions() {
        directSetup("DIRECT");
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.queryPermission("model-1", "test"))).thenReturn(false);
        assertDirectRejected();
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.queryPermission("model-1", "test"))).thenReturn(true);
        when(permissionService.hasAnyPermissions(7L, ClothingNodePageMenuService.handlePermission("model-1", "test"))).thenReturn(false);
        assertDirectRejected();
    }
    private void assertDirectRejected() {
        assertThrows(ServiceException.class, () -> service.completeDirect(7L, "model-1", "test", directRequest()));
        verify(taskService, never()).approveTask(anyLong(), anyString(), any());
    }

    private cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnReqVO returnRequest() {
        var request = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnReqVO();
        request.setBusinessId(1L); request.setTaskId("task-1"); request.setProcessInstanceId("process-1");
        request.setTargetNodeKey("Dispatch"); request.setReason("  请重新分发  "); return request;
    }
    private void reworkSetup(String mode) {
        directSetup("FORM");
        var actual = ClothingNodePageConfigTest.config("test").setReturnMode(mode).setReturnTargetNodeKeys(List.of("Dispatch"));
        when(repositoryService.getBpmnModel("definition-1")).thenReturn(ClothingNodePageConfigTest.model("NewNode", actual));
    }
    @Test void returnConfigUsesActualPublishedModeNotLatestMenu() {
        reworkSetup("FIXED"); config.setReturnMode("DISABLED");
        when(returnPolicy.targets(any(), any(), any())).thenReturn(List.of(new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnConfigRespVO.Target("Dispatch", "分发")));
        var result = service.getReturnConfig(7L, "model-1", "test", directRequest());
        assertEquals("FIXED", result.getMode()); assertTrue(result.getCanReturn()); assertFalse(result.getCanRejectEnd());
    }
    @Test void legacyEndButtonDefaultsOffAndRequiresExplicitEnable() {
        reworkSetup("LEGACY");
        var result = service.getReturnConfig(7L, "model-1", "test", directRequest());
        assertTrue(result.getLegacyRejectEnds()); assertFalse(result.getCanRejectEnd());
        var enabled = ClothingNodePageConfigTest.config("test").setAllowRejectEnd(true);
        var model = ClothingNodePageConfigTest.model("NewNode", enabled);
        when(repositoryService.getBpmnModel("definition-1")).thenReturn(model);
        assertTrue(service.getReturnConfig(7L, "model-1", "test", directRequest()).getCanRejectEnd());
        BpmnModelUtils.addExtensionElement(model.getFlowElement("NewNode"),
                cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.USER_TASK_REJECT_HANDLER_TYPE, "2");
        assertFalse(service.getReturnConfig(7L, "model-1", "test", directRequest()).getCanRejectEnd());
    }
    @Test void legacyRejectEndpointChecksEndPermissionBeforeSubmitting() {
        doThrow(new ServiceException(100, "未开启驳回结束")).when(returnPolicy).validateReject(task, false, "终止");
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", request().setReason("终止"), false));
        verifyNoInteractions(taskService);
    }
    @Test void returnOnlySubmitsReasonAndIdentityWithoutBusinessVariables() {
        reworkSetup("FIXED"); service.rework(7L, "model-1", "test", returnRequest(), false);
        verify(returnPolicy).validateReturn(task, "Dispatch", "  请重新分发  ");
        var capture = org.mockito.ArgumentCaptor.forClass(ClothingTaskApproveReqVO.class);
        verify(taskService).reworkTask(eq(7L), eq("NewNode"), capture.capture(), eq("Dispatch"), eq(false));
        assertEquals("请重新分发", capture.getValue().getReason()); assertTrue(capture.getValue().getVariables().isEmpty());
        assertNull(capture.getValue().getNextAssignees());
    }
    @Test void explicitEndUsesSeparateOperation() {
        reworkSetup("DISABLED"); service.rework(7L, "model-1", "test", returnRequest(), true);
        verify(returnPolicy).validateReject(task, true, "  请重新分发  ");
        verify(taskService).reworkTask(eq(7L), eq("NewNode"), any(), eq("Dispatch"), eq(true));
    }
    @Test void returnForwardsReadonlyHistorySeparatelyFromBusinessVariables() {
        reworkSetup("FIXED");
        var request = returnRequest();
        var history = java.util.Map.<String, Object>of("review", java.util.Map.of("styles", java.util.List.of()));
        request.setHistoryFormVariables(history);
        request.setHistoryFormReason("<p><strong>修改意见</strong><img src=\"https://example.com/note.png\"></p>");
        service.rework(7L, "model-1", "test", request, false);
        var capture = org.mockito.ArgumentCaptor.forClass(ClothingTaskApproveReqVO.class);
        verify(taskService).reworkTask(eq(7L), eq("NewNode"), capture.capture(), eq("Dispatch"), eq(false));
        assertEquals(history, capture.getValue().getHistoryFormVariables());
        assertEquals(request.getHistoryFormReason(), capture.getValue().getHistoryFormReason());
        assertTrue(capture.getValue().getVariables().isEmpty());
        assertNull(capture.getValue().getNextAssignees());
    }
    @Test void legacyModeCannotUseEnhancedReturnEndpoint() {
        reworkSetup("LEGACY");
        assertThrows(ServiceException.class, () -> service.rework(7L, "model-1", "test", returnRequest(), false));
        verify(taskService, never()).reworkTask(anyLong(), anyString(), any(), anyString(), anyBoolean());
    }
    @Test void enhancedModeCannotUseLegacyRejectEndpoint() {
        when(returnPolicy.config(task)).thenReturn(config.setReturnMode("FIXED"));
        assertThrows(ServiceException.class, () -> service.handle(7L, "model-1", "test", request().setReason("绕过旧入口"), false));
        verifyNoInteractions(taskService);
    }
    @Test void frozenOrForeignTaskCannotReturn() {
        reworkSetup("FIXED");
        when(businessTaskMapper.selectForUpdate(1L)).thenReturn(new cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO().setId(1L).setFrozen(true));
        assertThrows(ServiceException.class, () -> service.rework(7L, "model-1", "test", returnRequest(), false));
        reworkSetup("FIXED"); when(task.getAssignee()).thenReturn("8");
        assertThrows(ServiceException.class, () -> service.rework(7L, "model-1", "test", returnRequest(), false));
        verify(taskService, never()).reworkTask(anyLong(), anyString(), any(), anyString(), anyBoolean());
    }
    @Test void staleInstanceCannotReturnAndBlankReasonIsRejected() {
        reworkSetup("FIXED"); var request = returnRequest(); request.setProcessInstanceId("another-instance");
        assertThrows(ServiceException.class, () -> service.rework(7L, "model-1", "test", request, false));
        var blank = returnRequest(); blank.setReason("  ");
        assertThrows(ServiceException.class, () -> service.rework(7L, "model-1", "test", blank, false));
        verify(taskService, never()).reworkTask(anyLong(), anyString(), any(), anyString(), anyBoolean());
    }
}
