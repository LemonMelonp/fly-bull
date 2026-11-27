package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskRejectHandlerTypeEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo.ClothingNodePageReturnConfigRespVO.Target;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import java.util.*;
import static cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig.invalid;

/** 使用任务实际发布版本；预览只读，真正退回仍执行引擎批次失效校验。 */
@Service
public class ClothingNodePageReturnPolicy {
    @Resource private RepositoryService repositoryService;
    @Resource private HistoryService historyService;
    @Resource private BpmStyleAssignmentService styleAssignmentService;

    public static void validateConfig(ClothingNodePageConfig config) {
        if (!Set.of("LEGACY", "FIXED", "SELECT", "DISABLED").contains(Objects.toString(config.getReturnMode(), "")))
            invalid("退回方式不合法");
        if (config.getAllowRejectEnd() == null) invalid("请明确是否允许驳回结束");
        List<String> keys = config.getReturnTargetNodeKeys();
        if (keys == null || keys.size() > 30 || new HashSet<>(keys).size() != keys.size()
                || keys.stream().anyMatch(key -> key == null || !key.matches("[A-Za-z_][A-Za-z0-9_.-]{0,99}")))
            invalid("退回目标不能重复、为空或超过30个");
        if ("FIXED".equals(config.getReturnMode()) && keys.size() != 1) invalid("固定退回必须配置一个目标节点");
        if ("SELECT".equals(config.getReturnMode()) && keys.isEmpty()) invalid("选择退回必须配置允许退回的目标节点");
    }

    public static void validateModel(BpmnModel model, String sourceKey, ClothingNodePageConfig config) {
        validateConfig(config);
        if (!Set.of("FIXED", "SELECT").contains(config.getReturnMode())) return;
        FlowElement source = BpmnModelUtils.getFlowElementById(model, sourceKey);
        for (String key : config.getReturnTargetNodeKeys()) {
            FlowElement target = BpmnModelUtils.getFlowElementById(model, key);
            if (key.equals(sourceKey) || !(target instanceof UserTask)
                    || !BpmnModelUtils.isSequentialReachable(source, target, null))
                invalid("退回目标必须是当前节点之前串行可达的用户任务：" + key);
        }
    }

    public ClothingNodePageConfig config(Task task) {
        return ClothingNodePageConfig.read(repositoryService.getBpmnModel(task.getProcessDefinitionId())).stream()
                .filter(page -> page.nodeKey().equals(task.getTaskDefinitionKey())).map(ClothingNodePageConfig.NodePage::config)
                .findFirst().orElse(null);
    }

    public List<Target> targets(Task task, BpmnModel model, ClothingNodePageConfig config) {
        validateModel(model, task.getTaskDefinitionKey(), config);
        if (!Set.of("FIXED", "SELECT").contains(config.getReturnMode())) return List.of();
        Set<String> visited = new HashSet<>();
        historyService.createHistoricTaskInstanceQuery().processInstanceId(task.getProcessInstanceId())
                .taskTenantId(FlowableUtils.getTenantId()).finished().list()
                .forEach(item -> visited.add(item.getTaskDefinitionKey()));
        List<Target> result = new ArrayList<>();
        for (String key : config.getReturnTargetNodeKeys()) {
            if (!visited.contains(key)) continue;
            try { styleAssignmentService.validateReturnTarget(task, key); }
            catch (cn.iocoder.yudao.framework.common.exception.ServiceException ex) { continue; }
            FlowElement element = BpmnModelUtils.getFlowElementById(model, key);
            result.add(new Target(key, element.getName() == null ? key : element.getName()));
        }
        return result;
    }

    /** 通用 BPM 退回入口同样执行白名单限制，不能仅依赖弹窗过滤。 */
    public void validateReturn(Task task, String target, String reason) {
        ClothingNodePageConfig config = config(task);
        if (config == null) return;
        requireReason(reason);
        if ("LEGACY".equals(config.getReturnMode())) return;
        if (!Set.of("FIXED", "SELECT").contains(config.getReturnMode())) invalid("当前节点未启用退回修改");
        ClothingNodePageTaskGuard.validateButton(repositoryService, task, "reject");
        if (targets(task, repositoryService.getBpmnModel(task.getProcessDefinitionId()), config).stream()
                .noneMatch(item -> item.nodeKey().equals(target))) invalid("退回目标未配置、未执行或不符合整轮款式退回规则");
    }

    public void validateReject(Task task, boolean explicitEnd, String reason) {
        ClothingNodePageConfig config = config(task);
        if (config == null) return;
        requireReason(reason);
        boolean legacy = "LEGACY".equals(config.getReturnMode());
        if (legacy && !explicitEnd) {
            var node = BpmnModelUtils.getFlowElementById(repositoryService.getBpmnModel(task.getProcessDefinitionId()),
                    task.getTaskDefinitionKey());
            // 兼容旧的退回指定节点策略，但旧策略终止流程也必须显式开启开关。
            if (BpmnModelUtils.parseRejectHandlerType(node) == BpmUserTaskRejectHandlerTypeEnum.RETURN_USER_TASK) return;
        }
        if ((!legacy && !explicitEnd) || !Boolean.TRUE.equals(config.getAllowRejectEnd()))
            invalid("当前节点请使用退回修改；只有明确启用驳回结束后才能终止流程");
        ClothingNodePageTaskGuard.validateButton(repositoryService, task, "reject");
    }

    public static void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.trim().length() > 1000) invalid("退回或驳回原因必填且不超过1000字");
    }
}
