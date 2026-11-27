package cn.iocoder.yudao.module.clothing.service.task;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.common.util.number.NumberUtils;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmApprovalDetailReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO;
import cn.iocoder.yudao.module.bpm.convert.task.BpmTaskConvert;
import cn.iocoder.yudao.module.bpm.service.task.BpmProcessInstanceService;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskApproveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskPageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskSaveReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskNodePlanSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskNodeRecordDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskNodeRecordMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import jakarta.annotation.Resource;
import org.flowable.engine.HistoryService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.flowable.task.api.Task;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

@Service
public class ClothingTaskServiceImpl implements ClothingTaskService {

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_APPROVE = "APPROVE";
    private static final String STATUS_REJECT = "REJECT";
    private static final String STATUS_TERMINATED = "TERMINATED";
    private static final String OVERDUE_EXPIRED = "EXPIRED";
    private static final String OVERDUE_NOT_EXPIRED = "NOT_EXPIRED";
    private static final String OVERDUE_UNKNOWN = "UNKNOWN";
    private static final Set<String> PROTECTED_PROCESS_VARIABLES = Set.of("businessId", "developmentSeason",
            "categoryName", "visualLevel", "styleNo", "mainPlatform", "listingTime", "processStartTime",
            "productDeadline");

    @Resource
    private ClothingTaskMapper taskMapper;
    @Resource
    private cn.iocoder.yudao.module.bpm.framework.web.BpmStyleAssignmentResponseAdvice styleAssignmentResponseAdvice;
    @Resource
    private ClothingTaskNodeRecordMapper nodeRecordMapper;
    @Resource
    private BpmProcessInstanceApi processInstanceApi;
    @Resource
    private BpmTaskService bpmTaskService;
    @Resource
    private BpmProcessInstanceService bpmProcessInstanceService;
    @Resource
    private org.flowable.engine.TaskService flowableTaskService;
    @Resource
    private HistoryService historyService;
    @Resource
    private AdminUserApi adminUserApi;
    @Resource
    private PermissionService permissionService;
    @Resource
    private BpmProcessDefinitionService processDefinitionService;
    /** 循环依赖：打包服务需要任务服务校验权限，这里延迟注入。 */
    @org.springframework.context.annotation.Lazy
    @Resource
    private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageDownloadPackageService downloadPackageService;
    @Resource
    private BpmFormService formService;
    @Resource
    private ClothingTaskParticipants taskParticipants;
    @Resource
    private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingReturnClaimResolver returnClaimResolver;

    private ClothingTaskClaimState.Info claimInfo(org.flowable.task.api.TaskInfo task,
            List<ClothingTaskTiming.FreezePeriod> freezes, long now) {
        return ClothingTaskClaimState.info(task, freezes, now,
                returnClaimResolver.inherited(task, ClothingTaskClaimState.variables(task), false));
    }

