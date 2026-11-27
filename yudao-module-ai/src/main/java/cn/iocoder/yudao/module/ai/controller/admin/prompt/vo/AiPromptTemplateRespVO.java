package cn.iocoder.yudao.module.ai.controller.admin.prompt.vo;

import cn.iocoder.yudao.module.ai.dal.dataobject.prompt.AiPromptTemplateDO;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AiPromptTemplateRespVO extends AiPromptTemplateDO {
    private Boolean favorite;
    private LocalDateTime lastUsedTime;
    private Boolean editable;
}
