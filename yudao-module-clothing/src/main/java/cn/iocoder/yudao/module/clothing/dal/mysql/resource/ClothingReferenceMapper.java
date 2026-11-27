package cn.iocoder.yudao.module.clothing.dal.mysql.resource;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingReferenceDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ClothingReferenceMapper extends BaseMapperX<ClothingReferenceDO> {
    default java.util.List<ClothingReferenceDO> selectByUrls(java.util.Collection<String> urls) {
        if (urls.isEmpty()) return java.util.List.of();
        return selectList(new cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX<ClothingReferenceDO>()
                .in(ClothingReferenceDO::getUrl, urls).orderByAsc(ClothingReferenceDO::getId));
    }
}
