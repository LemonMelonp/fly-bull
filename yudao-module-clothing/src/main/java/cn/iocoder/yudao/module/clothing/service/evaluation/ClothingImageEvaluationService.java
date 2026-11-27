package cn.iocoder.yudao.module.clothing.service.evaluation;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.clothing.controller.admin.evaluation.ClothingImageEvaluationController.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.evaluation.ClothingImageEvaluationMapper;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingWorkflowTransferGuard;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import jakarta.annotation.Resource;
import org.flowable.engine.*;
import org.flowable.task.api.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.AI_IMAGE_REVIEW_INVALID;

/** 评价独立于表单草稿。图片身份跨节点保持不变，评价轮次绑定真实 taskId 和作者。 */
@Service
public class ClothingImageEvaluationService {
    @Resource private ClothingImageEvaluationMapper mapper;
    @Resource private ClothingTaskMapper businessMapper;
    @Resource @Lazy private ClothingTaskService businessService;
    @Resource @Lazy private ClothingWorkflowTransferGuard workflowGuard;
    @Resource @Lazy private BpmTaskService bpmTaskService;
    @Resource private cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService styleAssignmentService;
    @Resource private BpmFormService formService;
    @Resource private TaskService taskService;
    @Resource private HistoryService historyService;
    @Resource private RepositoryService repositoryService;
    @Resource private AiImageMapper imageMapper;
    @Resource private AiImageGenerationTaskMapper generationMapper;
    @Resource private FileMapper fileMapper;
    @Resource private AdminUserApi userApi;
    @Resource private cn.iocoder.yudao.module.system.api.permission.PermissionApi permissionApi;
    @Resource private cn.iocoder.yudao.module.clothing.dal.mysql.resource.ClothingReferenceMapper referenceMapper;
    @Resource private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingTaskClaimService claimService;

    private record Context(TaskInfo task, Map<String, Object> rule, String stage, BpmTaskRespVO visible,
                           String mainStyleNo) { }

    /** 修图人可查看本人款式的历轮正式意见，包括已替换的旧图；草稿仅在本轮展示。 */
    public RetouchContext retouchContext(Long userId, RetouchQuery request) {
        Context context = context(userId, request.getTaskId(), request.getField());
        require(context.stage().startsWith("RETOUCH_"), "当前字段不是修图成果");
        Set<String> styleIds = new HashSet<>();
        Map<String, Object> values = new HashMap<>(object(context.visible().getFormVariables()));
        values.putAll(object(context.visible().getInputSlotValues()));
        rows(object(values.get(request.getField())).get("items")).forEach(item -> styleIds.add(text(item.get("styleId"))));
        String sourceField = text(object(context.rule().get("props")).get("styleSourceField"));
        Object source = "RETOUCH_RESULT".equals(context.stage()) ? values.get(sourceField) : null;
        List<Map<String, Object>> styles = source instanceof List<?> ? rows(source)
                : rows(object(source).getOrDefault("styles", object(source).getOrDefault("assignments", object(source).get("items"))));
        for (var style : styles) {
            String id = text(style.get("sourceStyleId"));
            if (id.isBlank()) id = text(style.getOrDefault("styleId", style.getOrDefault("itemId", style.get("id"))));
            styleIds.add(id);
        }
        styleIds.remove("");
        Date sourceStartedAt = context.task().getCreateTime();
        if ("RETOUCH_REVIEW".equals(context.stage())) {
            var snapshot = styleAssignmentService.retouchReviewSource(context.task(), request.getField(), styleIds,
                    repositoryService.getBpmnModel(context.task().getProcessDefinitionId()));
            if (snapshot != null) {
                styles = snapshot.styles();
                sourceStartedAt = snapshot.startedAt();
            }
        }
        var historical = context.task() instanceof org.flowable.task.api.history.HistoricTaskInstance item ? item : null;
        LocalDateTime cutoff = historical != null && historical.getEndTime() != null
                ? LocalDateTime.ofInstant(historical.getEndTime().toInstant(), java.time.ZoneId.systemDefault()) : null;
        var records = mapper.forRetouchStyles(context.task().getProcessInstanceId(), styleIds).stream()
                .filter(row -> "SUBMITTED".equals(row.getStatus())
                        && (cutoff == null || Objects.equals(row.getTaskId(), request.getTaskId())
                            || row.getSubmittedAt() != null && !row.getSubmittedAt().isAfter(cutoff))
                        || Objects.equals(row.getTaskId(), request.getTaskId())
                            && Objects.equals(row.getField(), request.getField()) && Objects.equals(row.getUserId(), userId))
                .toList();
        boolean canComment = "RETOUCH_REVIEW".equals(context.stage()) && context.task() instanceof Task
                && Objects.equals(context.task().getAssignee(), String.valueOf(userId));
        if (canComment) {
            try { claimService.checkClaimedForRead(userId, (Task) context.task()); }
            catch (cn.iocoder.yudao.framework.common.exception.ServiceException ex) { canComment = false; }
        }
        return new RetouchContext().setCanComment(canComment).setRecords(records)
                .setSourceImages(retouchSourceImages(context, styles, sourceStartedAt))
                .setImageNames(retouchImageNames(values.get(request.getField()), records));
    }

