package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmTaskNodeSnapshotMapper;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmTaskNodeSnapshotDO;
import org.flowable.task.api.history.HistoricTaskInstance;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.service.file.FileService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.*;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.springframework.stereotype.Service;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

/** 只消费服务端有效审核快照及登记文件；配置和请求均不得指定远程下载地址。 */
@Service
public class ClothingNodePageDownloadService {    @Resource private ClothingNodePageService pageService;
    @Resource private ClothingTaskService taskService;
    @Resource private TaskService flowableTaskService;
    @Resource private HistoryService historyService;
    @Resource private RepositoryService repositoryService;
    @Resource private BpmTaskNodeSnapshotMapper snapshotMapper;
    @Resource private BpmFormService formService;
    @Resource private BpmStyleAssignmentService assignmentService;
    @Resource private FileMapper fileMapper;
    @Resource private FileService fileService;
    @Resource private cn.iocoder.yudao.module.clothing.dal.mysql.resource.ClothingReferenceMapper referenceMapper;
    @Resource private cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService evaluationService;
    @Resource private cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper downloadBatchMapper;

    public static boolean isSupportedComponent(Object type) {
        return "ClothingAiImageReview".equalsIgnoreCase(Objects.toString(type, ""))
                || "ClothingRetouchSubmission".equalsIgnoreCase(Objects.toString(type, ""))
                || "ClothingTaskAssignment".equalsIgnoreCase(Objects.toString(type, ""));
    }

    public static void validateSource(BpmnModel model, String targetKey, ClothingNodePageConfig config) {
        if (!Boolean.TRUE.equals(config.getShowDownload())) return;
        FlowElement source = BpmnModelUtils.getFlowElementById(model, config.getDownloadNodeKey());
        FlowElement target = BpmnModelUtils.getFlowElementById(model, targetKey);
        if (!(source instanceof UserTask) || source == target || target == null)
            ClothingNodePageConfig.invalid("下载来源须为当前页面之前的审核或分发用户任务节点");
        // 不再限制多实例完成条件：或签、按比例提前完成的上游成果同样允许下载。
        if ("TASK".equals(config.getDownloadScope())) {
            if (!(target instanceof UserTask task) || task.getLoopCharacteristics() != null
                    || !Objects.equals(BpmTaskCandidateStrategyEnum.FORM_USER.getStrategy(), BpmnModelUtils.parseCandidateStrategy(task))
                    || Objects.toString(BpmnModelUtils.parseCandidateParam(task), "").isBlank())
                ClothingNodePageConfig.invalid("当前待办全部款式仅适用于通过表单用户字段整单指派的单人任务，请配置表单内用户字段且不启用多实例审批");
        }
        Set<String> ancestors = ancestors(target);
        if (!ancestors.contains(config.getDownloadNodeKey())) ClothingNodePageConfig.invalid("下载来源节点不在当前页面的上游");
    }

    public byte[] download(Long userId, String modelId, String pageCode, Long id) throws Exception {
        return zip(plan(userId, modelId, pageCode, id));
    }

