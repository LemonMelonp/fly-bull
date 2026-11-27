package cn.iocoder.yudao.module.clothing.service.resource;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingResourceCategoryDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ClothingResourceCategoryService {
    private final ClothingResourceCategoryMapper mapper;
    private final ClothingResourceImageMapper images;

    public static String library(String value, boolean optional) {
        if (optional && (value == null || value.isBlank())) return null;
        if (!Set.of("material", "model", "scene", "prop").contains(value == null ? "" : value))
            throw new IllegalArgumentException("库类型必须为material/model/scene/prop");
        return value;
    }

    public List<ResourceCategoryVO> list(String library) {
        var query = new LambdaQueryWrapperX<ClothingResourceCategoryDO>()
            .eq(ClothingResourceCategoryDO::getTenantId, TenantContextHolder.getRequiredTenantId())
            .eqIfPresent(ClothingResourceCategoryDO::getLibrary, library(library, true))
            .orderByAsc(ClothingResourceCategoryDO::getSort, ClothingResourceCategoryDO::getId);
        return BeanUtils.toBean(mapper.selectList(query), ResourceCategoryVO.class);
    }

    public ResourceCategoryVO get(Long id) { return BeanUtils.toBean(required(id), ResourceCategoryVO.class); }

    private ClothingResourceCategoryDO required(Long id) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        var row = id == null ? null : mapper.selectById(id);
        if (row == null || !Objects.equals(tenant, row.getTenantId()))
            throw new IllegalArgumentException("分类不存在或无权访问");
        return row;
    }

    private void validate(ResourceCategoryVO req) {
        library(req.getLibrary(), false);
        req.setName(req.getName() == null ? null : req.getName().trim());
        if (req.getName() == null || req.getName().isEmpty() || req.getName().length() > 100)
            throw new IllegalArgumentException("分类名称必填且不超过100字符");
        if (req.getSort() == null) req.setSort(0);
        if (req.getStatus() == null) req.setStatus(0);
        if (req.getStatus() != 0 && req.getStatus() != 1)
            throw new IllegalArgumentException("分类状态必须为0或1");
    }

    public Long create(ResourceCategoryVO req) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        validate(req);
        var row = BeanUtils.toBean(req, ClothingResourceCategoryDO.class);
        row.setId(null);
        row.setTenantId(tenant);
        mapper.insert(row);
        return row.getId();
    }

    public void update(ResourceCategoryVO req) {
        var row = required(req.getId());
        validate(req);
        if (!row.getLibrary().equals(req.getLibrary()))
            throw new IllegalArgumentException("分类所属库不能修改");
        row.setName(req.getName()); row.setSort(req.getSort()); row.setStatus(req.getStatus());
        mapper.updateById(row);
    }

    public void delete(Long id) {
        required(id);
        if (images.references(TenantContextHolder.getRequiredTenantId(), id) > 0)
            throw new IllegalArgumentException("分类仍被资源引用，请先移除资源分类");
        mapper.deleteById(id);
    }

    /** 停用分类仍允许读取和保留，但不能新增关联。 */
    public void validateAssignment(String library, Long id, Long previous) {
        TenantContextHolder.getRequiredTenantId();
        if (id == null || id == 0) return;
        if (id < 0) throw new IllegalArgumentException("分类编号不能为负数");
        var row = required(id);
        if (!row.getLibrary().equals(library)) throw new IllegalArgumentException("分类不属于当前库");
        if (!Objects.equals(id, previous) && !Objects.equals(row.getStatus(), 0))
            throw new IllegalArgumentException("分类已停用");
    }

    public PageResult<ResourceRespVO> page(ResourceImagePageReqVO req) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        req.setLibrary(library(req.getLibrary(), true));
        if (req.getCategoryId() != null && req.getCategoryId() < 0)
            throw new IllegalArgumentException("分类编号不能为负数");
        if (req.getPageNo() == null || req.getPageNo() < 1 || req.getPageSize() == null
                || req.getPageSize() < 1 || req.getPageSize() > 100)
            throw new IllegalArgumentException("分页大小必须为1至100");
        req.setName(req.getName() == null || req.getName().isBlank() ? null : req.getName().trim());
        long count = images.count(tenant, req);
        return new PageResult<>(count == 0 ? List.of() : images.page(tenant, req,
            (long) (req.getPageNo() - 1) * req.getPageSize()), count);
    }
}