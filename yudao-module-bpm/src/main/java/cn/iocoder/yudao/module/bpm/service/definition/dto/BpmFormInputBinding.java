package cn.iocoder.yudao.module.bpm.service.definition.dto;

import lombok.Data;

/** 流程节点输入槽位与前置节点组件之间的映射。 */
@Data
public class BpmFormInputBinding {

    public static final String SOURCE_NODE_COMPONENT = "NODE_COMPONENT";
    public static final String SOURCE_NODE_ACTION_OUTPUT = "NODE_ACTION_OUTPUT";
    public static final String SOURCE_CURRENT_ACTION_OUTPUT = "CURRENT_ACTION_OUTPUT";

    private String targetField;
    private String targetTitle;
    private String targetDataType;
    private String sourceNodeKey;
    private String sourceNodeName;
    private Long sourceFormVersionId;
    private String sourceField;
    private String sourceTitle;
    private String sourceComponentType;
    private String sourceOutput;
    /** 来源类型。历史配置为空时按 NODE_COMPONENT 处理。 */
    private String sourceType;
    /** 动作按钮稳定编码。 */
    private String sourceActionKey;
    /** 动作输出稳定编码。 */
    private String sourceOutputKey;
    /** 动作输出的数据类型。 */
    private String sourceOutputDataType;

}
