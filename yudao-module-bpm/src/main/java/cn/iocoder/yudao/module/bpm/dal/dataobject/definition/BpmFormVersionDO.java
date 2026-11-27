package cn.iocoder.yudao.module.bpm.dal.dataobject.definition;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/** BPM 动态表单不可变版本。流程模型和节点 formKey 均保存本表 id。 */
@TableName(value = "bpm_form_version", autoResultMap = true)
@KeySequence("bpm_form_version_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmFormVersionDO extends BaseDO {

    @TableId
    private Long id;
    private Long formId;
    private Integer versionNo;
    private Integer status;
    private String conf;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> fields;
    private String schemaHash;
    private Long publishedBy;
    private LocalDateTime publishedTime;

    @TableField(exist = false)
    private String formName;
}
