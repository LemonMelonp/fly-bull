package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleConfigRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageHandleReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;
import org.flowable.task.api.DelegationState;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

@Service
public class ClothingNodePageService {
    @Resource private ClothingNodePageMenuService nodePageMenuService;
    @Resource private PermissionService permissionService;
    @Resource private MenuService menuService;
    @Resource private cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper businessTaskMapper;
    @Resource private ClothingTaskService taskService;
    @Resource private org.flowable.engine.TaskService flowableTaskService;
    @Resource private org.flowable.engine.RepositoryService repositoryService;
    @Resource private BpmFormService formService;
    @Resource private ClothingTaskClaimService claimService;
    @Resource private ClothingReturnClaimResolver returnClaimResolver;
    @Resource private ClothingNodePageReturnPolicy returnPolicy;
    @Resource private org.flowable.engine.HistoryService historyService;
    @Resource private cn.iocoder.yudao.module.system.api.user.AdminUserApi adminUserApi;

    public cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingApprovalContextRespVO resolveApproval(
            Long userId, String processInstanceId, String taskId) {
        var response = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingApprovalContextRespVO();
        String tenant = cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId();
        var instance = historyService.createHistoricProcessInstanceQuery().processInstanceId(processInstanceId)
                .processInstanceTenantId(tenant).singleResult();
        if (instance == null) throw exception(TASK_ACCESS_DENIED);
        var definition = repositoryService.getProcessDefinition(instance.getProcessDefinitionId());
        if (!ClothingTaskService.PROCESS_DEFINITION_KEY.equals(definition.getKey())) return response;
        response.setClothing(true);
        response.setMessage("当前任务不可在审批中心办理，请从已授权的上新入口查看；禁止通用审批提交。");
        // 先按真实实例定位业务记录，再沿用业务数据范围检查，绝不信任 URL 的业务编号或菜单绑定。
        var business = businessTaskMapper.selectOne(
                cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO::getProcessInstanceId, processInstanceId);
        if (business == null) return response;
        try {
            var authorizedBusiness = taskService.getTask(userId, business.getId());
            if (authorizedBusiness == null || !Objects.equals(processInstanceId, authorizedBusiness.getProcessInstanceId()))
                throw exception(TASK_ACCESS_DENIED);
            var basicInfo = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingApprovalContextRespVO.BasicInfo();
            basicInfo.setStyleNo(authorizedBusiness.getStyleNo());
            basicInfo.setDevelopmentSeason(authorizedBusiness.getDevelopmentSeason());
            basicInfo.setCategoryName(authorizedBusiness.getCategoryName());
            basicInfo.setMainPlatform(authorizedBusiness.getMainPlatform());
            basicInfo.setBusinessStatus(authorizedBusiness.getBusinessStatus());
            response.setBasicInfo(basicInfo);
            var query = flowableTaskService.createTaskQuery().taskTenantId(tenant)
                    .processInstanceId(processInstanceId).taskAssignee(String.valueOf(userId));
            if (StrUtil.isNotBlank(taskId)) query.taskId(taskId);
            var tasks = query.list();
            if (tasks.size() != 1 || tasks.get(0).isSuspended()) {
                response.setMessage("待办已过期、无本人待办或存在多个待办。此页不展示最新变量代替历史轮次，请从对应上新入口查看。");
                return response;
            }
            var task = tasks.get(0);
            if (!Objects.equals(instance.getProcessDefinitionId(), task.getProcessDefinitionId()))
                throw exception(TASK_ACCESS_DENIED);
            var snapshots = ClothingNodePageConfig.read(repositoryService.getBpmnModel(task.getProcessDefinitionId()))
                    .stream().filter(item -> Objects.equals(item.nodeKey(), task.getTaskDefinitionKey())).toList();
            if (snapshots.size() != 1) {
                response.setMessage("该旧固定节点未配置专用节点页面，请从原上新入口办理；不支持通用审批提交。");
                return response;
            }
            var models = repositoryService.createModelQuery().modelKey(definition.getKey()).modelTenantId(tenant).list();
            if (models.size() != 1) return response;
            var page = getConfig(userId, models.get(0).getId(), snapshots.get(0).config().getPageCode());
            var identity = new ClothingNodePageHandleReqVO();
            identity.setBusinessId(business.getId());
            identity.setProcessInstanceId(processInstanceId);
            identity.setTaskId(task.getId());
            handleContext(userId, page.getModelId(), page.getPageCode(), identity, false);
            // 页面展示采用任务实际部署版本，而不是最新发布版本的办理模式。
            page.setConfig(snapshots.get(0).config());
            response.setPage(page);
            response.setBusinessId(business.getId());
            response.setProcessInstanceId(processInstanceId);
            response.setTaskId(task.getId());
            response.setMessage(null);
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException ignored) {
            // 不泄漏未授权页面、款式或业务数据，也不允许失败后回退通用提交。
        }
        return response;
    }