    /** 文件存储使用随机名称，展示名从已授权的本轮/历史修图地址关联素材记录恢复。 */
    private Map<String, String> retouchImageNames(Object value, List<ClothingImageEvaluationDO> records) {
        Set<String> urls = new HashSet<>();
        rows(object(value).get("items")).forEach(item -> list(item.get("retouchedImages"))
                .forEach(url -> urls.add(text(url))));
        records.forEach(row -> urls.add(text(row.getImageUrl())));
        urls.remove("");
        Map<String, String> names = new LinkedHashMap<>();
        if (urls.isEmpty()) return names;
        referenceMapper.selectByUrls(urls).forEach(resource -> {
            if (urls.contains(resource.getUrl()) && !text(resource.getName()).isBlank())
                names.putIfAbsent(resource.getUrl(), resource.getName());
        });
        return names;
    }

    /** 展示本人分发快照中的全部审核候选图，包含未勾选图；不改变原审核选图及修图提交契约。 */
    private List<RetouchSourceImage> retouchSourceImages(Context context, List<Map<String, Object>> styles, Date sourceStartedAt) {
        List<RetouchSourceImage> images = new ArrayList<>();
        for (var style : styles) {
            if (!"CONFIRMED".equals(style.get("status"))) continue;
            String styleId = text(style.get("sourceStyleId"));
            if (styleId.isBlank()) styleId = text(style.get("id"));
            if (styleId.isBlank()) continue;
            Map<String, String> candidates = new LinkedHashMap<>();
            rows(style.get("candidates")).forEach(image -> candidates.put(text(image.get("id")), text(image.get("url"))));
            Set<String> selected = new LinkedHashSet<>();
            if (style.get("selectedResultIds") instanceof List<?> ids) ids.forEach(id -> selected.add(text(id)));
            Set<String> candidateUrls = new HashSet<>();
            for (var candidate : candidates.entrySet()) {
                String url = candidate.getValue();
                if (candidate.getKey().isBlank() || !(url.startsWith("https://") || url.startsWith("http://"))) continue;
                candidateUrls.add(url);
                images.add(new RetouchSourceImage().setStyleId(styleId).setResultId(candidate.getKey()).setUrl(url)
                        .setSelected(selected.contains(candidate.getKey())).setRecords(List.of()));
            }
            // 兼容早期只保留选中地址、没有完整候选图的冻结快照。
            for (Object raw : list(style.get("selectedImageUrls"))) {
                String url = text(raw);
                if (!(url.startsWith("https://") || url.startsWith("http://")) || !candidateUrls.add(url)) continue;
                images.add(new RetouchSourceImage().setStyleId(styleId).setResultId("").setUrl(url)
                        .setSelected(true).setRecords(List.of()));
            }
        }
        if (images.isEmpty()) return images;
        // 任务开始时上游已冻结；退回后同一张图的新意见不能倒灌进旧分发轮次。
        LocalDateTime cutoff = sourceStartedAt == null ? null
                : LocalDateTime.ofInstant(sourceStartedAt.toInstant(), java.time.ZoneId.systemDefault());
        if (cutoff == null) return images;
        var records = mapper.forRetouchSourceImages(context.task().getProcessInstanceId(),
                images.stream().map(RetouchSourceImage::getStyleId).collect(java.util.stream.Collectors.toSet()),
                images.stream().map(RetouchSourceImage::getUrl).collect(java.util.stream.Collectors.toSet()));
        for (var image : images) {
            if (image.getResultId().isBlank()) continue; // 旧快照缺少身份时仍展示图片，但不能按地址猜评价归属。
            image.setRecords(records.stream()
                    .filter(row -> "SUBMITTED".equals(row.getStatus()) && Set.of("GENERATION", "REVIEW").contains(row.getStage()))
                    .filter(row -> row.getSubmittedAt() != null && !row.getSubmittedAt().isAfter(cutoff))
                    .filter(row -> image.getStyleId().equals(text(row.getSourceStyleId()).isBlank() ? row.getStyleId() : row.getSourceStyleId())
                            && image.getResultId().equals(row.getResultId()) && image.getUrl().equals(row.getImageUrl()))
                    .map(row -> row.setMainStyleNo(context.mainStyleNo())).toList());
        }
        fillMainImageLabels(context.task().getProcessInstanceId(),
                images.stream().flatMap(image -> image.getRecords().stream()).toList(), cutoff);
        return images;
    }

