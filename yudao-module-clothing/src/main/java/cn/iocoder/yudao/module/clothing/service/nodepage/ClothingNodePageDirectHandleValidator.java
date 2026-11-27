package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmTaskCandidateStrategyEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmApprovedStyleOutput;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.UserTask;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.*;
import static cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig.invalid;

/** 发布与执行共用的直接完成约束；只开放无需任何表单输入的普通审批任务。 */
public final class ClothingNodePageDirectHandleValidator {
    private ClothingNodePageDirectHandleValidator() { }

    public static void validate(BpmnModel model, String nodeKey, BpmFormService formService) {
        if (model == null || !(BpmnModelUtils.getFlowElementById(model, nodeKey) instanceof UserTask node)) {
            invalid("直接完成的来源流程版本或用户任务不存在");
            return;
        }
        if (Boolean.TRUE.equals(BpmnModelUtils.parseReasonRequire(model, nodeKey)))
            invalid("直接完成不能要求填写审批意见，请关闭显示审批意见或改为弹窗办理");
        if (Boolean.TRUE.equals(BpmnModelUtils.parseSignEnable(model, nodeKey)))
            invalid("直接完成不能要求签名，请关闭签名或改为弹窗办理");
        var buttons = BpmnModelUtils.parseButtonsSetting(model, nodeKey);
        var approve = buttons == null ? null : buttons.get(1);
        if (approve != null && Boolean.FALSE.equals(approve.getEnable()))
            invalid("直接完成需要启用通过按钮");
        if (BpmApprovedStyleOutput.parse(node) != null)
            invalid("直接完成不支持输出审核通过成果，请改为弹窗办理");
        String bindings = node.getAttributeValue(NAMESPACE, USER_TASK_FORM_INPUT_BINDINGS);
        if (StrUtil.isNotBlank(bindings) && !empty(JsonUtils.parseObject(bindings, Object.class)))
            invalid("直接完成不支持输入槽位映射，请改为弹窗办理");
        if (StrUtil.isNotBlank(node.getFormKey())) {
            Long versionId;
            try {
                versionId = Long.valueOf(node.getFormKey());
                if (versionId <= 0) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                invalid("直接完成仅支持不绑定表单或绑定已发布的空表单");
                return;
            }
            var form = formService.validatePublishedFormVersion(versionId);
            if (form == null) {
                invalid("直接完成绑定的表单版本不存在");
                return;
            }
            if (form.getFields() != null && form.getFields().stream().anyMatch(field ->
                    !empty(JsonUtils.parseObject(field, Object.class))))
                invalid("直接完成仅支持空表单，当前版本含表单组件，请移除组件或改为弹窗办理");
        }
        // 不计算网关条件：任何可能的下一用户任务要求人工选人，都应使用弹窗办理。
        for (UserTask next : BpmnModelUtils.getNextUserTasks(node)) {
            Integer strategy = BpmnModelUtils.parseCandidateStrategy(next);
            if (Objects.equals(strategy, BpmTaskCandidateStrategyEnum.APPROVE_USER_SELECT.getStrategy())
                    || Objects.equals(strategy, BpmTaskCandidateStrategyEnum.START_USER_SELECT.getStrategy()))
                invalid("直接完成不支持选择下一节点审批人：" + next.getName() + "，请预设审批人或改为弹窗办理");
        }
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof Collection<?> list && list.isEmpty()
                || value instanceof Map<?, ?> map && map.isEmpty();
    }
}
