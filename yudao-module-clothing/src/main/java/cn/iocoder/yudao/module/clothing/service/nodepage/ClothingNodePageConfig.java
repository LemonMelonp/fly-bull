package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import lombok.Data;
import org.flowable.bpmn.model.*;
import java.util.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.NODE_PAGE_INVALID;

/** 配置随 BPMN 发布保存快照；仅允许白名单字段，不执行配置中的 SQL/脚本/URL。 */
@Data
public class ClothingNodePageConfig {
    public static final String ELEMENT = "ClothingNodePage";
    public static final String COMPONENT = "clothing/nodePage/index";
    public static final Set<String> FILTERS = Set.of("developmentSeason", "categoryName", "visualLevel", "styleNo",
            "mainPlatform", "processStatus", "nodeStatus", "claimStatus", "deadlineStatus", "durationStatus", "creatorId", "nodeDeadline", "listingTime");
    public static final Set<String> COLUMNS = Set.of("id", "developmentSeason", "categoryName", "visualLevel", "styleNo",
            "mainPlatform", "businessStatus", "nodeStatus", "aiGenerationStatus", "creatorName", "nodeDeadline", "nodeDeadlineStatus", "nodeDurationStatus",
            "listingTime", "createTime", "currentNodeName", "styleName", "productSeries", "season", "fleeceType", "functionName", "ageGroup",
            "claimStatus", "claimedAt", "waitingDuration", "processingDuration", "images");
    private Integer schemaVersion = 1;
    private Boolean enabled = false;
    private String pageCode;
    private String title;
    private Long parentMenuId;
    private String icon = "ep:document";
    private Integer sort = 1;
    private Boolean visible = true;
    private Boolean onlyMine = false;
    private Boolean showHandle = true;
    private Boolean requireClaim = false;
    private String handleMode = "FORM";
    private Boolean confirmBeforeHandle = false;
    /** LEGACY 保留旧拒绝策略；新配置明确区分返工和结束。 */
    private String returnMode = "LEGACY";
    private List<String> returnTargetNodeKeys = new ArrayList<>();
    private Boolean allowRejectEnd = false;
    private Boolean showDownload = false;
    private Boolean showFreeze = false;
    private Boolean showUnfreeze = false;
    private String downloadNodeKey;
    private String downloadField;
    private String downloadScope = "MINE";
    private String actionLabel = "办理";
    private List<String> filters = new ArrayList<>(List.of("developmentSeason", "categoryName", "styleNo", "processStatus", "nodeStatus"));
    private List<String> columns = new ArrayList<>(List.of("id", "developmentSeason", "categoryName", "styleNo", "businessStatus", "nodeStatus", "creatorName", "nodeDeadline"));

    public record NodePage(String nodeKey, String nodeName, ClothingNodePageConfig config) { }

    public static List<NodePage> read(BpmnModel model) {
        List<NodePage> result = new ArrayList<>();
        if (model == null) return result;
        for (org.flowable.bpmn.model.Process process : model.getProcesses()) readElements(process.getFlowElements(), result);
        return result;
    }

