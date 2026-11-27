package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 道具库：用 category 区分「道具图」与「配饰图」。
 *
 * PROP = 道具图，ACCESSORY = 配饰图；历史数据回填为 PROP。
 */
@TableName("clothing_prop")
@Data
@EqualsAndHashCode(callSuper = true)
public class ClothingPropDO extends ClothingImageDO {

    private String category;
}