    public ClothingNodePageRespVO getConfig(Long userId, String modelId, String pageCode) {
        if (userId == null || modelId == null || !modelId.matches("[A-Za-z0-9-]{1,64}")
                || pageCode == null || !pageCode.matches("[a-z][a-z0-9-]{0,23}")) throw exception(NODE_PAGE_NOT_AVAILABLE);
        var model = nodePageMenuService.publishedModel(modelId);
        var page = nodePageMenuService.publishedPage(model, pageCode);
        MenuDO menu = nodePageMenuService.pageMenu(modelId, pageCode);
        String queryPermission = ClothingNodePageMenuService.queryPermission(modelId, pageCode);
        if (page == null || menu == null || !permissionService.hasAnyPermissions(userId, queryPermission))
            throw exception(NODE_PAGE_NOT_AVAILABLE);
        var response = new ClothingNodePageRespVO();
        response.setModelId(modelId); response.setPageCode(pageCode); response.setNodeKey(page.nodeKey());
        response.setNodeName(page.nodeName()); response.setConfig(page.config()); response.setMenuId(menu.getId());
        // 稳定 ID 优先；兼容旧流程生成的动态 ID，使用业务枚举而非菜单标题识别。
        var businessNode = ClothingTaskNodeEnum.fromKey(page.nodeKey());
        if (businessNode == null) businessNode = ClothingTaskNodeEnum.fromName(page.nodeName());
        response.setBusinessNodeKey(businessNode == null ? null : businessNode.getKey());
        response.setQueryPermission(queryPermission);
        response.setHandlePermission(ClothingNodePageMenuService.handlePermission(modelId, pageCode));
        List<MenuDO> enabledMenus = menuService.filterDisableMenus(menuService.getMenuList());
        response.setCanHandle(!Boolean.FALSE.equals(page.config().getShowHandle())
                && permissionService.hasAnyPermissions(userId, response.getHandlePermission())
                && enabledMenus.stream().anyMatch(item ->
                    response.getHandlePermission().equals(item.getPermission())
                            && java.util.Objects.equals(item.getType(), 3)
                            && java.util.Objects.equals(item.getParentId(), menu.getId())));
        response.setDownloadPermission(ClothingNodePageMenuService.actionPermission(modelId, pageCode, "download"));
        response.setFreezePermission(ClothingNodePageMenuService.actionPermission(modelId, pageCode, "freeze"));
        response.setUnfreezePermission(ClothingNodePageMenuService.actionPermission(modelId, pageCode, "unfreeze"));
        response.setCanDownload(enabledAction(userId, menu.getId(), enabledMenus, response.getDownloadPermission(), page.config().getShowDownload()));
        response.setCanFreeze(enabledAction(userId, menu.getId(), enabledMenus, response.getFreezePermission(), page.config().getShowFreeze()));
        response.setCanUnfreeze(enabledAction(userId, menu.getId(), enabledMenus, response.getUnfreezePermission(), page.config().getShowUnfreeze()));
        return response;
    }

    private boolean enabledAction(Long userId, Long menuId, List<MenuDO> enabledMenus, String permission, Boolean enabled) {
        return Boolean.TRUE.equals(enabled) && permissionService.hasAnyPermissions(userId, permission)
                && enabledMenus.stream().anyMatch(item ->
                    permission.equals(item.getPermission()) && java.util.Objects.equals(item.getType(), 3)
                            && java.util.Objects.equals(item.getParentId(), menuId));
    }

