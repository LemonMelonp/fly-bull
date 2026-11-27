package cn.iocoder.yudao.module.bpm.service.definition.dto;

import lombok.Data;

/** 动作按钮的单个输入参数契约。 */
@Data
public class BpmFormActionInputDefinition {

    public static final String SOURCE_FORM_COMPONENT = "FORM_COMPONENT";
    public static final String SOURCE_INPUT_SLOT = "INPUT_SLOT";
    public static final String SOURCE_CONSTANT = "CONSTANT";

    /** API 请求中的参数名。 */
    private String inputKey;
    /** FORM_COMPONENT、INPUT_SLOT 或 CONSTANT。 */
    private String sourceType;
    /** 来源组件的稳定 field；固定值来源时为空。 */
    private String sourceField;
    /** 仅用于设计器显示和版本快照阅读，不参与运行时寻址。 */
    private String sourceTitle;
    private String dataType;
    private Boolean required;
    private Object constantValue;

}