    @Override
    public List<Map<String, Object>> getPlanNodes() {
        ProcessDefinition definition = processDefinitionService.getActiveProcessDefinition(PROCESS_DEFINITION_KEY);
        if (definition == null) {
            throw exception(TASK_PLAN_MODEL_UNAVAILABLE);
        }
        List<Map<String, Object>> nodes = ClothingProcessPlanNodes.fromModel(
                processDefinitionService.getProcessDefinitionBpmnModel(definition.getId()));
        if (nodes.isEmpty()) {
            throw exception(TASK_PLAN_MODEL_UNAVAILABLE);
        }
        return nodes;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createTask(Long userId, ClothingTaskSaveReqVO reqVO) {
        if (reqVO.getSourceTaskId() != null) {
            validateRestartSource(userId, reqVO.getSourceTaskId());
            sanitizeRestartRequest(reqVO);
        }
        reqVO.setNodePlans(ClothingDispatchPlans.complete(reqVO.getNodePlans(), null, reqVO.getNodePlans(), null));
        ClothingTaskDO task = BeanUtils.toBean(reqVO, ClothingTaskDO.class)
                .setId(null).setBusinessStatus(STATUS_DRAFT).setFrozen(false);
        AdminUserRespDTO creator = adminUserApi.getUser(userId);
        task.setDeptId(creator == null ? null : creator.getDeptId());
        try {
            taskMapper.insert(task);
        } catch (DuplicateKeyException ex) {
            throw translateStyleNoConflict(ex, reqVO.getStyleNo());
        }
        if (Boolean.TRUE.equals(reqVO.getSubmit())) {
            startProcess(userId, task, reqVO.getStartUserSelectAssignees());
        }
        return task.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void startExistingTaskProcess(Long userId, Long taskId) {
        ClothingTaskDO task = validateTaskExists(taskId);
        requireOwner(userId, task);
        if (!STATUS_DRAFT.equals(task.getBusinessStatus())) {
            throw exception(TASK_NOT_DRAFT);
        }
        if (task.getProcessInstanceId() != null) {
            throw exception(TASK_PROCESS_ALREADY_STARTED);
        }
        // 导入原表没有实际流程开始时间，成功发起时使用服务器时间。
        task.setProcessStartTime(LocalDateTime.now());
        startProcess(userId, task, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTask(Long userId, ClothingTaskSaveReqVO reqVO) {
        ClothingTaskDO oldTask = validateTaskExists(reqVO.getId());
        requireOwner(userId, oldTask);
        if (!STATUS_DRAFT.equals(oldTask.getBusinessStatus())) {
            throw exception(TASK_NOT_DRAFT);
        }
        if (oldTask.getProcessInstanceId() != null) {
            throw exception(TASK_PROCESS_ALREADY_STARTED);
        }
        // 来源只能在新建时确定，编辑草稿不能伪造或移除来源关系。
        reqVO.setSourceTaskId(oldTask.getSourceTaskId());
        if (oldTask.getSourceTaskId() != null) {
            sanitizeRestartRequest(reqVO);
        }
        reqVO.setNodePlans(ClothingDispatchPlans.complete(reqVO.getNodePlans(), oldTask.getNodePlans(), reqVO.getNodePlans(), null));
        ClothingTaskDO update = BeanUtils.toBean(reqVO, ClothingTaskDO.class).setId(oldTask.getId())
                .setBusinessStatus(STATUS_DRAFT).setFrozen(false);
        try {
            taskMapper.updateById(update);
        } catch (DuplicateKeyException ex) {
            throw translateStyleNoConflict(ex, reqVO.getStyleNo());
        }
        if (Boolean.TRUE.equals(reqVO.getSubmit())) {
            ClothingTaskDO latest = taskMapper.selectById(oldTask.getId());
            startProcess(userId, latest, reqVO.getStartUserSelectAssignees());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> updateNodePlan(Long userId, ClothingTaskNodePlanSaveReqVO reqVO) {
        // 同一任务逐节点加锁更新，避免两个节点的并发修改相互覆盖。
        ClothingTaskDO task = taskMapper.selectForUpdate(reqVO.getId());
        if (task == null) throw exception(TASK_NOT_EXISTS);
        if (!isOwner(userId, task) && !canManage(task, getAccessScope(userId))) {
            throw exception(TASK_ACCESS_DENIED);
        }
        if (!isNodePlanEditable(task)) throw exception(TASK_NODE_PLAN_NOT_EDITABLE);

        List<Map<String, Object>> nodes = getPlanNodes();
        var node = nodes.stream().filter(item -> Objects.equals(item.get("nodeKey"), reqVO.getNodeKey()))
                .findFirst().orElseThrow(() -> exception(TASK_NODE_UNKNOWN));
        List<Map<String, Object>> plans = task.getNodePlans() == null ? new ArrayList<>()
                : new ArrayList<>(ClothingNodePlans.normalize(task.getNodePlans()));
        var old = ClothingNodePlans.findByKey(plans, reqVO.getNodeKey());
        Map<String, Object> plan = new LinkedHashMap<>(old == null ? node : old);
        plan.put("nodeKey", node.get("nodeKey"));
        plan.put("nodeName", node.get("nodeName"));
        plan.put("startTime", reqVO.getStartTime());
        plan.put("endTime", reqVO.getEndTime());
        if (old == null) plans.add(plan);
        else {
            // 保持已配置计划的顺序，且仅替换这一个节点。
            plans.set(plans.indexOf(old), plan);
        }
        plans = ClothingDispatchPlans.complete(plans, task.getNodePlans(), nodes, reqVO.getNodeKey());
        taskMapper.updateById(new ClothingTaskDO().setId(task.getId()).setNodePlans(plans));
        return plans;
    }

    private boolean isNodePlanEditable(ClothingTaskDO task) {
        return STATUS_DRAFT.equals(task.getBusinessStatus()) && task.getProcessInstanceId() == null;
    }

    private void startProcess(Long userId, ClothingTaskDO task, Map<String, List<Long>> assignees) {
        if (task.getProcessInstanceId() != null) {
            throw exception(TASK_PROCESS_ALREADY_STARTED);
        }
        Map<String, Object> variables = buildInitialVariables(task);
        String processInstanceId = processInstanceApi.createProcessInstance(userId,
                new BpmProcessInstanceCreateReqDTO().setProcessDefinitionKey(PROCESS_DEFINITION_KEY)
                        .setBusinessKey(String.valueOf(task.getId())).setVariables(variables)
                        .setStartUserSelectAssignees(assignees));
        taskMapper.updateById(new ClothingTaskDO().setId(task.getId())
                .setProcessInstanceId(processInstanceId).setBusinessStatus(STATUS_RUNNING)
                .setProcessStartTime(task.getProcessStartTime()));
        syncCurrentNode(task.getId(), processInstanceId);
    }

    private Map<String, Object> buildInitialVariables(ClothingTaskDO task) {
        Map<String, Object> variables = new HashMap<>();
        if (task.getExtension() != null) {
            variables.putAll(task.getExtension());
        }
        variables.put("businessId", task.getId());
        variables.put("developmentSeason", task.getDevelopmentSeason());
        variables.put("categoryName", task.getCategoryName());
        variables.put("visualLevel", task.getVisualLevel());
        variables.put("styleNo", task.getStyleNo());
        variables.put("mainPlatform", task.getMainPlatform());
        variables.put("listingTime", task.getListingTime());
        variables.put("processStartTime", task.getProcessStartTime());
        variables.put("productDeadline", task.getProductDeadline());
        return variables;
    }

    @Override
    public ClothingTaskRespVO getRestartData(Long userId, Long id) {
        ClothingTaskDO source = validateRestartSource(userId, id);
        // 显式复制商品字段，不通过 BeanUtils 复制运行态、权限或历史记录。
        ClothingTaskRespVO data = new ClothingTaskRespVO();
        data.setSourceTaskId(source.getId());
        data.setDevelopmentSeason(source.getDevelopmentSeason());
        data.setCategoryName(source.getCategoryName());
        data.setVisualLevel(source.getVisualLevel());
        data.setStyleNo(source.getStyleNo());
        data.setMainPlatform(source.getMainPlatform());
        data.setListingTime(source.getListingTime());
        data.setProductDeadline(source.getProductDeadline());
        data.setImages(source.getImages() == null ? List.of() : new ArrayList<>(source.getImages()));
        data.setExtension(ClothingTaskRestartData.productExtension(source.getExtension()));
        data.setNodePlans(ClothingTaskRestartData.plannedTimes(source.getNodePlans()));
        return data;
    }

    private ClothingTaskDO validateRestartSource(Long userId, Long id) {
        ClothingTaskDO source = validateTaskExists(id);
        requireOwner(userId, source);
        if (!STATUS_TERMINATED.equals(source.getBusinessStatus())) {
            throw exception(TASK_RESTART_NOT_ALLOWED);
        }
        return source;
    }

    private void sanitizeRestartRequest(ClothingTaskSaveReqVO reqVO) {
        reqVO.setExtension(ClothingTaskRestartData.productExtension(reqVO.getExtension()));
        reqVO.setNodePlans(ClothingTaskRestartData.plannedTimes(reqVO.getNodePlans()));
    }

    @Override
    public ClothingTaskRespVO getTask(Long userId, Long id) {
        ClothingTaskDO task = validateTaskExists(id);
        AccessScope scope = getAccessScope(userId);
        if (!canRead(userId, task, scope)) {
            throw exception(TASK_ACCESS_DENIED);
        }
        return buildResponses(userId, List.of(task), scope, null, LocalDateTime.now()).get(0);
    }

    @Override
    public ClothingProcessDetailRespVO getProcessDetail(Long userId, Long id, String taskId) {
        return getProcessDetail(userId, id, taskId, true);
    }

    @Override
    public ClothingProcessDetailRespVO getProcessDetail(Long userId, Long id, String taskId, boolean includeReworkHistory) {
        // Verify the clothing record before touching generic BPM data.
        ClothingTaskRespVO task = getTask(userId, id);
        if (task.getProcessInstanceId() == null) {
            throw exception(TASK_PROCESS_NOT_STARTED);
        }
        List<HistoricTaskInstance> history = bpmTaskService.getTaskListByProcessInstanceId(task.getProcessInstanceId(), true);
        Set<Long> userIds = history.stream().map(HistoricTaskInstance::getAssignee)
                .filter(Objects::nonNull).filter(value -> value.matches("[0-9]+"))
                .map(Long::valueOf).collect(Collectors.toSet());
        BpmApprovalDetailReqVO reqVO = new BpmApprovalDetailReqVO();
        reqVO.setProcessInstanceId(task.getProcessInstanceId());
        if (taskId != null) {
            Task selected = bpmTaskService.validateTask(userId, taskId);
            if (!Objects.equals(task.getProcessInstanceId(), selected.getProcessInstanceId())
                    || !Objects.equals(String.valueOf(userId), selected.getAssignee())) {
                throw exception(TASK_ACCESS_DENIED);
            }
        }
        reqVO.setTaskId(taskId != null ? taskId : task.getTodoTaskId());
        ClothingProcessDetailRespVO response = new ClothingProcessDetailRespVO();
        response.setApprovalDetail(bpmProcessInstanceService.getApprovalDetail(userId, reqVO));
        Map<Long, AdminUserRespDTO> operators = adminUserApi.getUserMap(userIds);
        if (includeReworkHistory) {
            response.setReworkHistory(buildReworkHistory(history, operators));
        }
        ClothingTaskDO business = validateTaskExists(id);
        long calculationTime = System.currentTimeMillis();
        Map<String, Long> nodeDurations = new HashMap<>();
        history.stream().map(HistoricTaskInstance::getTaskDefinitionKey).filter(Objects::nonNull).distinct().forEach(node ->
                nodeDurations.put(node, ClothingTaskTiming.effective(history.stream().filter(item -> node.equals(item.getTaskDefinitionKey())).toList(), business.getFreezePeriods(), calculationTime)));
        response.setNodeEffectiveDurations(nodeDurations);
        response.setTaskEffectiveDurations(history.stream().collect(Collectors.toMap(HistoricTaskInstance::getId,
                item -> ClothingTaskTiming.effective(List.of(item), business.getFreezePeriods(), calculationTime), (first, ignored) -> first)));
        response.setTaskClaims(history.stream().filter(item -> ClothingTaskClaimState.required(ClothingTaskClaimState.variables(item)))
                .collect(Collectors.toMap(HistoricTaskInstance::getId,
                        item -> claimInfo(item, business.getFreezePeriods(), calculationTime))));
        Set<Long> formVersionIds = history.stream().map(item -> NumberUtils.parseLong(item.getFormKey()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        var forms = new HashMap<>(formService.getFormVersionMap(formVersionIds));
        response.setTasks(BpmTaskConvert.INSTANCE.buildTaskListByProcessInstanceId(history, forms,
                operators, Map.of(), Map.of()));
        Map<String, HistoricTaskInstance> historyById = history.stream()
                .collect(Collectors.toMap(HistoricTaskInstance::getId, item -> item, (first, ignored) -> first));
        response.getTasks().forEach(item -> {
            HistoricTaskInstance historic = historyById.get(item.getId());
            item.setFormVariables(FlowableUtils.getTaskFormVariable(historic));
            bpmTaskService.populateHistoricTaskForm(historic, item, history);
        });
        String definitionId = history.isEmpty() ? response.getApprovalDetail().getProcessDefinition().getId()
                : history.get(0).getProcessDefinitionId();
        taskParticipants.populate(response, processDefinitionService.getProcessDefinitionBpmnModel(definitionId), history);
        styleAssignmentResponseAdvice.mask(response.getApprovalDetail(), userId);
        styleAssignmentResponseAdvice.mask(response.getTasks(), userId);
        return response;
    }

    @Override
    public List<ClothingProcessDetailRespVO.ReworkRecord> getReworkHistory(Long userId, Long id) {
        // 与业务详情相同的数据范围；先鉴权，后读取流程历史。
        ClothingTaskDO task = validateTaskExists(id);
        if (!canRead(userId, task, getAccessScope(userId))) {
            throw exception(TASK_ACCESS_DENIED);
        }
        if (task.getProcessInstanceId() == null) {
            throw exception(TASK_PROCESS_NOT_STARTED);
        }
        List<HistoricTaskInstance> history = bpmTaskService.getTaskListByProcessInstanceId(task.getProcessInstanceId(), true);
        Set<Long> userIds = history.stream().map(HistoricTaskInstance::getAssignee)
                .filter(Objects::nonNull).filter(value -> value.matches("[0-9]+"))
                .map(Long::valueOf).collect(Collectors.toSet());
        return buildReworkHistory(history, adminUserApi.getUserMap(userIds));
    }

    private List<ClothingProcessDetailRespVO.ReworkRecord> buildReworkHistory(
            List<HistoricTaskInstance> history, Map<Long, AdminUserRespDTO> operators) {
        return history.stream().filter(item -> item.getTaskLocalVariables() != null && Objects.equals(
                item.getTaskLocalVariables().get(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_STATUS),
                cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum.RETURN.getStatus()))
                .sorted(Comparator.comparing(HistoricTaskInstance::getEndTime, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(item -> {
                    var user = item.getAssignee() != null && item.getAssignee().matches("[0-9]+") ? operators.get(Long.valueOf(item.getAssignee())) : null;
                    return new ClothingProcessDetailRespVO.ReworkRecord(item.getId(), item.getName(),
                            Objects.toString(item.getTaskLocalVariables().get("returnTargetNodeName"), "上游节点"),
                            Objects.toString(item.getTaskLocalVariables().get(cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants.TASK_VARIABLE_REASON), ""),
                            user == null ? "" : user.getNickname(), item.getEndTime());
                }).toList();
    }

    @Override
    public PageResult<ClothingTaskRespVO> getTaskPage(Long userId, ClothingTaskPageReqVO reqVO, String nodeKey) {
        ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromKey(nodeKey);
        if (nodeKey != null && node == null) throw exception(TASK_NODE_UNKNOWN);
        return queryNodePage(userId, reqVO, nodeKey);
    }

    @Override
    public PageResult<ClothingTaskRespVO> getConfiguredNodePage(Long userId, ClothingTaskPageReqVO reqVO, String nodeKey) {
        if (nodeKey == null || !nodeKey.matches("[A-Za-z_][A-Za-z0-9_.-]{0,99}")) throw exception(TASK_NODE_UNKNOWN);
        return queryNodePage(userId, reqVO, nodeKey);
    }

    private PageResult<ClothingTaskRespVO> queryNodePage(Long userId, ClothingTaskPageReqVO reqVO, String node) {
        AccessScope scope = getAccessScope(userId);
        LocalDateTime now = LocalDateTime.now();
        boolean nodeStatusFilter = reqVO.getNodeStatus() != null && !reqVO.getNodeStatus().isBlank();
        boolean claimFilter = reqVO.getClaimStatus() != null && !reqVO.getClaimStatus().isBlank();
        if (claimFilter && (node == null || !Set.of("WAIT_CLAIM", "CLAIMED").contains(reqVO.getClaimStatus())))
            cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig.invalid("领取状态无效或未指定节点");
        if (nodeStatusFilter && (node == null || !ClothingTaskNodeStatus.VALUES.contains(reqVO.getNodeStatus()))) {
            cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig.invalid("本节点状态无效或未指定查询节点");
        }
        if (Set.of(OVERDUE_EXPIRED, OVERDUE_NOT_EXPIRED, OVERDUE_UNKNOWN).contains(
                Objects.toString(reqVO.getDurationStatus(), "")) || nodeStatusFilter || claimFilter) {
            return getDerivedStatusFilteredPage(userId, reqVO, node, scope, now);
        }
        PageResult<ClothingTaskDO> page = taskMapper.selectPage(reqVO, node, userId, scope.all(), scope.deptIds());
        return new PageResult<>(buildResponses(userId, page.getList(), scope, node, now), page.getTotal());
    }

    private PageResult<ClothingTaskRespVO> getDerivedStatusFilteredPage(Long userId, ClothingTaskPageReqVO reqVO,
            String node, AccessScope scope, LocalDateTime now) {
        List<ClothingTaskDO> selected = new ArrayList<>();
        long offset = (long) (reqVO.getPageNo() - 1) * reqVO.getPageSize();
        long total = 0;
        Long beforeId = null;
        // 只扫描符合节点、权限、日期条件的候选，每批读取一次历史，不再逐行加载用户/活动任务。
        while (true) {
            List<ClothingTaskDO> candidates = taskMapper.selectDurationCandidates(reqVO,
                    node, userId, scope.all(), scope.deptIds(), beforeId);
            if (candidates.isEmpty()) break;
            Map<String, List<HistoricTaskInstance>> history = loadHistory(candidates, node != null);
            boolean filterNodeStatus = reqVO.getNodeStatus() != null && !reqVO.getNodeStatus().isBlank();
            boolean filterClaim = reqVO.getClaimStatus() != null && !reqVO.getClaimStatus().isBlank();
            Map<String, List<Task>> active = filterNodeStatus || filterClaim ? loadActiveTasks(candidates) : Map.of();
            for (ClothingTaskDO task : candidates) {
                if (filterClaim && active.getOrDefault(task.getProcessInstanceId(), List.of()).stream()
                        .filter(item -> node.equals(item.getTaskDefinitionKey()))
                        .filter(item -> !Boolean.TRUE.equals(reqVO.getOnlyMine()) || Objects.equals(String.valueOf(userId), item.getAssignee()))
                        .noneMatch(item -> reqVO.getClaimStatus().equals(claimInfo(item, task.getFreezePeriods(), System.currentTimeMillis()).status()))) continue;
                var taskHistory = history.getOrDefault(task.getProcessInstanceId(), List.of());
                if (filterNodeStatus && !reqVO.getNodeStatus().equals(ClothingTaskNodeStatus.calculate(node,
                        active.getOrDefault(task.getProcessInstanceId(), List.of()), taskHistory))) continue;
                if (reqVO.getDurationStatus() != null && !reqVO.getDurationStatus().isBlank()) {
                    String status = calculateDurationStatus(task, isLegacyNode(node) ? null : node, taskHistory, now);
                    if (!reqVO.getDurationStatus().equals(status)) continue;
                }
                if (total >= offset && selected.size() < reqVO.getPageSize()) selected.add(task);
                total++;
            }
            beforeId = candidates.get(candidates.size() - 1).getId();
        }
        return new PageResult<>(buildResponses(userId, selected, scope, node, now), total);
    }

    private List<ClothingTaskRespVO> buildResponses(Long userId, List<ClothingTaskDO> tasks,
            AccessScope scope, String node, LocalDateTime now) {
        if (tasks.isEmpty()) return List.of();
        Set<Long> creatorIds = tasks.stream().map(ClothingTaskDO::getCreator).filter(Objects::nonNull)
                .filter(id -> id.matches("[0-9]+")).map(Long::valueOf).collect(Collectors.toSet());
        Map<Long, AdminUserRespDTO> users = creatorIds.isEmpty() ? Map.of() : adminUserApi.getUserMap(creatorIds);
        Map<String, List<Task>> active = loadActiveTasks(tasks);
        Map<String, List<HistoricTaskInstance>> history = loadHistory(tasks, node != null);
        return tasks.stream().map(task -> {
            ClothingTaskRespVO resp = BeanUtils.toBean(task, ClothingTaskRespVO.class);
            resp.setDeadlineStatus(deadlineStatus(task.getProductDeadline(), now));
            List<HistoricTaskInstance> taskHistory = history.getOrDefault(task.getProcessInstanceId(), List.of());
            resp.setDurationStatus(calculateDurationStatus(task, null, taskHistory, now));
            resp.setSampleDeliveryDeadline(ClothingNodePlans.deadline(task.getNodePlans(), ClothingTaskNodeEnum.SAMPLE_DELIVERY));
            resp.setConfirmSampleDeadline(ClothingNodePlans.deadline(task.getNodePlans(), ClothingTaskNodeEnum.SAMPLE_CONFIRM));
            if (node != null) {
                resp.setQueriedNodeKey(node);
                resp.setNodeDeadline(ClothingNodePlans.deadlineByKey(task.getNodePlans(), node));
                resp.setNodeDeadlineStatus(deadlineStatus(resp.getNodeDeadline(), now));
                resp.setNodeDurationStatus(calculateDurationStatus(task, node, taskHistory, now));
            }
            AdminUserRespDTO creator = task.getCreator() != null && task.getCreator().matches("[0-9]+")
                    ? users.get(Long.valueOf(task.getCreator())) : null;
            resp.setCreatorName(creator == null ? null : creator.getNickname());
            List<Task> runtimeTasks = active.getOrDefault(task.getProcessInstanceId(), List.of()).stream()
                    .sorted(Comparator.comparing(Task::getId)).toList();
            if (node != null) resp.setNodeStatus(ClothingTaskNodeStatus.calculate(node, runtimeTasks, taskHistory));
            resp.setCurrentNodeKeys(runtimeTasks.stream().map(Task::getTaskDefinitionKey).distinct().toList());
            resp.setCurrentNodeNames(runtimeTasks.stream().map(Task::getName).filter(Objects::nonNull).distinct().toList());
            List<Task> nodeTasks = runtimeTasks.stream()
                    .filter(item -> node == null || node.equals(item.getTaskDefinitionKey())).toList();
            // 无运行时任务时清空响应中的旧缓存，不把已完成/已退回的节点继续展示为当前节点。
            resp.setCurrentNodeKey(nodeTasks.isEmpty() ? null : nodeTasks.get(0).getTaskDefinitionKey());
            resp.setCurrentNodeName(node == null ? (runtimeTasks.isEmpty() ? null : String.join("、", resp.getCurrentNodeNames()))
                    : nodeTasks.isEmpty() ? null : nodeTasks.get(0).getName());
            Task mine = nodeTasks.stream().filter(item -> !item.isSuspended())
                    .filter(item -> Objects.equals(item.getAssignee(), String.valueOf(userId))).findFirst().orElse(null);
            resp.setTodoTaskId(mine == null ? null : mine.getId());
            resp.setCanHandle(mine != null && !Boolean.TRUE.equals(task.getFrozen()) && STATUS_RUNNING.equals(task.getBusinessStatus()));
            var claim = claimInfo(mine, task.getFreezePeriods(), System.currentTimeMillis());
            if (mine != null && claim.required()) resp.setClaim(claim);
            resp.setCanClaim(Boolean.TRUE.equals(resp.getCanHandle()) && "WAIT_CLAIM".equals(claim.status()));
            if (claim.required() && !"CLAIMED".equals(claim.status())) resp.setCanHandle(false);
            resp.setWaitingClaimCount(nodeTasks.stream().filter(item -> "WAIT_CLAIM".equals(
                    claimInfo(item, task.getFreezePeriods(), System.currentTimeMillis()).status())).count());
            resp.setClaimedCount(nodeTasks.stream().filter(item -> "CLAIMED".equals(
                    claimInfo(item, task.getFreezePeriods(), System.currentTimeMillis()).status())).count());
            boolean owner = isOwner(userId, task);
            resp.setCanEdit(owner && isNodePlanEditable(task));
            resp.setCanEditNodePlans((owner || canManage(task, scope)) && isNodePlanEditable(task));
            resp.setCanTerminate(owner && STATUS_RUNNING.equals(task.getBusinessStatus()));
            resp.setCanRestart(owner && STATUS_TERMINATED.equals(task.getBusinessStatus()));
            resp.setCanFreeze((node == null || !nodeTasks.isEmpty())
                    && canManage(task, scope) && STATUS_RUNNING.equals(task.getBusinessStatus()));
            return resp;
        }).toList();
    }

    private Map<String, List<Task>> loadActiveTasks(List<ClothingTaskDO> tasks) {
        Map<String, List<Task>> active = new HashMap<>();
        List<String> processIds = tasks.stream().map(ClothingTaskDO::getProcessInstanceId)
                .filter(Objects::nonNull).distinct().toList();
        for (int start = 0; start < processIds.size(); start += 200) {
            flowableTaskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId())
                    .includeTaskLocalVariables().processInstanceIdIn(processIds.subList(start, Math.min(start + 200, processIds.size())))
                    .list().forEach(task -> active.computeIfAbsent(task.getProcessInstanceId(), key -> new ArrayList<>()).add(task));
        }
        return active;
    }

    private Map<String, List<HistoricTaskInstance>> loadHistory(List<ClothingTaskDO> tasks, boolean includeStatus) {
        List<String> processIds = tasks.stream().map(ClothingTaskDO::getProcessInstanceId)
                .filter(Objects::nonNull).distinct().toList();
        Map<String, List<HistoricTaskInstance>> history = new HashMap<>();
        for (int start = 0; start < processIds.size(); start += 200) {
            var query = historyService.createHistoricTaskInstanceQuery().taskTenantId(FlowableUtils.getTenantId())
                    .processInstanceIdIn(processIds.subList(start, Math.min(start + 200, processIds.size())));
            if (includeStatus) query.includeTaskLocalVariables();
            query.list().forEach(task -> history.computeIfAbsent(task.getProcessInstanceId(), key -> new ArrayList<>()).add(task));
        }
        return history;
    }

    private String deadlineStatus(LocalDateTime deadline, LocalDateTime now) {
        return deadline == null ? OVERDUE_UNKNOWN : deadline.isBefore(now) ? OVERDUE_EXPIRED : OVERDUE_NOT_EXPIRED;
    }

    private boolean isLegacyNode(String nodeKey) {
        ClothingTaskNodeEnum node = ClothingTaskNodeEnum.fromKey(nodeKey);
        return node != null && node.isLegacySample();
    }

    private String calculateDurationStatus(ClothingTaskDO task, String node,
            List<HistoricTaskInstance> history, LocalDateTime now) {
        long planned = ClothingNodePlans.plannedDurationByKey(task.getNodePlans(), node);
        List<HistoricTaskInstance> selected = history.stream()
                .filter(item -> node == null || node.equals(item.getTaskDefinitionKey())).toList();
        if (planned <= 0 || selected.isEmpty()) return OVERDUE_UNKNOWN;
        long nowMillis = now.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        long actual = ClothingTaskTiming.effective(selected, task.getFreezePeriods(), nowMillis);
        return actual > planned ? OVERDUE_EXPIRED : OVERDUE_NOT_EXPIRED;
    }

    private Task getActiveTask(String processInstanceId) {
        if (processInstanceId == null) {
            return null;
        }
        List<Task> tasks = flowableTaskService.createTaskQuery().processInstanceId(processInstanceId)
                .active().includeTaskLocalVariables().list();
        return CollUtil.getFirst(tasks);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void approveTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO) {
        ClothingTaskDO businessTask = validateOperation(userId, expectedNodeKey, reqVO);
        Task bpmTask = bpmTaskService.getTask(reqVO.getTaskId());
        reqVO.setVariables(sanitizeNodeVariables(reqVO.getVariables()));
        bpmTaskService.approveTask(userId, new BpmTaskApproveReqVO().setId(reqVO.getTaskId())
                .setReason(reqVO.getReason()).setVariables(reqVO.getVariables())
                .setNextAssignees(reqVO.getNextAssignees()).setAttachments(reqVO.getAttachments()));
        saveNodeRecord(userId, businessTask, bpmTask, reqVO, STATUS_APPROVE);
        syncCurrentNode(businessTask.getId(), businessTask.getProcessInstanceId());
        // 审批完成后预热下游页面的下载包；事务提交后再执行，不阻塞审批
        String processInstanceId = businessTask.getProcessInstanceId();
        String completedNodeKey = bpmTask.getTaskDefinitionKey();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            downloadPackageService.prebuild(processInstanceId, completedNodeKey, userId);
                        }
                    });
        } else {
            downloadPackageService.prebuild(processInstanceId, completedNodeKey, userId);
        }
    }

    private Map<String, Object> sanitizeNodeVariables(Map<String, Object> variables) {
        Map<String, Object> result = new HashMap<>();
        if (variables != null) {
            result.putAll(variables);
            PROTECTED_PROCESS_VARIABLES.forEach(result::remove);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rejectTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO) {
        reqVO.setVariables(Map.of());
        cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageReturnPolicy.requireReason(reqVO.getReason());
        ClothingTaskDO businessTask = validateOperation(userId, expectedNodeKey, reqVO);
        Task bpmTask = bpmTaskService.getTask(reqVO.getTaskId());
        bpmTaskService.saveTaskFormHistory(userId, reqVO.getTaskId(), reqVO.getHistoryFormVariables(), reqVO.getHistoryFormReason());
        bpmTaskService.rejectTask(userId, new BpmTaskRejectReqVO().setId(reqVO.getTaskId())
                .setReason(reqVO.getReason()).setAttachments(reqVO.getAttachments()));
        // 旧拒绝策略可能实际退回到上游，不能统一标成驳回结束。
        boolean returned = getActiveTask(businessTask.getProcessInstanceId()) != null;
        saveNodeRecord(userId, businessTask, bpmTask, reqVO, returned ? "RETURN" : STATUS_REJECT);
        syncAfterRejection(businessTask, returned);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reworkTask(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO, String targetNodeKey, boolean endProcess) {
        cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageReturnPolicy.requireReason(reqVO.getReason());
        ClothingTaskDO businessTask = validateOperation(userId, expectedNodeKey, reqVO);
        Task bpmTask = bpmTaskService.getTask(reqVO.getTaskId());
        bpmTaskService.saveTaskFormHistory(userId, reqVO.getTaskId(), reqVO.getHistoryFormVariables(), reqVO.getHistoryFormReason());
        reqVO.setVariables(Map.of());
        if (endProcess) {
            bpmTaskService.rejectTask(userId, new BpmTaskRejectReqVO().setId(reqVO.getTaskId()).setReason(reqVO.getReason()), true);
        } else {
            bpmTaskService.returnTask(userId, new cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO()
                    .setId(reqVO.getTaskId()).setTargetTaskDefinitionKey(targetNodeKey).setReason(reqVO.getReason()));
        }
        saveNodeRecord(userId, businessTask, bpmTask, reqVO, endProcess ? STATUS_REJECT : "RETURN");
        syncAfterRejection(businessTask, getActiveTask(businessTask.getProcessInstanceId()) != null);
    }

    private void syncAfterRejection(ClothingTaskDO businessTask, boolean running) {
        taskMapper.updateById(new ClothingTaskDO().setId(businessTask.getId()).setBusinessStatus(running ? STATUS_RUNNING : STATUS_REJECT));
        syncCurrentNode(businessTask.getId(), businessTask.getProcessInstanceId());
    }

    private ClothingTaskDO validateOperation(Long userId, String expectedNodeKey, ClothingTaskApproveReqVO reqVO) {
        ClothingTaskDO businessTask = taskMapper.selectForUpdate(reqVO.getBusinessId());
        if (businessTask == null) throw exception(TASK_NOT_EXISTS);
        if (Boolean.TRUE.equals(businessTask.getFrozen())) {
            throw exception(TASK_FROZEN);
        }
        if (!Objects.equals(businessTask.getProcessInstanceId(), reqVO.getProcessInstanceId())) {
            throw exception(TASK_PROCESS_NOT_MATCH);
        }
        Task bpmTask = bpmTaskService.validateTask(userId, reqVO.getTaskId());
        if (!Objects.equals(bpmTask.getAssignee(), String.valueOf(userId))) {
            throw exception(TASK_ACCESS_DENIED);
        }
        if (!Objects.equals(bpmTask.getProcessInstanceId(), reqVO.getProcessInstanceId())) {
            throw exception(TASK_PROCESS_NOT_MATCH);
        }
        if (!Objects.equals(bpmTask.getTaskDefinitionKey(), expectedNodeKey)) {
            throw exception(TASK_NODE_NOT_MATCH);
        }
        return businessTask;
    }

    private void saveNodeRecord(Long userId, ClothingTaskDO businessTask, Task bpmTask,
                                ClothingTaskApproveReqVO reqVO, String status) {
        nodeRecordMapper.insert(new ClothingTaskNodeRecordDO().setBusinessId(businessTask.getId())
                .setProcessInstanceId(businessTask.getProcessInstanceId()).setTaskId(bpmTask.getId())
                .setNodeKey(bpmTask.getTaskDefinitionKey()).setNodeName(bpmTask.getName())
                .setFormVariables(reqVO.getVariables()).setOperatorId(userId).setOperateTime(LocalDateTime.now())
                .setReason(reqVO.getReason()).setStatus(status));
    }

    private void syncCurrentNode(Long businessId, String processInstanceId) {
        Task next = getActiveTask(processInstanceId);
        ClothingTaskDO update = new ClothingTaskDO().setId(businessId);
        if (next == null) {
            taskMapper.clearCurrentNode(businessId);
            return;
        } else {
            update.setCurrentNodeKey(next.getTaskDefinitionKey()).setCurrentNodeName(next.getName());
        }
        taskMapper.updateById(update);
    }

    @Override
    public void validateManagerAccess(Long userId, Long id) { requireManager(userId, validateTaskExists(id)); }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void freezeTask(Long userId, Long id, String reason) {
        ClothingTaskDO task = taskMapper.selectForUpdate(id);
        if (task == null) throw exception(TASK_NOT_EXISTS);
        requireManager(userId, task);
        if (!STATUS_RUNNING.equals(task.getBusinessStatus())) throw exception(TASK_ACCESS_DENIED);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500)
            throw exception(cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.NODE_PAGE_INVALID, "冻结原因必填且不超过500字");
        if (Boolean.TRUE.equals(task.getFrozen())) return; // 重复点击不创建重复区间。
        List<ClothingTaskTiming.FreezePeriod> periods = new ArrayList<>(task.getFreezePeriods() == null ? List.of() : task.getFreezePeriods());
        periods.add(new ClothingTaskTiming.FreezePeriod().setStartTime(System.currentTimeMillis()).setFrozenBy(userId).setReason(reason.trim()));
        taskMapper.updateById(new ClothingTaskDO().setId(id).setFrozen(true).setFreezeReason(reason.trim()).setFreezePeriods(periods));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unfreezeTask(Long userId, Long id) {
        ClothingTaskDO task = taskMapper.selectForUpdate(id);
        if (task == null) throw exception(TASK_NOT_EXISTS);
        requireManager(userId, task);
        if (!Boolean.TRUE.equals(task.getFrozen())) return;
        List<ClothingTaskTiming.FreezePeriod> periods = new ArrayList<>(task.getFreezePeriods() == null ? List.of() : task.getFreezePeriods());
        long now = System.currentTimeMillis();
        periods.stream().filter(period -> period.getEndTime() == null).forEach(period -> period.setEndTime(now).setUnfrozenBy(userId));
        taskMapper.updateById(new ClothingTaskDO().setId(id).setFrozen(false).setFreezePeriods(periods));
        taskMapper.clearFreezeReason(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void terminateTask(Long userId, Long id) {
        ClothingTaskDO task = taskMapper.selectForUpdate(id);
        if (task == null) throw exception(TASK_NOT_EXISTS);
        requireOwner(userId, task);
        if (task.getProcessInstanceId() == null) {
            throw exception(TASK_PROCESS_NOT_STARTED);
        }
        processInstanceApi.cancelProcessInstanceByStartUser(userId, task.getProcessInstanceId(), "业务任务终止");
        taskMapper.updateById(new ClothingTaskDO().setId(id).setBusinessStatus(STATUS_TERMINATED)
                .setCurrentNodeKey(null).setCurrentNodeName(null));
        taskMapper.clearCurrentNode(id);
        closeFreezeOnCompletion(task);
    }

    @Override
    public void deleteTask(Long userId, Long id) {
        ClothingTaskDO task = validateTaskExists(id);
        requireOwner(userId, task);
        if (!STATUS_DRAFT.equals(task.getBusinessStatus())) {
            throw exception(TASK_NOT_DRAFT);
        }
        taskMapper.deleteById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProcessStatus(Long id, Integer status) {
        ClothingTaskDO business = taskMapper.selectForUpdate(id);
        if (business == null) throw exception(TASK_NOT_EXISTS);
        String businessStatus = BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(status) ? STATUS_APPROVE
                : BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(status) ? STATUS_REJECT
                : BpmProcessInstanceStatusEnum.CANCEL.getStatus().equals(status) ? STATUS_TERMINATED : STATUS_RUNNING;
        taskMapper.updateById(new ClothingTaskDO().setId(id).setBusinessStatus(businessStatus)
                .setCurrentNodeKey(null).setCurrentNodeName(null));
        if (STATUS_RUNNING.equals(businessStatus)) {
            ClothingTaskDO task = taskMapper.selectById(id);
            syncCurrentNode(id, task.getProcessInstanceId());
        } else {
            taskMapper.clearCurrentNode(id);
            closeFreezeOnCompletion(business);
        }
    }

    private void closeFreezeOnCompletion(ClothingTaskDO task) {
        if (!Boolean.TRUE.equals(task.getFrozen())) return;
        List<ClothingTaskTiming.FreezePeriod> periods = new ArrayList<>(task.getFreezePeriods() == null ? List.of() : task.getFreezePeriods());
        long now = System.currentTimeMillis();
        periods.stream().filter(period -> period.getEndTime() == null).forEach(period -> period.setEndTime(now));
        taskMapper.updateById(new ClothingTaskDO().setId(task.getId()).setFrozen(false).setFreezePeriods(periods));
        taskMapper.clearFreezeReason(task.getId());
    }

    // The model specifies candidates; the Flowable runtime assignee is the authority for task access.
    // Manager scope is explicit: unrelated roles with broad department scope cannot grant clothing access.
    private record AccessScope(boolean all, Set<Long> deptIds) { }

    private AccessScope getAccessScope(Long userId) {
        boolean manager = permissionService.hasAnyPermissions(userId, "clothing:task:manage");
        DeptDataPermissionRespDTO dept = manager ? permissionService.getDeptDataPermission(userId) : null;
        return new AccessScope(dept != null && Boolean.TRUE.equals(dept.getAll()),
                dept == null || dept.getDeptIds() == null ? Set.of() : dept.getDeptIds());
    }

    private boolean canManage(ClothingTaskDO task, AccessScope scope) {
        return scope.all() || task.getDeptId() != null && scope.deptIds().contains(task.getDeptId());
    }

    private boolean isOwner(Long userId, ClothingTaskDO task) {
        return Objects.equals(task.getCreator(), String.valueOf(userId));
    }

    private boolean canRead(Long userId, ClothingTaskDO task, AccessScope scope) {
        if (isOwner(userId, task) || canManage(task, scope)) return true;
        if (task.getProcessInstanceId() == null) return false;
        return flowableTaskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId())
                .processInstanceId(task.getProcessInstanceId()).taskAssignee(String.valueOf(userId)).count() > 0
                || historyService.createHistoricTaskInstanceQuery().taskTenantId(FlowableUtils.getTenantId())
                .processInstanceId(task.getProcessInstanceId()).taskAssignee(String.valueOf(userId)).finished().count() > 0;
    }

    private void requireOwner(Long userId, ClothingTaskDO task) {
        if (!isOwner(userId, task)) {
            throw exception(TASK_ACCESS_DENIED);
        }
    }

    private void requireManager(Long userId, ClothingTaskDO task) {
        if (!canManage(task, getAccessScope(userId))) {
            throw exception(TASK_ACCESS_DENIED);
        }
    }

    private RuntimeException translateStyleNoConflict(DuplicateKeyException ex, String styleNo) {
        // 兼容尚未执行取消款号唯一索引升级脚本的数据库，避免返回通用服务器错误。
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains("uk_style_no_tenant")) {
                return exception(TASK_STYLE_NO_EXISTS, styleNo);
            }
        }
        return ex;
    }

    private ClothingTaskDO validateTaskExists(Long id) {
        ClothingTaskDO task = taskMapper.selectById(id);
        if (task == null) {
            throw exception(TASK_NOT_EXISTS);
        }
        return task;
    }

}
