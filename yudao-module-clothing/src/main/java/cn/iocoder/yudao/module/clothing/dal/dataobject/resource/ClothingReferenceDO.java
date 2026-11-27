package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 资源库：四个专用库（素材/模特/场景/道具）之外的图片统一存放，
 * 仅用 category 区分用途；分类只校验格式，新用途无需改表。
 */
@TableName("clothing_reference")
@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingReferenceDO extends ClothingResourceDO {

    private String category;
}
