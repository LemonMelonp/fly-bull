package cn.iocoder.yudao.module.ai.dal.dataobject.image;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 一次调用可对应多个资产；本批次仅建结构，旧执行器尚不写入。 */
@Data
@TableName("ai_image_generation_asset")
public class AiImageGenerationAssetDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long taskId;
    private Long itemId;
    private String assetType;
    private Integer imageNo;
    private Long fileId;
    private String url;
    private String mimeType;
    private Long sizeBytes;
    private String contentHash;
}