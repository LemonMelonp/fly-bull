package cn.iocoder.yudao.module.clothing.dal.dataobject.resource;
import com.baomidou.mybatisplus.annotation.TableName;
@TableName("clothing_model")
@lombok.Data
@lombok.EqualsAndHashCode(callSuper = true)
public class ClothingModelDO extends ClothingImageDO {
	/** REFERENCE / AI_ORIGINAL / AI_RETOUCHED，独立于普通分类。 */
	private String galleryPurpose;
}