    public cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO validatePageTask(
            Long userId, ClothingNodePageRespVO page, Long id) {
        var business = taskService.getTask(userId, id);
        if (business.getProcessInstanceId() == null || flowableTaskService.createTaskQuery()
                .taskTenantId(cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId())
                .processInstanceId(business.getProcessInstanceId()).taskDefinitionKey(page.getNodeKey()).count() == 0)
            throw exception(TASK_ACCESS_DENIED);
        return business;
    }

    /**
     * 下载可见性校验：只要业务可查询且已进入流程即可下载，不要求该节点仍存在待办，
     * 也不要求下载人就是当前处理人；节点已办结（历史行）同样允许下载。
     */
    public cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO validateDownloadTask(
            Long userId, ClothingNodePageRespVO page, Long id) {
        var business = taskService.getTask(userId, id);
        if (business.getProcessInstanceId() == null) throw exception(TASK_ACCESS_DENIED);
        return business;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void freeze(Long userId, String modelId, String pageCode, Long id, String reason, boolean freeze) {
        var page = getConfig(userId, modelId, pageCode);
        if (!Boolean.TRUE.equals(freeze ? page.getCanFreeze() : page.getCanUnfreeze())) throw exception(TASK_ACCESS_DENIED);
        // 锁定业务记录后检查页面节点，避免冻结期间另一人完成待办的竞态。
        var business = businessTaskMapper.selectForUpdate(id);
        if (business == null) throw exception(TASK_NOT_EXISTS);
        validatePageTask(userId, page, id);
        if (freeze) taskService.freezeTask(userId, id, reason); else taskService.unfreezeTask(userId, id);
    }

    public ClothingNodePageHandleConfigRespVO getHandleConfig(Long userId, String modelId, String pageCode,
                                                             ClothingNodePageHandleReqVO request) {
        var context = handleContext(userId, modelId, pageCode, request, false);
        var business = businessTaskMapper.selectById(request.getBusinessId());
        return new ClothingNodePageHandleConfigRespVO().setHandleMode(context.config().getHandleMode())
                .setConfirmBeforeHandle(context.config().getConfirmBeforeHandle())
                .setActionLabel(context.config().getActionLabel())
                .setClaim(cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.info(
                        context.task(), business == null ? java.util.List.of() : business.getFreezePeriods(), System.currentTimeMillis(),
                        returnClaimResolver.inherited(context.task(),
                                cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.variables(context.task()), false)));
    }

    public void claim(Long userId, String modelId, String pageCode, ClothingNodePageHandleReqVO request) {
        var context = handleContext(userId, modelId, pageCode, request, false);
        claimService.claim(userId, request.getBusinessId(), request.getProcessInstanceId(),
                context.task().getTaskDefinitionKey(), request.getTaskId());
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void completeDirect(Long userId, String modelId, String pageCode, ClothingNodePageHandleReqVO request) {
        var context = handleContext(userId, modelId, pageCode, request, true);
        if (!"DIRECT".equals(context.config().getHandleMode()))
            ClothingNodePageConfig.invalid("当前待办版本未开启直接完成，请使用弹窗办理");
        Task task = context.task();
        if (task.getDelegationState() == DelegationState.PENDING || StrUtil.isNotBlank(task.getParentTaskId())
                || StrUtil.isNotBlank(task.getScopeType()) || !flowableTaskService.getSubTasks(task.getId()).isEmpty())
            ClothingNodePageConfig.invalid("委派或加签中的任务暂不支持直接完成，请使用任务详情办理");
        ClothingNodePageDirectHandleValidator.validate(context.model(), task.getTaskDefinitionKey(), formService);
        UserTask node = (UserTask) BpmnModelUtils.getFlowElementById(context.model(), task.getTaskDefinitionKey());
        if (!Objects.equals(node.getFormKey(), task.getFormKey()))
            ClothingNodePageConfig.invalid("待办表单与流程版本不一致，不能直接完成");
        ClothingNodePageTaskGuard.validateButton(repositoryService, task, "approve");
        // 只构造服务端认可的空提交，继续走原有审批、权限、冻结、审计、快照和流转链路。
        var approval = new ClothingTaskApproveReqVO().setBusinessId(request.getBusinessId())
                .setTaskId(request.getTaskId()).setProcessInstanceId(request.getProcessInstanceId())
                .setReason("").setVariables(java.util.Map.of());
        taskService.approveTask(userId, task.getTaskDefinitionKey(), approval);
    }

    private HandleContext handleContext(Long userId, String modelId, String pageCode,
                                        ClothingNodePageHandleReqVO request, boolean lock) {
        var page = getConfig(userId, modelId, pageCode);
        if (!Boolean.TRUE.equals(page.getCanHandle())) throw exception(TASK_ACCESS_DENIED);
        if (lock) {
            // 与原审批服务使用同一业务行锁，串行化重复点击以及冻结/完成操作。
            var business = businessTaskMapper.selectForUpdate(request.getBusinessId());
            if (business == null) throw exception(TASK_NOT_EXISTS);
            if (Boolean.TRUE.equals(business.getFrozen())) throw exception(TASK_FROZEN);
            if (!Objects.equals(business.getProcessInstanceId(), request.getProcessInstanceId()))
                throw exception(TASK_PROCESS_NOT_MATCH);
        }
        var task = flowableTaskService.createTaskQuery().includeTaskLocalVariables().taskId(request.getTaskId())
                .taskTenantId(cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId()).singleResult();
        if (task == null || task.isSuspended() || !Objects.equals(page.getNodeKey(), task.getTaskDefinitionKey())
                || !Objects.equals(String.valueOf(userId), task.getAssignee())) throw exception(TASK_ACCESS_DENIED);
        var business = taskService.getTask(userId, request.getBusinessId());
        if (!Objects.equals(request.getProcessInstanceId(), task.getProcessInstanceId())
                || !Objects.equals(request.getProcessInstanceId(), business.getProcessInstanceId()))
            throw exception(TASK_PROCESS_NOT_MATCH);
        BpmnModel model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        if (model == null) throw exception(TASK_ACCESS_DENIED);
        var snapshot = ClothingNodePageConfig.read(model).stream()
                .filter(item -> Objects.equals(item.nodeKey(), task.getTaskDefinitionKey())
                        && Objects.equals(pageCode, item.config().getPageCode())).findFirst().orElse(null);
        if (snapshot == null || !Boolean.TRUE.equals(snapshot.config().getShowHandle()))
            throw exception(TASK_ACCESS_DENIED);
        return new HandleContext(task, model, snapshot.config());
    }

    public cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnConfigRespVO getReturnConfig(
            Long userId, String modelId, String pageCode, ClothingNodePageHandleReqVO request) {
        var context = handleContext(userId, modelId, pageCode, request, false);
        var response = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnConfigRespVO();
        response.setMode(context.config().getReturnMode());
        boolean legacy = "LEGACY".equals(context.config().getReturnMode());
        boolean rejectEnabled = true;
        try { ClothingNodePageTaskGuard.validateButton(repositoryService, context.task(), "reject"); }
        catch (cn.iocoder.yudao.framework.common.exception.ServiceException ex) { rejectEnabled = false; }
        var node = BpmnModelUtils.getFlowElementById(context.model(), context.task().getTaskDefinitionKey());
        response.setLegacyRejectEnds(BpmnModelUtils.parseRejectHandlerType(node)
                != cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskRejectHandlerTypeEnum.RETURN_USER_TASK);
        response.setTargets(returnPolicy.targets(context.task(), context.model(), context.config()));
        response.setCanReturn(rejectEnabled && !legacy && !response.getTargets().isEmpty());
        response.setCanRejectEnd(rejectEnabled && Boolean.TRUE.equals(context.config().getAllowRejectEnd())
                && (!legacy || response.getLegacyRejectEnds()));
        return response;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void rework(Long userId, String modelId, String pageCode,
            cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnReqVO request, boolean endProcess) {
        var context = handleContext(userId, modelId, pageCode, request, true);
        ClothingNodePageReturnPolicy.requireReason(request.getReason());
        if ("LEGACY".equals(context.config().getReturnMode())) ClothingNodePageConfig.invalid("旧模式请使用原退回/拒绝按钮");
        if (endProcess) returnPolicy.validateReject(context.task(), true, request.getReason());
        else returnPolicy.validateReturn(context.task(), request.getTargetNodeKey(), request.getReason());
        var approval = new ClothingTaskApproveReqVO().setBusinessId(request.getBusinessId()).setTaskId(request.getTaskId())
                .setProcessInstanceId(request.getProcessInstanceId()).setReason(request.getReason().trim()).setVariables(java.util.Map.of());
        approval.setHistoryFormVariables(request.getHistoryFormVariables()).setHistoryFormReason(request.getHistoryFormReason());
        taskService.reworkTask(userId, context.task().getTaskDefinitionKey(), approval, request.getTargetNodeKey(), endProcess);
    }

    private record HandleContext(Task task, BpmnModel model, ClothingNodePageConfig config) { }

    public void handle(Long userId, String modelId, String pageCode, ClothingTaskApproveReqVO reqVO, boolean approve) {
        var config = getConfig(userId, modelId, pageCode);
        if (!Boolean.TRUE.equals(config.getCanHandle())) throw exception(TASK_ACCESS_DENIED);
        var actualTask = flowableTaskService.createTaskQuery().taskId(reqVO.getTaskId())
                .taskTenantId(cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId()).singleResult();
        if (actualTask == null || !config.getNodeKey().equals(actualTask.getTaskDefinitionKey())) throw exception(TASK_ACCESS_DENIED);
        ClothingNodePageTaskGuard.validateButton(repositoryService, actualTask, approve ? "approve" : "reject");
        // 使用当前任务绑定的流程版本，不读取草稿或信任客户端传入的显示配置。
        boolean showReason = BpmnModelUtils.parseReasonRequire(
                repositoryService.getBpmnModel(actualTask.getProcessDefinitionId()), actualTask.getTaskDefinitionKey());
        if (!approve) {
            var actualConfig = returnPolicy.config(actualTask);
            if (actualConfig != null && !"LEGACY".equals(actualConfig.getReturnMode())) ClothingNodePageConfig.invalid("请使用退回修改或驳回结束操作");
            ClothingNodePageReturnPolicy.requireReason(reqVO.getReason());
            returnPolicy.validateReject(actualTask, false, reqVO.getReason());
        }
        if (showReason && StrUtil.isBlank(reqVO.getReason())) {
            throw exception(cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.TASK_REASON_REQUIRE);
        }
        reqVO.setReason(showReason || !approve ? reqVO.getReason().trim() : "");
        // Service 继续校验真实任务的实例、节点、办理人及冻结状态，不信任客户端 nodeKey。
        if (approve) taskService.approveTask(userId, config.getNodeKey(), reqVO);
        else taskService.rejectTask(userId, config.getNodeKey(), reqVO);
    }

    public java.util.List<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO> getAssigneeStats(
            Long userId, String modelId, String pageCode, Long businessId, String nodeKey) {
        if (StrUtil.isNotBlank(modelId) && StrUtil.isNotBlank(pageCode)) {
            return getAssigneeStats(userId, modelId, pageCode);
        }
        if (userId == null || businessId == null || StrUtil.isBlank(nodeKey)) {
            throw exception(NODE_PAGE_NOT_AVAILABLE);
        }
        var business = taskService.getTask(userId, businessId);
        if (business == null || StrUtil.isBlank(business.getProcessInstanceId())) {
            return java.util.List.of();
        }
        String tenant = cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId();
        var instance = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(business.getProcessInstanceId())
                .processInstanceTenantId(tenant)
                .singleResult();
        if (instance == null || StrUtil.isBlank(instance.getProcessDefinitionId())) {
            return java.util.List.of();
        }
        BpmnModel bpmnModel = repositoryService.getBpmnModel(instance.getProcessDefinitionId());
        return computeDownstreamAssigneeStats(bpmnModel, nodeKey);
    }

    public java.util.List<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO> getAssigneeStats(
            Long userId, String modelId, String pageCode) {
        var page = getConfig(userId, modelId, pageCode);
        var model = nodePageMenuService.publishedModel(modelId);
        var definition = repositoryService.createProcessDefinitionQuery()
                .deploymentId(model.getDeploymentId())
                .processDefinitionKey(model.getKey())
                .processDefinitionTenantId(cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId())
                .singleResult();
        if (definition == null) return java.util.List.of();
        BpmnModel bpmnModel = repositoryService.getBpmnModel(definition.getId());
        return computeDownstreamAssigneeStats(bpmnModel, page.getNodeKey());
    }

    private java.util.List<cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO> computeDownstreamAssigneeStats(
            BpmnModel bpmnModel, String sourceNodeKey) {
        java.util.List<String> targetNodeKeys = findDownstreamUserTaskKeys(bpmnModel, sourceNodeKey);
        if (targetNodeKeys.isEmpty()) return java.util.List.of();

        java.util.List<Task> activeTasks = new java.util.ArrayList<>();
        for (String targetNodeKey : targetNodeKeys) {
            activeTasks.addAll(flowableTaskService.createTaskQuery()
                    .taskTenantId(cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils.getTenantId())
                    .taskDefinitionKey(targetNodeKey)
                    .active()
                    .list());
        }
        if (activeTasks.isEmpty()) return java.util.List.of();

        java.util.List<String> allProcessIds = activeTasks.stream()
                .map(Task::getProcessInstanceId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        java.util.Set<String> runningProcessIds = new java.util.HashSet<>();
        for (int i = 0; i < allProcessIds.size(); i += 200) {
            var batch = allProcessIds.subList(i, Math.min(i + 200, allProcessIds.size()));
            businessTaskMapper.selectList(new cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX<cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO>()
                    .in(cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO::getProcessInstanceId, batch)
                    .eq(cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO::getBusinessStatus, "RUNNING"))
                    .forEach(item -> {
                        if (item.getProcessInstanceId() != null) {
                            runningProcessIds.add(item.getProcessInstanceId());
                        }
                    });
        }

        java.util.Map<Long, java.util.Set<String>> userProcessMap = new java.util.LinkedHashMap<>();
        for (Task task : activeTasks) {
            if (task.getAssignee() == null || !task.getAssignee().matches("[0-9]+")) continue;
            if (!runningProcessIds.contains(task.getProcessInstanceId())) continue;
            Long assigneeId = Long.valueOf(task.getAssignee());
            userProcessMap.computeIfAbsent(assigneeId, k -> new java.util.HashSet<>()).add(task.getProcessInstanceId());
        }
        if (userProcessMap.isEmpty()) return java.util.List.of();

        var userMap = adminUserApi.getUserMap(userProcessMap.keySet());
        return userProcessMap.entrySet().stream()
                .map(entry -> {
                    Long uid = entry.getKey();
                    var user = userMap.get(uid);
                    var stat = new cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO();
                    stat.setUserId(uid);
                    stat.setNickname(user != null && StrUtil.isNotBlank(user.getNickname()) ? user.getNickname() : "用户#" + uid);
                    stat.setRunningCount(entry.getValue().size());
                    return stat;
                })
                .sorted(java.util.Comparator
                        .comparing(cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO::getRunningCount, java.util.Comparator.reverseOrder())
                        .thenComparing(cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageAssigneeStatRespVO::getUserId))
                .toList();
    }

    private java.util.List<String> findDownstreamUserTaskKeys(BpmnModel bpmnModel, String sourceNodeKey) {
        if (bpmnModel == null || StrUtil.isBlank(sourceNodeKey)) return java.util.List.of();
        var element = BpmnModelUtils.getFlowElementById(bpmnModel, sourceNodeKey);
        if (!(element instanceof org.flowable.bpmn.model.FlowNode startNode)) return java.util.List.of();
        java.util.Set<String> result = new java.util.LinkedHashSet<>();
        java.util.Set<String> visited = new java.util.HashSet<>();
        java.util.Deque<org.flowable.bpmn.model.FlowNode> queue = new java.util.ArrayDeque<>();
        queue.add(startNode);
        visited.add(startNode.getId());
        while (!queue.isEmpty()) {
            var current = queue.poll();
            for (var flow : current.getOutgoingFlows()) {
                var target = flow.getTargetFlowElement();
                if (target == null && StrUtil.isNotBlank(flow.getTargetRef())) {
                    target = BpmnModelUtils.getFlowElementById(bpmnModel, flow.getTargetRef());
                }
                if (target instanceof UserTask userTask) {
                    result.add(userTask.getId());
                } else if (target instanceof org.flowable.bpmn.model.FlowNode nextNode && visited.add(nextNode.getId())) {
                    queue.add(nextNode);
                }
            }
        }
        return new java.util.ArrayList<>(result);
    }
}
