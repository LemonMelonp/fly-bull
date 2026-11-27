package cn.iocoder.yudao.module.bpm.service.definition.dto;

import lombok.Data;

import java.util.List;

/** 已发布表单版本中的动作按钮契约。 */
@Data
public class BpmFormActionDefinition {

    private String actionKey;
    private String buttonText;
    private String apiUrl;
    private String httpMethod;
    /** null 表示兼容旧版本：沿用当前表单普通字段；空数组表示明确无入参。 */
    private List<BpmFormActionInputDefinition> inputs;
    private String outputKey;
    private String outputDataType;
    /** 支持 $.data.images 或 data.images。 */
    private String outputPath;

}
