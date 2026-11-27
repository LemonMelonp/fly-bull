package cn.iocoder.yudao.module.ai.dal.dataobject.prompt;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 提示词正文不随任务引用动态变化，工作台另存实际请求快照。 */
@TableName("ai_prompt_template")
@KeySequence("ai_prompt_template_seq")
@Data
public class AiPromptTemplateDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long ownerId;
    private String name;
    private String type;
    private String scene;
    private String tags;
    private String content;
    private String description;
    /** PRIVATE / SHARED（仅租户内共享）。 */
    private String visibility;
    private Integer status;
    private Integer version;
}