    /** 查询完整审核范围再计算名称，分款修图仅返回其中一张时也不重新编号。 */
    private void fillMainImageLabels(String instanceId, List<ClothingImageEvaluationDO> records, LocalDateTime cutoff) {
        Set<String> tasks = new HashSet<>();
        records.stream().filter(row -> "REVIEW".equals(row.getStage()) && row.getMainImageNo() != null)
                .forEach(row -> tasks.add(row.getTaskId()));
        if (tasks.isEmpty()) return;
        var peers = mapper.forMainImageLabels(instanceId, tasks).stream()
                .filter(row -> cutoff == null || !"SUBMITTED".equals(row.getStatus())
                        || row.getSubmittedAt() != null && !row.getSubmittedAt().isAfter(cutoff)).toList();
        labelMainImages(records, peers);
    }

    /** 仅供已完成下载授权的服务使用；正式评价按来源时间截断，编号仍查询完整审核范围。 */
    public List<ClothingImageEvaluationDO> downloadEvaluations(String instanceId, Set<String> styleIds,
            Set<String> urls, LocalDateTime cutoff) {
        if (cutoff == null) return List.of();
        var records = mapper.forRetouchSourceImages(instanceId, styleIds, urls).stream()
                .filter(row -> "SUBMITTED".equals(row.getStatus())
                    && Set.of("REVIEW", "GENERATION").contains(row.getStage()))
                .filter(row -> row.getSubmittedAt() != null && !row.getSubmittedAt().isAfter(cutoff))
                .sorted(Comparator.comparing(ClothingImageEvaluationDO::getId).reversed()).toList();
        fillMainImageLabels(instanceId, records, cutoff);
        return records;
    }