    /** 同步打包，保留给同步兜底接口；正常下载由异步打包服务生成并复用 ZIP。 */
    public byte[] zip(DownloadPlan plan) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        writeZip(bytes, plan, true);
        return bytes.toByteArray();
    }

    /** 用户点击下载：先校验页面按钮权限与任务可见性，再解析清单。 */
    public DownloadPlan plan(Long userId, String modelId, String pageCode, Long id) throws Exception {
        var page = pageService.getConfig(userId, modelId, pageCode);
        if (!Boolean.TRUE.equals(page.getCanDownload())) throw exception(TASK_ACCESS_DENIED);
        // 可见即可下载：不再要求下载人必须是当前待办处理人，节点已办结的历史行也允许下载。
        var business = pageService.validateDownloadTask(userId, page, id);
        // 全部款式仍需任务管理及数据范围权限；预打包时跳过，由真正下载时再校验。
        if ("ALL".equals(page.getConfig().getDownloadScope())) taskService.validateManagerAccess(userId, id);
        return planInternal(userId, page.getNodeKey(), page.getConfig(), pageCode, business, id);
    }

    /**
     * 解析可下载图片清单：版本、来源、范围校验都在这里完成，只读不打包。
     * 调用方负责权限校验，点击下载与上游完成后的预打包共用本方法。
     */
    public DownloadPlan planInternal(Long userId, String nodeKey, ClothingNodePageConfig pageConfig, String pageCode,
                                     cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingTaskRespVO business,
                                     Long id) throws Exception {
        String instanceId = business.getProcessInstanceId();
        // 显式使用运行时任务类型，避免与 org.flowable.bpmn.model.* 的 Task 冲突。
        org.flowable.task.api.Task target = flowableTaskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId())
                .processInstanceId(instanceId).taskDefinitionKey(nodeKey).list().stream()
                .sorted(Comparator.comparing(task -> !String.valueOf(userId).equals(task.getAssignee()))).findFirst()
                .orElse(null);
        HistoricTaskInstance lastTarget = null;
        if (target == null) {
            // 节点已办结时回退到该节点最近一次历史待办，仅用于读取部署版本与本轮时间线。
            lastTarget = historyService.createHistoricTaskInstanceQuery().taskTenantId(FlowableUtils.getTenantId())
                    .processInstanceId(instanceId).taskDefinitionKey(nodeKey).list().stream()
                    .max(Comparator.comparing(HistoricTaskInstance::getCreateTime, Comparator.nullsLast(Comparator.naturalOrder())))
                    .orElse(null);
            require(lastTarget != null, "当前页面节点尚未执行，不能下载");
        }
        String definitionId = target != null ? target.getProcessDefinitionId() : lastTarget.getProcessDefinitionId();
        BpmnModel model = repositoryService.getBpmnModel(definitionId);
        // 读实例实际部署的配置，不把新模型的下载来源强套给老实例。
        var actual = ClothingNodePageConfig.read(model).stream().filter(item -> item.nodeKey().equals(nodeKey)
                && pageCode.equals(item.config().getPageCode())).findFirst().orElse(null);
        require(actual != null && Boolean.TRUE.equals(actual.config().getShowDownload()), "该实例版本未开启下载，请用重新发布后创建的任务测试");
        var config = actual.config();
        require(Objects.equals(config.getDownloadNodeKey(), pageConfig.getDownloadNodeKey())
                && Objects.equals(config.getDownloadField(), pageConfig.getDownloadField())
                && Objects.equals(config.getDownloadScope(), pageConfig.getDownloadScope()), "当前页面与实例版本下载配置不同，请使用对应版本任务");
        validateSource(model, nodeKey, config);
        boolean wholeTask = "TASK".equals(config.getDownloadScope());
        var histories = historyService.createHistoricTaskInstanceQuery().taskTenantId(FlowableUtils.getTenantId())
                .processInstanceId(instanceId).includeTaskLocalVariables().list();
        var sources = histories.stream().filter(task -> config.getDownloadNodeKey().equals(task.getTaskDefinitionKey()))
                .filter(task -> task.getParentTaskId() == null)
                .sorted(Comparator.comparing(HistoricTaskInstance::getEndTime, Comparator.nullsLast(Comparator.naturalOrder())).reversed())
                .toList();
        require(!sources.isEmpty(), "来源节点尚未执行");
        // 不要求来源节点审核通过：已退回、仍在审批或流程已继续走的任务，只要留有快照即可下载其审核成果。
        Map<String, BpmTaskNodeSnapshotDO> snapshotMap = new HashMap<>();
        for (HistoricTaskInstance task : sources) {
            var item = snapshotMapper.selectByTaskId(task.getId());
            if (item != null && instanceId.equals(item.getProcessInstanceId())
                    && config.getDownloadNodeKey().equals(item.getNodeKey())) snapshotMap.put(task.getId(), item);
        }
        HistoricTaskInstance winner = target != null
            ? assignmentService.getOrSignDispatchSource(target, config.getDownloadNodeKey(), model)
            : assignmentService.historicDispatchDownloadSource(lastTarget, config.getDownloadNodeKey(), model);
        var source = winner != null ? winner : sources.stream().filter(task -> snapshotMap.containsKey(task.getId())).findFirst()
                .orElseThrow(() -> exception(NODE_PAGE_DOWNLOAD_INVALID, "来源节点尚未产生可下载的审核成果"));
        var snapshot = snapshotMap.get(source.getId());
        require(snapshot != null, "本轮通过的分发任务尚无成果快照，不能读取其他人的记录");
        Set<String> upstream = ancestors(BpmnModelUtils.getFlowElementById(model, config.getDownloadNodeKey()));
        upstream.add(config.getDownloadNodeKey());
        var form = formService.getFormVersion(snapshot.getFormVersionId());
        require(form != null, "来源表单版本不存在");
        var rule = BpmFormSchemaUtils.extractFieldRules(form.getFields()).get(config.getDownloadField());
        String component = rule == null ? "" : String.valueOf(rule.get("type"));
        boolean aiReview = "ClothingAiImageReview".equalsIgnoreCase(component);
        boolean dispatch = "ClothingTaskAssignment".equalsIgnoreCase(component);
        require(isSupportedComponent(component), "来源字段必须指向任务分配、AI生图审核或成果提交组件，不能指向输入槽位或AI生图工作台");
        require(!wholeTask || !dispatch, "整单指派不能选择其他阶段的任务分配作为下载来源，请选择上游成果提交或AI生图审核组件");
        Set<String> allowed;
        boolean all = "ALL".equals(config.getDownloadScope());
        Object value;
        if (wholeTask) {
            allowed = null; // 整单下载按配置的整单范围导出，不再要求发起人是当前待办处理人。
            // 多人按款式制作时优先复用已完成批次的全员汇总，否则退回来源快照。
            var aggregated = assignmentService.aggregate(instanceId, config.getDownloadNodeKey());
            value = aggregated != null && aggregated.containsKey(config.getDownloadField())
                    ? aggregated.get(config.getDownloadField())
                    : snapshot.getFormDataJson().get(config.getDownloadField());
        } else if (dispatch) {
            value = target != null ? assignmentService.dispatchedDownloadResult(target, userId, model,
                config.getDownloadNodeKey(), config.getDownloadField(), source.getId(), all)
                : assignmentService.historicDispatchedDownloadResult(lastTarget, userId, model,
                config.getDownloadNodeKey(), config.getDownloadField(), source.getId(), all);
            require(value instanceof Map<?, ?>, "本轮分发没有可下载的审核成果");
            aiReview = ((Map<?, ?>) value).containsKey("styles");
            allowed = null; // 当前执行批次已按本阶段处理人授权，不能再按上游人员过滤。
        } else if (!dispatch && target != null && assignmentService.isRetouchScoped(target)) {
            require(aiReview, "请改选当前执行节点的本轮任务分发，或修图分发使用的AI生图审核成果");
            value = assignmentService.retouchDownloadResult(target, userId, model,
                    config.getDownloadNodeKey(), config.getDownloadField(), all);
            allowed = null; // 已按本轮分发权限过滤，使用分发时冻结的选中结果。
        } else {
            // 未获分配款式（如管理员）按全部款式下载，不再因分配范围为空而拒绝。
            Set<String> assigned = all ? null : assignmentService.assignedStyleIds(instanceId, userId, upstream);
            allowed = assigned == null || assigned.isEmpty() ? null : assigned;
            value = snapshot.getFormDataJson().get(config.getDownloadField());
        }
        // 在当前有效成果完整范围内确定序号，最后才裁剪本人款式；不按款式或星级重新编号。
        List<Image> complete = aiReview ? approvedImages(value, null) : approvedRetouchImages(value, null);
        java.time.LocalDateTime cutoff = source.getEndTime() == null ? snapshot.getUpdateTime()
            : java.time.LocalDateTime.ofInstant(source.getEndTime().toInstant(), java.time.ZoneId.systemDefault());
        complete = decorateImages(complete, evaluationService.downloadEvaluations(instanceId,
            complete.stream().map(Image::styleId).collect(Collectors.toSet()),
            complete.stream().map(Image::url).collect(Collectors.toSet()), cutoff));
        List<Image> images = complete.stream().filter(image -> allowed == null || allowed.contains(image.styleId())).toList();
        require(!images.isEmpty(), "没有可下载的通过图片");
        // 清单按款式与地址稳定排序，保证同一轮次重复下载命中同一个包。
        List<Image> sorted = images.stream()
                .sorted(Comparator.comparing(Image::styleId).thenComparing(Image::url)).toList();
        // 业务名称可编辑：每次计划重新读取并冻结，名称变化自然使清单指纹失效。
        if (!aiReview) sorted = sorted.stream().map(image -> new Image(image.styleId(), image.styleName(),
            image.url(), image.resultId(), image.rating(), image.mainImageNo(), image.mainImageLabel(),
            image.sequence(), image.evaluationVersion(), uploadName(registeredFile(image.url())))).toList();
        // 使用数据库可重新读取的任务/批次标识，而非请求提供的轮次。保留现有下载授权规则。
        List<Object> rounds = new ArrayList<>();
        rounds.add(definitionId);
        rounds.add(target != null ? target.getId() : lastTarget.getId());
        rounds.add(target != null ? target.getCreateTime() : lastTarget.getCreateTime());
        rounds.add(snapshot.getId());
        rounds.add(snapshot.getUpdateTime());
        for (var batch : downloadBatchMapper.latestPerNode(instanceId, false).stream()
            .sorted(Comparator.comparing(item -> item.getId())).toList()) {
            rounds.add(Arrays.asList(batch.getId(), batch.getSourceTaskId(), batch.getReworkSourceTaskId(),
                batch.getTargetNodeKey(), batch.getStatus(), batch.getUpdateTime()));
        }
        String roundVersion = cn.hutool.crypto.digest.DigestUtil.sha256Hex(JsonUtils.toJsonString(rounds));
        return new DownloadPlan(id, business.getStyleNo(), instanceId, nodeKey, config.getDownloadScope(),
            config.getDownloadNodeKey(), source.getId(), manifestHash(sorted), "任务-" + id + "-审核通过图片.zip", sorted, roundVersion,
            aiReview ? ZipLayout.STYLE_RATING : ZipLayout.STYLE_FLAT);
    }

    /** 逐张读取原文件并流式写入 ZIP：不转码、不缩放、不整体读入内存。 */
    public void writeZip(OutputStream out, DownloadPlan plan) throws Exception {
        writeZip(out, plan, false);
    }

    private void writeZip(OutputStream out, DownloadPlan plan, boolean memoryFallback) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            Set<String> entryNames = new HashSet<>();
            for (Image image : plan.images()) {
                // 同一 URL 可能重复登记，不能假定唯一；按主键取最新有效记录，避免 selectOne 多行异常。
                FileDO file = registeredFile(image.url());
                // 只校验是否已入库，不压缩、不缩放，4K 原图按原始字节写入。
                require(file != null, "图片未登记在系统文件库；外部AI图片请先入库");
                require(file.getType() != null && Set.of("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif").contains(file.getType()), "来源不是支持的图片文件");
                String originalName = file.getName();
                if (originalName == null || originalName.isBlank()) {
                    String path = Objects.toString(file.getPath(), "").replace('\\', '/');
                    originalName = path.substring(path.lastIndexOf('/') + 1);
                }
                // 仅从登记原文件名提取扩展名，不转码；拒绝路径或非法名称。
                require(!originalName.isBlank() && !originalName.equals(".") && !originalName.equals("..")
                        && !originalName.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*"), "原图片文件名不合法，无法按原名下载");
                int dot = originalName.lastIndexOf('.');
                String extension = dot > 0 ? originalName.substring(dot) : "";
                String mainStyle = safeName(Objects.toString(plan.styleNo(), "未填写主款号"));
                // 顶级目录使用页面完整款式组合，不截断；空名按款式身份回退，避免混入任务主款号目录。
                String styleFolder = image.styleName();
                if (styleFolder == null || styleFolder.isBlank()) {
                    styleFolder = image.styleId() == null || image.styleId().isBlank()
                            ? "未命名款式" : "未命名款式-" + image.styleId();
                }
                String directory = safeName(styleFolder);
                if (plan.layout() == ZipLayout.STYLE_RATING) directory += "/" + ratingFolder(image.rating());
                String label = image.mainImageLabel();
                String number = image.mainImageNo() == null ? "未标主图" : "主图" + image.mainImageNo();
                String sequence = String.valueOf(image.sequence() > 0 ? image.sequence() : plan.images().indexOf(image) + 1);
                if (label != null && label.matches("主图[0-9]+(-[0-9]+)?")) {
                    String[] parts = label.split("-");
                    number = parts[0];
                    sequence = parts.length > 1 ? parts[1] : "1";
                }
                if (plan.layout() == ZipLayout.STYLE_FLAT) {
                    String token = uploadLabel(image.uploadName() == null ? uploadName(file) : image.uploadName());
                    // 无可靠原名或有歧义时保留未标编号，不借用原图评价。
                    number = token.isEmpty() ? "未标主图" : token.split("_")[0];
                    sequence = token.isEmpty() ? String.valueOf(image.sequence() > 0
                            ? image.sequence() : plan.images().indexOf(image) + 1)
                            : token.contains("_") ? token.split("_")[1] : "";
                }
                    // 原名只有主图编号时不补序号；未标主图及 AI 评级仍沿用原规则。
                    String filename = mainStyle + "_" + number + (sequence.isEmpty() ? "" : "_" + sequence) + "_"
                        + safeName(Objects.toString(image.styleName(), "未命名款式")) + extension;
                String name = directory + "/" + filename;
                // 不同评价组可能产生同名标签，保留全部图片而不覆盖。
                int duplicate = 1;
                while (!entryNames.add(name.toLowerCase(Locale.ROOT))) {
                    name = directory + "/同名图片-" + duplicate++ + "/" + filename;
                }
                zip.putNextEntry(new ZipEntry(name));
                try (java.io.InputStream content = memoryFallback
                    ? new java.io.ByteArrayInputStream(fileService.getFileContent(file.getConfigId(), file.getPath()))
                    : fileService.getFileContentStream(file.getConfigId(), file.getPath())) {
                    require(content != null, "图片读取失败");
                    content.transferTo(zip);
                }
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(JsonUtils.toJsonString(Map.of("businessId", plan.businessId(), "reviewTaskId", plan.sourceTaskId(),
                    "sourceNode", plan.sourceNodeKey(), "imageCount", plan.images().size())).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private FileDO registeredFile(String url) {
        return fileMapper.selectOne(new LambdaQueryWrapper<FileDO>()
                .eq(FileDO::getUrl, url).orderByDesc(FileDO::getId).last("LIMIT 1"));
    }

    private String uploadName(FileDO file) {
        if (file == null) return "";
        String name = Objects.toString(file.getName(), "");
        // 旧上传仅在文件表留 UUID；禁止从 URL 或存储路径猜主图编号。
        if (!name.isBlank() && !name.matches("[a-fA-F0-9]{32}(\\.[^.]+)?")) return name;
        if (file.getId() == null) return "";
        var rows = referenceMapper.selectList(new LambdaQueryWrapper<cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO>()
                .eq(cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO::getFileId, file.getId())
                .eq(cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO::getSourceType, "UPLOAD"));
        Set<String> names = rows.stream().map(row -> Objects.toString(row.getName(), ""))
                .collect(Collectors.toSet());
        return names.size() == 1 ? names.iterator().next() : "";
    }

    static String uploadLabel(String name) {
        if (name == null || name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")) return "";
        // 只接受头部「主图n」或「款号_主图n」，序号可省略；数字形后缀非法时不能退化成组合名。
        String stem = name.replaceFirst("\\.[^._]+$", "");
        var head = java.util.regex.Pattern.compile("^(?:[^_]+_)?(主图[1-9][0-9]*(?:_[1-9][0-9]*)?)(?:_(?![0-9+-]).*)?$").matcher(stem);
        if (!head.find()) return "";
        // 重复主图字段（含非法编号）也视为歧义，不从组合文字中择一猜测。
        var tokens = java.util.regex.Pattern.compile("(?:^|_)主图[^_]*").matcher(stem);
        int count = 0;
        while (tokens.find()) count++;
        return count == 1 ? head.group(1) : "";
    }

    /** 图片清单哈希：任一图片新增、删除或替换都会生成新的包。 */
    static String manifestHash(List<Image> images) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (Image image : images) {
                digest.update(JsonUtils.toJsonString(image)
                    .getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format("%02x", value));
        return hex.toString();
    }

    /** 按已校验来源区分：AI审核原图按星级分组，成果提交图片按完整组合平铺；不猜测原图关联。 */
    public enum ZipLayout { STYLE_RATING, STYLE_FLAT }

    /** 一次下载请求解析出的稳定版本：包键包含实例、节点、范围、清单及目录布局。 */
    public record DownloadPlan(Long businessId, String styleNo, String instanceId, String nodeKey, String scope,
                               String sourceNodeKey, String sourceTaskId, String manifestHash, String fileName,
                               List<Image> images, String roundVersion, ZipLayout layout) {
        public DownloadPlan {
            Objects.requireNonNull(layout, "下载目录布局不能为空");
        }

        /** 兼容旧内部调用；真实计划按来源显式指定布局。 */
        public DownloadPlan(Long businessId, String styleNo, String instanceId, String nodeKey, String scope,
                            String sourceNodeKey, String sourceTaskId, String manifestHash, String fileName,
                            List<Image> images, String roundVersion) {
            this(businessId, styleNo, instanceId, nodeKey, scope, sourceNodeKey, sourceTaskId, manifestHash,
                    fileName, images, roundVersion, ZipLayout.STYLE_RATING);
        }
        /** 保留已有内部调用的构造方式；线上清单始终提供可验证轮次。 */
        public DownloadPlan(Long businessId, String styleNo, String instanceId, String nodeKey, String scope,
                            String sourceNodeKey, String sourceTaskId, String manifestHash, String fileName, List<Image> images) {
            this(businessId, styleNo, instanceId, nodeKey, scope, sourceNodeKey, sourceTaskId, manifestHash,
                    fileName, images, sourceTaskId);
        }
    }

    public record Image(String styleId, String styleName, String url, String resultId, Integer rating,
                        Integer mainImageNo, String mainImageLabel, int sequence, String evaluationVersion, String uploadName) {
        public Image(String styleId, String styleName, String url, String resultId, Integer rating,
                     Integer mainImageNo, String mainImageLabel, int sequence, String evaluationVersion) {
            this(styleId, styleName, url, resultId, rating, mainImageNo, mainImageLabel, sequence, evaluationVersion, null);
        }
        public Image(String styleId, String styleName, String url) {
            this(styleId, styleName, url, "", null, null, null, 0, "");
        }
    }

    static String ratingFolder(Integer rating) {
        if (rating == null) return "未评价";
        return switch (rating) {
            case 5 -> "五星"; case 4 -> "四星"; case 3 -> "三星";
            case 2 -> "二星"; case 1 -> "一星"; default -> "其他星级";
        };
    }

    static List<Image> decorateImages(List<Image> images,
            List<cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO> records) {
        List<Image> result = new ArrayList<>();
        for (Image image : images.stream().sorted(Comparator.comparing(Image::styleId).thenComparing(Image::url)).toList()) {
            // 必须同时匹配款式、结果身份和地址；修图新文件不借用旧原图的评价。
            var row = records.stream().filter(item -> !image.resultId().isBlank()
                    && image.resultId().equals(item.getResultId()) && image.url().equals(item.getImageUrl())
                    && image.styleId().equals(item.getSourceStyleId() == null || item.getSourceStyleId().isBlank()
                            ? item.getStyleId() : item.getSourceStyleId()))
                        .max(Comparator.comparing((cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO item)
                            -> "REVIEW".equals(item.getStage())).thenComparing(
                            cn.iocoder.yudao.module.clothing.dal.dataobject.evaluation.ClothingImageEvaluationDO::getId))
                    .orElse(null);
            result.add(new Image(image.styleId(), image.styleName(), image.url(), image.resultId(),
                    row == null ? null : row.getRating(), row == null ? null : row.getMainImageNo(),
                    row == null ? null : row.getMainImageLabel(), result.size() + 1,
                    row == null ? "" : row.getId() + ":" + row.getVersion() + ":" + row.getUpdateTime()));
        }
        return result;
    }
    public static List<Image> approvedImages(Object value, Set<String> allowed) {
        require(value instanceof Map<?, ?>, "审核快照字段不是对象");
        Object styles = ((Map<?, ?>) value).get("styles");
        require(styles instanceof List<?> && !((List<?>) styles).isEmpty(), "审核快照没有款式");
        List<Image> result = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Object entry : (List<?>) styles) {
            require(entry instanceof Map<?, ?>, "审核款式格式错误");
            Map<?, ?> style = (Map<?, ?>) entry;
            String id = Objects.toString(style.get("sourceStyleId"), "");
            if (id.isBlank()) id = Objects.toString(style.get("id"), "");
            if ("SKIPPED".equals(style.get("status"))) continue;
            require(!id.isBlank() && "CONFIRMED".equals(style.get("status")), "审核款式尚未确认");
            if (allowed != null && !allowed.contains(id)) continue;
            require(style.get("selectedImageUrls") instanceof List<?>, "审核结果图缺失");
            List<?> urls = (List<?>) style.get("selectedImageUrls");
            require(!urls.isEmpty(), "审核款式未选择通过图片");
            for (Object url : urls) {
                require(url instanceof String && !((String) url).isBlank(), "审核图片地址错误");
                String resultId = "";
                if (style.get("candidates") instanceof List<?> candidates) {
                    var matches = candidates.stream().filter(candidate -> candidate instanceof Map<?, ?> map
                        && url.equals(map.get("url"))).toList();
                    if (matches.size() == 1) resultId = Objects.toString(((Map<?, ?>) matches.get(0)).get("id"), "");
                }
                if (seen.add(id + "\n" + url)) result.add(new Image(id, Objects.toString(style.get("styleName"), "款式"),
                    (String) url, resultId, null, null, null, 0, ""));
            }
        }
        return result;
    }
    /** 成果提交组件在整个审核用户任务通过后，其 retouchedImages 才视为通过成果。 */
    public static List<Image> approvedRetouchImages(Object value, Set<String> allowed) {
        require(value instanceof Map<?, ?>, "审核成果字段不是对象");
        Object items = ((Map<?, ?>) value).get("items");
        require(items instanceof List<?> && !((List<?>) items).isEmpty(), "审核成果没有款式");
        List<Image> result = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Object entry : (List<?>) items) {
            require(entry instanceof Map<?, ?>, "审核成果款式格式错误");
            Map<?, ?> item = (Map<?, ?>) entry;
            String id = Objects.toString(item.get("styleId"), "");
            require(!id.isBlank(), "审核成果款式编号缺失");
            if (allowed != null && !allowed.contains(id)) continue;
            Object images = item.get("retouchedImages");
            require(images instanceof List<?> && !((List<?>) images).isEmpty(), "审核成果没有图片");
            for (Object url : (List<?>) images) {
                require(url instanceof String && !((String) url).isBlank(), "审核成果图片地址错误");
                if (seen.add(id + "\n" + url)) result.add(new Image(id, Objects.toString(item.get("styleName"), "款式"), (String) url));
            }
        }
        return result;
    }
    private static Set<String> ancestors(FlowElement element) {
        Set<String> result = new HashSet<>();
        walkUpstream(element, result, new HashSet<>()); return result;
    }
    private static void walkUpstream(FlowElement element, Set<String> result, Set<String> visited) {
        if (!(element instanceof FlowNode node) || !visited.add(node.getId())) return;
        for (SequenceFlow flow : node.getIncomingFlows()) {
            FlowElement source = flow.getSourceFlowElement();
            if (source != null) { result.add(source.getId()); walkUpstream(source, result, visited); }
        }
    }
    private static String safeName(String value) {
        String name = value.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replace("..", "_").trim();
        return name.isEmpty() ? "未命名" : name;
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw exception(NODE_PAGE_DOWNLOAD_INVALID, message);
    }
}
