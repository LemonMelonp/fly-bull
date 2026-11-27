package cn.iocoder.yudao.module.bpm.service.definition.dto;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import lombok.Data;
import org.flowable.bpmn.model.UserTask;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.NAMESPACE;

/** 审核节点的只读输入数据通过后，显式导出一份服务端成果快照。 */
@Data
public class BpmApprovedStyleOutput {
    public static final String ATTRIBUTE = "approvedStyleOutput";
    public static final String PREFIX = "__bpm_approved_styles_";
    public static final String OUTPUT_FIELD = PREFIX + "output";
    public static final String SNAPSHOT_VARIABLE = PREFIX + "snapshot";
    public static final String INVALID_TASKS_VARIABLE = PREFIX + "invalid_task_ids";
    public static final String COMPONENT_TYPE = "ApprovedStyleOutput";

    private Boolean enabled;
    private String sourceField;
    private String title;

    public static BpmApprovedStyleOutput parse(UserTask task) {
        String json = task.getAttributeValue(NAMESPACE, ATTRIBUTE);
        if (StrUtil.isBlank(json)) return null;
        BpmApprovedStyleOutput config = JsonUtils.parseObject(json, BpmApprovedStyleOutput.class);
        return config != null && Boolean.TRUE.equals(config.getEnabled()) ? config : null;
    }
}
