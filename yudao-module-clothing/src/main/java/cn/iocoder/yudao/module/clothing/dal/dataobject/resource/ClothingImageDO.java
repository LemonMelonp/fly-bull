package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 四库业务分类，与用途编码相互独立。 */
@Data
@EqualsAndHashCode(callSuper = true)
public abstract class ClothingImageDO extends ClothingResourceDO {
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long categoryId;
}