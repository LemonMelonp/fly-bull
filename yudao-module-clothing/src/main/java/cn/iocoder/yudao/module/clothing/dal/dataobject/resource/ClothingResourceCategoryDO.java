package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("clothing_resource_category")
public class ClothingResourceCategoryDO extends TenantBaseDO {
    @TableId
    private Long id;
    private String library;
    private String name;
    private Integer sort;
    private Integer status;
}