    private static void readElements(Collection<FlowElement> elements, List<NodePage> result) {
        for (FlowElement element : elements) {
            List<ExtensionElement> extensions = element.getExtensionElements().values().stream()
                    .flatMap(Collection::stream).filter(ex -> ELEMENT.equalsIgnoreCase(ex.getName()))
                    .filter(ex -> "http://flowable.org/bpmn".equals(ex.getNamespace())).toList();
            if (!extensions.isEmpty()) {
                if (!(element instanceof UserTask) || extensions.size() != 1) invalid("页面配置只能属于用户任务，且每个节点只能配置一次");
                try {
                    String text = extensions.get(0).getElementText();
                    if (text == null || text.length() > 16000) invalid("页面配置内容为空或过长");
                    ClothingNodePageConfig config = JsonUtils.parseObject(text, ClothingNodePageConfig.class);
                    if (config == null) invalid("页面配置内容为空");
                    // 仅兼容未保存列清单的搭配输出页，不覆盖后台已有个性配置。
                    if (!JsonUtils.parseObject(text, Map.class).containsKey("columns")
                            && ("styling_output".equals(element.getId()) || "AI搭配方案输出".equals(config.getTitle()))) {
                        config.columns.add(config.columns.indexOf("styleNo") + 1, "images");
                    }
                    // 冻结与解冻共用一个配置开关；旧模型任一开关开启即成对启用，权限仍独立校验。
                    boolean freezeActionsEnabled = Boolean.TRUE.equals(config.showFreeze) || Boolean.TRUE.equals(config.showUnfreeze);
                    config.setShowFreeze(freezeActionsEnabled).setShowUnfreeze(freezeActionsEnabled);
                    if (Boolean.TRUE.equals(config.enabled)) result.add(new NodePage(element.getId(), element.getName(), config));
                } catch (cn.iocoder.yudao.framework.common.exception.ServiceException ex) { throw ex; }
                catch (RuntimeException ex) { invalid("页面配置不是合法 JSON，请在节点页面配置中重新保存"); }
            }
            if (element instanceof SubProcess subProcess) readElements(subProcess.getFlowElements(), result);
        }
    }

    public void validate(String nodeKey) {
        if (requireClaim == null || Boolean.TRUE.equals(requireClaim) && !Boolean.TRUE.equals(showHandle))
            invalid("办理前领取必须启用办理按钮");
        ClothingNodePageReturnPolicy.validateConfig(this);
        if (Boolean.TRUE.equals(showDownload)) {
            if (downloadNodeKey == null || !downloadNodeKey.matches("[A-Za-z_][A-Za-z0-9_.-]{0,99}")) invalid("请填写下载来源审核节点 ID");
            if (downloadField == null || !downloadField.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")) invalid("请填写下载来源审核组件字段 ID");
            if (downloadScope == null || !Set.of("MINE", "ALL", "TASK").contains(downloadScope)) invalid("下载范围只支持我获分配款式、整单指派的当前待办全部款式或管理范围内全部款式");
        }
        if (!Set.of("FORM", "DIRECT").contains(Objects.toString(handleMode, ""))) invalid("办理方式只支持弹窗办理或直接完成");
        if (confirmBeforeHandle == null) invalid("请明确是否在直接完成前确认");
        if ("DIRECT".equals(handleMode) && !Boolean.TRUE.equals(showHandle)) invalid("直接完成必须启用办理按钮");
        if (!Objects.equals(schemaVersion, 1)) invalid("不支持的配置版本");
        if (nodeKey == null || !nodeKey.matches("[A-Za-z_][A-Za-z0-9_.-]{0,99}")) invalid("节点 ID 不合法或超过 100 字符");
        if (pageCode == null || !pageCode.matches("[a-z][a-z0-9-]{0,23}")) invalid("页面编码须以小写字母开头，仅含小写字母、数字、连字符，最多 24 字符");
        if (title == null || title.isBlank() || title.length() > 50) invalid("页面名称必填且不超过 50 字符");
        if (parentMenuId == null || parentMenuId <= 0) invalid("请选择上级目录菜单");
        if (sort == null || sort < 0 || sort > 10000) invalid("排序应为 0 到 10000");
        if (icon == null || !icon.matches("[A-Za-z0-9_-]+:[A-Za-z0-9_-]+")) invalid("图标须为 ep:document 等图标标识");
        if (actionLabel == null || actionLabel.isBlank() || actionLabel.length() > 30) invalid("操作按钮名称必填且不超过 30 字符");
        validateFields(filters, FILTERS, "查询条件");
        validateFields(columns, COLUMNS, "表格列");
        if (columns.isEmpty()) invalid("至少配置一个表格列");
    }

    private static void validateFields(List<String> fields, Set<String> allowed, String label) {
        if (fields == null || fields.size() > allowed.size() || !allowed.containsAll(fields)
                || new HashSet<>(fields).size() != fields.size()) invalid(label + "包含未知或重复字段");
    }
    public static void invalid(String message) { throw exception(NODE_PAGE_INVALID, message); }
}