    static void labelMainImages(List<ClothingImageEvaluationDO> records, List<ClothingImageEvaluationDO> peers) {
        Map<Long, ClothingImageEvaluationDO> unique = new LinkedHashMap<>();
        peers.forEach(row -> unique.put(row.getId(), row));
        records.forEach(row -> unique.put(row.getId(), row));
        Map<List<String>, List<ClothingImageEvaluationDO>> groups = new HashMap<>();
        unique.values().stream().filter(row -> "REVIEW".equals(row.getStage()) && row.getMainImageNo() != null)
                .sorted(Comparator.comparing(ClothingImageEvaluationDO::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(row -> groups.computeIfAbsent(mainImageGroup(row), key -> new ArrayList<>()).add(row));
        for (var row : records) {
            row.setMainImageLabel(null);
            if (row.getMainImageNo() == null) continue;
            var group = groups.getOrDefault(mainImageGroup(row), List.of());
            int index = java.util.stream.IntStream.range(0, group.size())
                    .filter(i -> Objects.equals(group.get(i).getId(), row.getId())).findFirst().orElse(0);
            row.setMainImageLabel("主图" + row.getMainImageNo() + (group.size() > 1 ? "-" + (index + 1) : ""));
        }
    }

    private static List<String> mainImageGroup(ClothingImageEvaluationDO row) {
        return List.of(text(row.getTaskId()), text(row.getField()), text(row.getUserId()),
                text(row.getStatus()), text(row.getMainImageNo()));
    }

    public List<ClothingImageEvaluationDO> list(Long userId, Query request) {
        Context context = context(userId, request.getTaskId(), request.getField());
        if (context.stage().startsWith("RETOUCH_")) {
            // 修图历史按服务端的本人款式范围读取，不能用客户端伪造的图片 key 扩大范围。
            var allowed = retouchContext(userId, new RetouchQuery().setTaskId(request.getTaskId()).setField(request.getField())).getRecords();
            Set<String> requested = new HashSet<>();
            request.getImages().forEach(image -> requested.add(imageKey(context.task().getProcessInstanceId(), image)));
            return allowed.stream().filter(row -> requested.contains(row.getImageKey())).toList();
        }
        Set<String> keys = new HashSet<>();
        for (Image image : request.getImages()) keys.add(imageKey(context.task().getProcessInstanceId(), image));
        // 历史页面只读当时已有的记录，后续轮次的意见不能倒灌到旧审批页面。
        var historical = context.task() instanceof org.flowable.task.api.history.HistoricTaskInstance item ? item : null;
        LocalDateTime cutoff = historical != null && historical.getEndTime() != null
                ? LocalDateTime.ofInstant(historical.getEndTime().toInstant(), java.time.ZoneId.systemDefault()) : null;
        var records = mapper.forImages(context.task().getProcessInstanceId(), keys).stream()
                .filter(row -> "SUBMITTED".equals(row.getStatus())
                        || (Objects.equals(row.getUserId(), userId) && Objects.equals(row.getTaskId(), request.getTaskId())
                            && Objects.equals(row.getField(), request.getField()))
                        || (context.task() instanceof Task current && Objects.equals(current.getAssignee(), String.valueOf(userId))
                            && Objects.equals(row.getTaskId(), request.getTaskId()) && Objects.equals(row.getField(), request.getField())))
                .filter(row -> cutoff == null || (row.getSubmittedAt() != null && !row.getSubmittedAt().isAfter(cutoff))
                        || (Objects.equals(row.getTaskId(), request.getTaskId()) && Objects.equals(row.getUserId(), userId)))
                .map(row -> row.setMainStyleNo(context.mainStyleNo()))
                .toList();
        fillMainImageLabels(context.task().getProcessInstanceId(), records, cutoff);
        return records;
    }

    @Transactional(rollbackFor = Exception.class)
    public ClothingImageEvaluationDO save(Long userId, Save request) {
        Task task = workflowGuard.evaluationTask(userId, request.getTaskId());
        Context context = context(userId, request.getTaskId(), request.getField());
        require(task.getProcessInstanceId().equals(context.task().getProcessInstanceId()), "待办上下文发生变化，请刷新");
        boolean retouch = "RETOUCH_REVIEW".equals(context.stage());
        require(retouch || !Boolean.TRUE.equals(object(context.rule().get("props")).get("disabled"))
                && !Boolean.TRUE.equals(object(context.rule().get("props")).get("readonly")), "当前字段只读");
        Map<String, String> permissions = BpmnModelUtils.parseFormFieldsPermission(repositoryService.getBpmnModel(
                task.getProcessDefinitionId()), task.getTaskDefinitionKey());
        String permission = permissions == null ? null : permissions.get(request.getField());
        require(permission == null || "2".equals(permission) || retouch && "1".equals(permission), "当前字段没有编辑权限");
        require(!context.stage().startsWith("RETOUCH_") || retouch && request.getRating() == null,
                "修图审核仅支持评论，修图执行及历史记录不可评论");
        require(request.getRating() == null || (request.getRating() >= 1 && request.getRating() <= 5), "评分必须为1至5星");
        require(request.getMainImageNo() == null || "REVIEW".equals(context.stage()), "仅AI生图审核支持设置主图序号");
        require(request.getMainImageNo() == null || (request.getMainImageNo() >= 1 && request.getMainImageNo() <= 5),
                "主图序号必须为1至5");
        require(request.getCommentText() != null && request.getCommentText().length() <= 500, "评论最多500字");
        require(!"GENERATION".equals(context.stage()) || request.getCommentText().isBlank(), "生图阶段仅支持评分");
        BpmTaskRespVO visible = bpmTaskService.getTodoTask(userId, task.getId(), task.getProcessInstanceId());
        require(visible != null, "当前待办已结束");
        verifyImage(task, context, visible, request.getImage());
        String key = imageKey(task.getProcessInstanceId(), request.getImage());
        // evaluationTask 已持有业务行锁，保留当前读及版本校验以防止并发覆盖评价。
        List<ClothingImageEvaluationDO> currentRows = mapper.forTaskForUpdate(task.getId(), userId);
        ClothingImageEvaluationDO row = currentRows.stream()
                .filter(item -> request.getField().equals(item.getField()) && key.equals(item.getImageKey()))
                .findFirst().orElse(null);
        require(row == null ? request.getVersion() == 0 : "DRAFT".equals(row.getStatus())
                && Objects.equals(row.getVersion(), request.getVersion()), "评价已在其他页面更新，请刷新后重试");
        if (row == null) {
            row = new ClothingImageEvaluationDO();
            Image image = request.getImage();
            row.setProcessInstanceId(task.getProcessInstanceId()); row.setTaskId(task.getId());
            row.setNodeKey(task.getTaskDefinitionKey()); row.setField(request.getField()); row.setStage(context.stage());
            row.setStyleId(image.getStyleId()); row.setSourceStyleId(text(image.getSourceStyleId()));
            row.setBatchId(text(image.getBatchId())); row.setBatchNo(image.getBatchNo());
            row.setResultId(image.getResultId()); row.setImageUrl(image.getUrl()); row.setImageKey(key);
            row.setUserId(userId);
            var user = userApi.getUser(userId);
            row.setUserName(user == null ? String.valueOf(userId) : user.getNickname());
            row.setStatus("DRAFT"); row.setOutcome(""); row.setVersion(0);
        }
        row.setRating(request.getRating()); row.setCommentText(request.getCommentText().trim());
        row.setMainImageNo(request.getMainImageNo());
        row.setVersion(row.getVersion() + 1);
        if (row.getId() == null) mapper.insert(row); else mapper.updateById(row);
        row.setMainStyleNo(context.mainStyleNo());
        labelMainImages(List.of(row), currentRows);
        return row;
    }

    /** 在现有服装业务锁及审批事务中执行；后续审批失败会一起回滚，不改变原审批分支。 */
    public void submit(Long userId, Task task, Map<String, Object> variables, String outcome) {
        if (userId == null || task == null || task.getDelegationState() != null || !supported(task)) return;
        List<ClothingImageEvaluationDO> rows = mapper.forTaskForUpdate(task.getId(), userId).stream()
                .filter(row -> "DRAFT".equals(row.getStatus())).toList();
        if (rows.isEmpty()) return;
        LocalDateTime now = LocalDateTime.now();
        for (ClothingImageEvaluationDO row : rows) {
            if ("RETOUCH_REVIEW".equals(row.getStage())) {
                Context context = context(userId, task.getId(), row.getField());
                require("RETOUCH_REVIEW".equals(context.stage()), "当前待办不是修图审核");
                verifyImage(task, context, context.visible(), new Image().setStyleId(row.getStyleId())
                        .setResultId(row.getResultId()).setUrl(row.getImageUrl()));
                row.setStatus("SUBMITTED"); row.setOutcome(outcome); row.setSubmittedAt(now);
                mapper.updateById(row);
                continue;
            }
            if ("APPROVE".equals(outcome)) {
                Map<String, Object> style = rows(object(object(variables).get(row.getField())).get("styles")).stream()
                        .filter(item -> row.getStyleId().equals(text(item.get("id")))).findFirst().orElse(null);
                // 已删除的结果保留草稿，不冒充本次正式送审成果。
                if (style == null || !containsImage(style, row)) continue;
                Object version = object(style.get("evaluationVersions")).get(row.getResultId());
                require(version instanceof Number && ((Number) version).intValue() == row.getVersion(),
                        "图片评价已更新，请刷新并重新确认本款结果后再提交");
            }
            row.setStatus("SUBMITTED"); row.setOutcome(outcome); row.setSubmittedAt(now);
            mapper.updateById(row);
        }
    }

    private boolean supported(Task task) {
        if (task.getFormKey() == null || !task.getFormKey().matches("[0-9]+")) return false;
        var form = formService.getFormVersion(Long.valueOf(task.getFormKey()));
        List<Map<String, Object>> rules = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(field -> collect(JsonUtils.parseObject(field, Object.class), rules));
        return retouchReview(task) || rules.stream().anyMatch(rule -> stage(rule) != null);
    }

    private Context context(Long userId, String taskId, String field) {
        TaskInfo task = taskService.createTaskQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
        if (task == null) task = historyService.createHistoricTaskInstanceQuery().includeTaskLocalVariables().taskId(taskId)
                .taskTenantId(FlowableUtils.getTenantId()).singleResult();
        require(task != null && task.getProcessDefinitionId().startsWith(ClothingTaskService.PROCESS_DEFINITION_KEY + ":"), "待办不存在或不属于服装流程");
        var business = businessMapper.selectOne(cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO::getProcessInstanceId,
                task.getProcessInstanceId());
        require(business != null, "业务不存在");
        businessService.getTask(userId, business.getId());
        require(task.getFormKey() != null && task.getFormKey().matches("[0-9]+"), "当前待办无发布表单");
        var form = formService.getFormVersion(Long.valueOf(task.getFormKey()));
        List<Map<String, Object>> rules = new ArrayList<>();
        if (form != null && form.getFields() != null) form.getFields().forEach(value -> collect(JsonUtils.parseObject(value, Object.class), rules));
        var matches = rules.stream().filter(rule -> field.equals(text(rule.get("field"))) && stage(rule) != null).toList();
        if (matches.size() == 1) return new Context(task, matches.get(0), stage(matches.get(0)), null,
                text(business.getStyleNo()).trim());
        // 输入槽位在发布表单中尚未物化，必须使用服务端解析的真实来源，不能相信客户端 props。
        require(retouchReview(task) || retouchExecution(task), "评价字段不属于当前发布表单");
        require(form != null, "当前待办的发布表单不存在");
        BpmTaskRespVO visible;
        if (task instanceof Task) {
            visible = bpmTaskService.getTodoTask(userId, taskId, task.getProcessInstanceId());
        } else {
            visible = new BpmTaskRespVO().setFormFields(form.getFields()).setFormVariables(FlowableUtils.getTaskFormVariable(task));
            bpmTaskService.populateHistoricTaskForm((org.flowable.task.api.history.HistoricTaskInstance) task,
                    visible, bpmTaskService.getTaskListByProcessInstanceId(task.getProcessInstanceId(), true));
        }
        require(visible != null && visible.getFormFields() != null, "当前修图待办不可访问");
        List<Map<String, Object>> rendered = new ArrayList<>();
        visible.getFormFields().forEach(value -> collect(JsonUtils.parseObject(value, Object.class), rendered));
        var retouchRules = rendered.stream().filter(rule -> field.equals(text(rule.get("field")))
                && "ClothingRetouchSubmission".equals(rule.get("type"))
                && !Boolean.TRUE.equals(object(rule.get("props")).get("pageProduction"))).toList();
        require(retouchRules.size() == 1, "当前字段不是可访问的修图成果");
        require(!Boolean.TRUE.equals(retouchRules.get(0).get("hidden")), "当前字段不可见");
        Map<String, String> permissions = BpmnModelUtils.parseFormFieldsPermission(repositoryService.getBpmnModel(
                task.getProcessDefinitionId()), task.getTaskDefinitionKey());
        require(permissions == null || !"3".equals(permissions.get(field)), "当前字段不可见");
        return new Context(task, retouchRules.get(0), retouchReview(task) ? "RETOUCH_REVIEW" : "RETOUCH_RESULT", visible,
                text(business.getStyleNo()).trim());
    }

    private static boolean retouchReview(TaskInfo task) {
        return "retouch_review".equals(task.getTaskDefinitionKey()) || "修图审核".equals(task.getName());
    }
    private static boolean retouchExecution(TaskInfo task) {
        return "retouch".equals(task.getTaskDefinitionKey()) || "修图".equals(task.getName());
    }

    private void verifyImage(Task task, Context context, BpmTaskRespVO visible, Image image) {
        require(image.getUrl().startsWith("https://") || image.getUrl().startsWith("http://"), "图片地址不正确");
        Map<String, Object> props = object(context.rule().get("props"));
        Map<String, Object> values = visible.getFormVariables() == null ? Map.of() : visible.getFormVariables();
        if ("RETOUCH_REVIEW".equals(context.stage())) {
            Object source = object(visible.getInputSlotValues()).get(text(context.rule().get("field")));
            require(rows(object(source).get("items")).stream().anyMatch(item -> image.getStyleId().equals(text(item.get("styleId")))
                    && list(item.get("retouchedImages")).contains(image.getUrl())), "图片不属于当前送审修图成果");
            require(image.getResultId().equals("retouch:" + DigestUtil.sha256Hex(image.getUrl())), "修图图片标识不正确");
            image.setBatchId(""); image.setBatchNo(null); image.setSourceStyleId(image.getStyleId());
            return;
        }
        if ("REVIEW".equals(context.stage())) {
            String sourceField = text(props.get("resultSourceField"));
            Map<String, Object> style = rows(object(object(visible.getInputSlotValues()).get(sourceField)).get("styles")).stream()
                    .filter(item -> image.getStyleId().equals(text(item.get("id")))).findFirst().orElse(null);
            require(style != null && "SUBMITTED".equals(style.get("status")), "图片不属于当前送审款式");
            require("ALL".equals(props.get("candidateScope")) || list(style.get("finalResultIds")).contains(image.getResultId()), "图片不在当前审核候选范围内");
            require(findResult(style, image), "图片不属于当前可信审核成果");
            return;
        }
        // 发布表单的素材来源由服务端解析且按分发处理人过滤。
        String sourceField = text(props.get("materialSourceField"));
        Object sourceValue = values.get(sourceField);
        List<Map<String, Object>> sources = rows(sourceValue instanceof List<?> ? sourceValue : object(sourceValue).get("styles"));
        if (!sourceField.isBlank()) {
            require(sources.stream().anyMatch(item -> Objects.equals(text(item.get("sourceStyleId") == null
                    || text(item.get("sourceStyleId")).isBlank() ? item.get("id") : item.get("sourceStyleId")), image.getSourceStyleId())), "款式不属于当前办理人");
        } else require(!Boolean.FALSE.equals(props.get("allowAddStyle")), "当前表单不允许手动款式");
        Map<String, Object> existing = rows(object(values.get(text(context.rule().get("field")))).get("styles")).stream()
                .filter(item -> image.getStyleId().equals(text(item.get("id")))).findFirst().orElse(null);
        if (existing != null && findResult(existing, image)) return; // 退回初始值中的旧图。
        if ("AI_GENERATED".equals(image.getSource())) {
            require(image.getImageId() != null, "缺少生成记录");
            var jobs = generationMapper.selectWorkflowTasks(cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId(), List.of(task.getId()));
            boolean linked = jobs.stream().anyMatch(job -> {
                Map<String, Object> snapshot = object(JsonUtils.parseObject(job.getRequestSnapshot(), Object.class));
                Map<String, Object> origin = object(snapshot.get("notificationContext"));
                return Objects.equals(job.getImageId(), image.getImageId()) && Objects.equals(snapshot.get("serverWorkflowValidated"), 1)
                        && Objects.equals(origin.get("field"), context.rule().get("field"))
                        && Objects.equals(origin.get("styleId"), image.getStyleId())
                        && (origin.get("sourceStyleId") == null || Objects.equals(origin.get("sourceStyleId"), image.getSourceStyleId()))
                        && Objects.equals(origin.get("batchId"), image.getBatchId());
            });
            AiImageDO record = imageMapper.selectById(image.getImageId());
            require(linked && record != null && (Objects.equals(record.getPicUrl(), image.getUrl())
                    || record.getPicUrls() != null && record.getPicUrls().contains(image.getUrl())), "图片不属于当前款式生成批次");
        } else {
            require(Set.of("MANUAL_UPLOAD", "REFINED_UPLOAD").contains(text(image.getSource())), "图片来源不正确");
            boolean ownUpload = fileMapper.selectCount(new LambdaQueryWrapperX<FileDO>().eq(FileDO::getUrl, image.getUrl())
                    .eq(FileDO::getCreator, String.valueOf(task.getAssignee())).likeRight(FileDO::getType, "image/")) > 0;
            boolean sharedResult = !ownUpload && permissionApi.hasAnyPermissions(Long.valueOf(task.getAssignee()), "clothing:reference:query")
                    && referenceMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO>()
                        .eq(cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO::getUrl, image.getUrl())
                        .eq(cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO::getCategory, "GENERATED")
                        .likeRight(cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO::getType, "image/")) > 0;
            require(ownUpload || sharedResult, "图片必须是本人上传、可访问的生成结果素材或当前任务已保存的成果");
        }
    }

    private static boolean containsImage(Map<String, Object> style, ClothingImageEvaluationDO row) {
        return java.util.stream.Stream.concat(rows(style.get("candidates")).stream(),
                rows(style.get("batches")).stream().flatMap(batch -> rows(batch.get("results")).stream()))
                .anyMatch(image -> row.getResultId().equals(text(image.get("id"))) && row.getImageUrl().equals(text(image.get("url"))));
    }
    private static boolean findResult(Map<String, Object> style, Image image) {
        for (Map<String, Object> batch : rows(style.get("batches"))) {
            if (rows(batch.get("results")).stream().anyMatch(result -> image.getResultId().equals(text(result.get("id")))
                    && image.getUrl().equals(text(result.get("url"))))) {
                image.setBatchId(text(batch.get("id")));
                image.setBatchNo(batch.get("batchNo") instanceof Number number ? number.intValue() : null);
                return true;
            }
        }
        return false;
    }
    public static String imageKey(String instanceId, Image image) {
        return DigestUtil.sha256Hex(JsonUtils.toJsonString(List.of(instanceId, image.getStyleId(), image.getResultId(), image.getUrl())));
    }
    private static String stage(Map<String, Object> rule) {
        return switch (text(rule.get("type"))) {
            case "ClothingAiImageGenerator" -> "GENERATION";
            case "ClothingAiImageReview" -> "REVIEW";
            default -> null;
        };
    }
    private static void collect(Object value, List<Map<String, Object>> result) {
        if (value instanceof List<?> list) list.forEach(item -> collect(item, result));
        else if (value instanceof Map<?, ?>) {
            Map<String, Object> map = object(value); result.add(map); collect(map.get("children"), result);
            for (Object control : list(map.get("control"))) collect(object(control).get("rule"), result);
        }
    }
    @SuppressWarnings("unchecked") private static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Map.of();
    }
    private static List<?> list(Object value) { return value instanceof List<?> list ? list : List.of(); }
    private static List<Map<String, Object>> rows(Object value) { return list(value).stream().map(ClothingImageEvaluationService::object).toList(); }
    private static String text(Object value) { return Objects.toString(value, ""); }
    private static void require(boolean valid, String message) { if (!valid) throw exception(AI_IMAGE_REVIEW_INVALID, message); }
}
