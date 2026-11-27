package cn.iocoder.yudao.module.bpm.dal.dataobject.task;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bpm_data_artifact")
@KeySequence("bpm_data_artifact_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BpmDataArtifactDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long actionRunId;
    private String outputKey;
    private String dataType;
    private Integer schemaVersion;
    private String valueJson;
    private String payloadRef;
    private String contentHash;

}
