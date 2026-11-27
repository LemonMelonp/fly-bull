package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Data;

/** 首版一条资源只对应一个文件；不支持多文件、版本和文件替换。 */
@Data
public abstract class ClothingResourceDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long fileId;
    private String name;
    private String description;
    private String url;
    private String type;
    private Long size;
    private String styleNo;
    private String color;
    private String sourceType;
    private Long sourceAssetId;
}