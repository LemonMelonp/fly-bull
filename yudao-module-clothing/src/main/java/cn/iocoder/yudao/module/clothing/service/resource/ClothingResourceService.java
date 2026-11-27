package cn.iocoder.yudao.module.clothing.service.resource;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.api.asset.AiBusinessAssetApi;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.*;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.*;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.infra.api.file.FileReferenceChecker;
import cn.iocoder.yudao.module.infra.dal.dataobject.file.FileDO;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** 四库使用静态 Mapper，租户内共享；不根据客户端字符串拼接表名。 */
@Service
public class ClothingResourceService implements FileReferenceChecker {
    public enum Kind { MODEL, SCENE, PROP, MATERIAL, REFERENCE, ASSET }
    /**
     * 资源分类：只校验格式，不限定具体业务用途。
     * 资源库与道具库共用这套规则，新用途直接使用新的分类名，无需改表或改后端。
     */
    private static final Pattern RESOURCE_CATEGORY_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{0,31}");
    private final Map<Kind, Store<?>> stores;
    private final FileApi files;
    private final AiBusinessAssetApi assets;
    private final ClothingModelMapper models;
    @jakarta.annotation.Resource
    private ClothingResourceCategoryService categories;
    @jakarta.annotation.Resource
    private FileMapper uploadFileMapper;

    public ClothingResourceService(ClothingModelMapper models, ClothingSceneMapper scenes,
            ClothingPropMapper props, ClothingMaterialMapper materials, ClothingReferenceMapper references,
            FileApi files, AiBusinessAssetApi assets) {
        this.files = files;
        this.assets = assets;
        this.models = models;
        stores = Map.of(Kind.MODEL, new Store<>(models, ClothingModelDO::new, ClothingModelDO.class),
            Kind.SCENE, new Store<>(scenes, ClothingSceneDO::new, ClothingSceneDO.class),
            Kind.PROP, new Store<>(props, ClothingPropDO::new, ClothingPropDO.class),
            Kind.MATERIAL, new Store<>(materials, ClothingMaterialDO::new, ClothingMaterialDO.class),
            Kind.REFERENCE, new Store<>(references, ClothingReferenceDO::new, ClothingReferenceDO.class));
    }

    public PageResult<ResourceRespVO> page(Kind kind, ResourcePageReqVO req) {
        TenantContextHolder.getRequiredTenantId();
        if (kind == Kind.ASSET) {
            var page = assets.pageOwnCompletedAssets(req, req.getType(), req.getCreateTime(), req.getName());
            var list = page.getList().stream().map(asset -> {
                var vo = new ResourceRespVO();
                vo.setId(asset.id()); vo.setFileId(asset.fileId()); vo.setUrl(asset.url());
                vo.setType(asset.type()); vo.setSize(asset.size()); vo.setCreateTime(asset.createTime());
                vo.setName("生成资产-" + asset.id()); vo.setDescription(null);
                vo.setStyleNo(asset.styleNo()); vo.setColor(null); vo.setSourceType("AI_ASSET");
                vo.setSourceAssetId(asset.id());
                return vo;
            }).toList();
            return new PageResult<>(list, page.getTotal());
        }
        if (kind == Kind.REFERENCE) return pageReference(req);
        if (kind == Kind.PROP) return withLibrary(kind, pageProp(req));
        if (kind == Kind.MODEL) {
            normalizeModelQuery(req);
            var page = modelStore().page(req, q -> q.eq(ClothingModelDO::getGalleryPurpose, req.getGalleryPurpose()));
            return withLibrary(kind, new PageResult<>(BeanUtils.toBean(page.getList(), ResourceRespVO.class), page.getTotal()));
        }
        var page = stores.get(kind).page(req);
        return withLibrary(kind, new PageResult<>(BeanUtils.toBean(page.getList(), ResourceRespVO.class), page.getTotal()));
    }

    private PageResult<ResourceRespVO> withLibrary(Kind kind, PageResult<ResourceRespVO> page) {
        page.getList().forEach(row -> row.setLibrary(kind.name().toLowerCase(Locale.ROOT)));
        return page;
    }

    @SuppressWarnings("unchecked")
    private Store<ClothingModelDO> modelStore() {
        return (Store<ClothingModelDO>) stores.get(Kind.MODEL);
    }

    private static String purpose(String value) {
        String result = value == null ? "REFERENCE" : value.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("REFERENCE", "AI_ORIGINAL", "AI_RETOUCHED").contains(result))
            throw new IllegalArgumentException("模特图库用途不合法");
        return result;
    }

    private static void normalizeModelQuery(ResourcePageReqVO req) {
        req.setGalleryPurpose(purpose(req.getGalleryPurpose()));
        String style = trim(req.getStyleNo());
        if (style != null && style.length() > 128) throw new IllegalArgumentException("款号不超过128字符");
        req.setStyleNo(style == null || style.isEmpty() ? null : style);
        req.setColor(null);
        req.setType(trim(req.getType()));
    }

    public PageResult<ModelStyleGroupRespVO> modelStyleGroups(ResourcePageReqVO req) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        normalizeModelQuery(req);
        if ("REFERENCE".equals(req.getGalleryPurpose())) throw new IllegalArgumentException("参考素材不按款号分组");
        if (req.getPageNo() < 1 || req.getPageSize() < 1 || req.getPageSize() > 100)
            throw new IllegalArgumentException("分页大小必须为1至100");
        long total = models.countStyleGroups(tenant, req);
        return new PageResult<>(total == 0 ? List.of() : models.selectStyleGroups(tenant, req,
                (long) (req.getPageNo() - 1) * req.getPageSize(), req.getPageSize()), total);
    }

    /** 资源库共用一张表，分页时按调用方的分类缩小范围。 */
    private PageResult<ResourceRespVO> pageReference(ResourcePageReqVO req) {
        var page = referenceStore().page(req, query -> {
            String category = trim(req.getCategory());
            if (category != null && !category.isEmpty())
                query.eq(ClothingReferenceDO::getCategory, category.toUpperCase(Locale.ROOT));
        });
        return new PageResult<>(BeanUtils.toBean(page.getList(), ResourceRespVO.class), page.getTotal());
    }

    @SuppressWarnings("unchecked")
    private Store<ClothingReferenceDO> referenceStore() {
        return (Store<ClothingReferenceDO>) stores.get(Kind.REFERENCE);
    }

    /** 道具库共用一张表，分页时按道具图 / 配饰图缩小范围。 */
    private PageResult<ResourceRespVO> pageProp(ResourcePageReqVO req) {
        var page = propStore().page(req, query -> {
            String category = trim(req.getCategory());
            if (category != null && !category.isEmpty())
                query.eq(ClothingPropDO::getCategory, category.toUpperCase(Locale.ROOT));
        });
        return new PageResult<>(BeanUtils.toBean(page.getList(), ResourceRespVO.class), page.getTotal());
    }

    @SuppressWarnings("unchecked")
    private Store<ClothingPropDO> propStore() {
        return (Store<ClothingPropDO>) stores.get(Kind.PROP);
    }

    public ResourceRespVO get(Kind kind, Long id) {
        if (kind == Kind.ASSET) {
            var page = assets.pageOwnCompletedAssets(new cn.iocoder.yudao.framework.common.pojo.PageParam() {{ setPageSize(1); }}, null, null, String.valueOf(id));
            return page.getList().stream().filter(a -> Objects.equals(a.id(), id)).findFirst().map(a -> {
                var vo = new ResourceRespVO(); vo.setId(a.id()); vo.setFileId(a.fileId()); vo.setUrl(a.url());
                vo.setType(a.type()); vo.setSize(a.size()); vo.setCreateTime(a.createTime()); vo.setName("生成资产-" + a.id());
                vo.setSourceType("AI_ASSET"); vo.setSourceAssetId(a.id()); return vo;
            }).orElseThrow(() -> new IllegalArgumentException("资产不存在或无权访问"));
        }
        var result = BeanUtils.toBean(required(kind, id), ResourceRespVO.class);
        if (kind != Kind.REFERENCE) result.setLibrary(kind.name().toLowerCase(Locale.ROOT));
        return result;
    }

    public ResourceRespVO upload(Kind kind, ResourceSaveReqVO req, MultipartFile upload) throws IOException {
        if (kind == Kind.ASSET) throw new IllegalArgumentException("资产库仅支持读取");
        TenantContextHolder.getRequiredTenantId();
        validate(kind, req);
        if (upload == null || upload.isEmpty()) throw new IllegalArgumentException("文件不能为空");
        validateCategory(kind, req, null);
        if (kind == Kind.MODEL && !"REFERENCE".equals(req.getGalleryPurpose())
                && (upload.getContentType() == null || !upload.getContentType().startsWith("image/")))
            throw new IllegalArgumentException("AI模特图库只支持图片");
        // 随机文件名避免不同业务上传相互覆盖；业务名称保存在业务表。
        String original = cn.iocoder.yudao.module.infra.framework.file.core.utils.FilePathUtils.validateFileName(upload.getOriginalFilename());
        String extension = original == null ? "" : cn.hutool.core.io.FileUtil.extName(original);
        String name = UUID.randomUUID().toString().replace("-", "") + (extension.isEmpty() ? "" : "." + extension);
        var file = files.createFileWithInfo(upload.getBytes(), name, "clothing", upload.getContentType());
        // 仅保留原始名称元数据，不改变 UUID 存储路径和重复文件名隔离规则。
        if (original != null && !original.isBlank()) {
            uploadFileMapper.updateById(new FileDO()
                .setId(file.getId()).setName(original));
        }
        var row = stores.get(kind).fresh();
        apply(row, req);
        row.setFileId(file.getId());
        row.setUrl(file.getUrl());
        row.setType(file.getType());
        row.setSize(file.getSize());
        row.setSourceType("UPLOAD");
        stores.get(kind).insert(row);
        return get(kind, row.getId());
    }

    /** 无外层事务：唯一冲突后的查询使用新语句快照，避免 RR 事务看不到并发提交。 */
    public ResourceRespVO createFromAsset(ResourceSaveReqVO req) {
        validate(Kind.MATERIAL, req);
        validateCategory(Kind.MATERIAL, req, null);
        if (req.getSourceAssetId() == null) throw new IllegalArgumentException("资产编号不能为空");
        var asset = assets.getOwnCompletedImage(req.getSourceAssetId());
        var store = stores.get(Kind.MATERIAL);
        var existing = store.byAsset(asset.id());
        if (existing != null) return get(Kind.MATERIAL, existing.getId());
        var row = store.fresh();
        apply(row, req);
        row.setSourceType("AI_ASSET");
        row.setSourceAssetId(asset.id());
        row.setFileId(asset.fileId());
        row.setUrl(asset.url());
        row.setType(asset.type());
        row.setSize(asset.size());
        try {
            store.insert(row);
        } catch (DuplicateKeyException ex) {
            existing = store.byAsset(asset.id());
            if (existing == null) throw ex;
            return get(Kind.MATERIAL, existing.getId());
        }
        return get(Kind.MATERIAL, row.getId());
    }

    public void update(Kind kind, ResourceSaveReqVO req) {
        if (kind == Kind.ASSET) throw new IllegalArgumentException("资产库仅支持读取");
        if (kind != Kind.MODEL) validate(kind, req);
        var row = required(kind, req.getId());
        if (row instanceof ClothingModelDO model) {
            // 旧调用省略用途时保留原用途；禁止通过编辑把成果图变成参考素材。
            if (req.getGalleryPurpose() == null) req.setGalleryPurpose(model.getGalleryPurpose());
            if (!Objects.equals(purpose(model.getGalleryPurpose()), purpose(req.getGalleryPurpose())))
                throw new IllegalArgumentException("图库用途不能修改，请在目标图库重新上传");
        }
        validate(kind, req);
        validateCategory(kind, req, row instanceof ClothingImageDO image ? image.getCategoryId() : null);
        apply(row, req);
        stores.get(kind).update(row);
    }

    public void delete(Kind kind, Long id) {
        if (kind == Kind.ASSET) throw new IllegalArgumentException("资产库仅支持读取");
        required(kind, id);
        stores.get(kind).delete(id);
    }

    private ClothingResourceDO required(Kind kind, Long id) {
        Long tenant = TenantContextHolder.getRequiredTenantId();
        var row = id == null ? null : stores.get(kind).get(id);
        if (row == null || !Objects.equals(tenant, row.getTenantId()))
            throw new IllegalArgumentException("资源不存在或无权访问");
        return row;
    }

    public static void validate(Kind kind, ResourceSaveReqVO req) {
        req.setName(trim(req.getName()));
        req.setDescription(trim(req.getDescription()));
        req.setStyleNo(trim(req.getStyleNo()));
        req.setColor(trim(req.getColor()));
        if (req.getName() == null || req.getName().isEmpty() || req.getName().length() > 255)
            throw new IllegalArgumentException("名称必填且不超过255字符");
        if (req.getDescription() != null && req.getDescription().length() > 2000)
            throw new IllegalArgumentException("说明不能超过2000字符");
        if (kind == Kind.MATERIAL) {
            // 选填；空串兼容已执行的 NOT NULL 列，也允许编辑时清空原值。
            if (req.getStyleNo() == null) req.setStyleNo("");
            if (req.getColor() == null) req.setColor("");
            if (req.getStyleNo().length() > 128)
                throw new IllegalArgumentException("素材款号不超过128字符");
            if (req.getColor().length() > 64)
                throw new IllegalArgumentException("素材颜色不超过64字符");
        } else if (kind == Kind.MODEL) {
            req.setGalleryPurpose(purpose(req.getGalleryPurpose()));
            req.setColor(null);
            if (!"REFERENCE".equals(req.getGalleryPurpose())) {
                if (req.getStyleNo() == null || req.getStyleNo().isEmpty() || req.getStyleNo().length() > 128)
                    throw new IllegalArgumentException("AI模特图片款号必填且不超过128字符");
            } else {
                req.setStyleNo(null);
            }
        } else {
            req.setStyleNo(null);
            req.setColor(null);
        }
        if (kind == Kind.REFERENCE || kind == Kind.PROP) {
            String category = trim(req.getCategory());
            // 前端固定传大写标识；这里仍做归一化，避免大小写导致入库或查询不一致。
            category = category == null ? null : category.toUpperCase(Locale.ROOT);
            // 道具库历史调用可能不带分类，缺省归入「道具图」。
            if (category == null && kind == Kind.PROP) category = "PROP";
            if (category == null || !RESOURCE_CATEGORY_PATTERN.matcher(category).matches())
                throw new IllegalArgumentException("资源分类必须为 1-32 位大写字母、数字或下划线");
            req.setCategory(category);
        } else {
            req.setCategory(null);
        }
    }

    private static String trim(String value) { return value == null ? null : value.trim(); }
    private void validateCategory(Kind kind, ResourceSaveReqVO req, Long previous) {
        if (kind != Kind.REFERENCE && kind != Kind.ASSET && req.getCategoryId() != null)
            categories.validateAssignment(kind.name().toLowerCase(Locale.ROOT), req.getCategoryId(), previous);
    }
    private static void apply(ClothingResourceDO row, ResourceSaveReqVO req) {
        if (row instanceof ClothingImageDO image && req.getCategoryId() != null)
            image.setCategoryId(req.getCategoryId() == 0 ? null : req.getCategoryId());
        row.setName(req.getName());
        row.setDescription(req.getDescription());
        row.setStyleNo(req.getStyleNo());
        row.setColor(req.getColor());
        if (row instanceof ClothingReferenceDO reference) reference.setCategory(req.getCategory());
        if (row instanceof ClothingPropDO prop) prop.setCategory(req.getCategory());
        if (row instanceof ClothingModelDO model) model.setGalleryPurpose(req.getGalleryPurpose());
    }

    @Override
    public boolean isReferenced(Long fileId) {
        return TenantUtils.executeIgnore(() -> stores.values().stream().anyMatch(store -> store.references(fileId)));
    }

    private static final class Store<T extends ClothingResourceDO> {
        private final BaseMapperX<T> mapper;
        private final Supplier<T> factory;
        private final Class<T> entityClass;
        private Store(BaseMapperX<T> mapper, Supplier<T> factory, Class<T> entityClass) {
            this.mapper = mapper;
            this.factory = factory;
            this.entityClass = entityClass;
        }
        T fresh() { return factory.get(); }
        private LambdaQueryWrapperX<T> query() {
            var query = new LambdaQueryWrapperX<T>();
            query.setEntityClass(entityClass);
            return query;
        }
        T get(Long id) { return mapper.selectById(id); }
        void insert(ClothingResourceDO row) {
            T typed = BeanUtils.toBean(row, entityClass);
            typed.setTenantId(TenantContextHolder.getRequiredTenantId());
            mapper.insert(typed);
            row.setId(typed.getId());
        }
        void update(ClothingResourceDO row) { mapper.updateById(BeanUtils.toBean(row, entityClass)); }
        void delete(Long id) { mapper.deleteById(id); }
        T byAsset(Long assetId) {
            return mapper.selectOne(query().eq(ClothingResourceDO::getSourceAssetId, assetId)
                    .eq(ClothingResourceDO::getTenantId, TenantContextHolder.getRequiredTenantId()));
        }
        boolean references(Long id) {
            return mapper.selectCount(query().eq(ClothingResourceDO::getFileId, id)) > 0;
        }
        PageResult<T> page(ResourcePageReqVO req) { return page(req, null); }
        PageResult<T> page(ResourcePageReqVO req, Consumer<LambdaQueryWrapperX<T>> customizer) {
            var query = query()
                    .eq(ClothingResourceDO::getTenantId, TenantContextHolder.getRequiredTenantId())
                    .likeIfPresent(ClothingResourceDO::getName, req.getName())
                    .eqIfPresent(ClothingResourceDO::getStyleNo, req.getStyleNo())
                    .eqIfPresent(ClothingResourceDO::getColor, req.getColor())
                    .likeRightIfPresent(ClothingResourceDO::getType, trim(req.getType()))
                    .betweenIfPresent(ClothingResourceDO::getCreateTime, req.getCreateTime())
                    .orderByDesc(ClothingResourceDO::getId);
            if (customizer != null) customizer.accept(query);
            if (ClothingImageDO.class.isAssignableFrom(entityClass) && req.getCategoryId() != null) {
                if (req.getCategoryId() < 0) throw new IllegalArgumentException("分类编号不能为负数");
                if (req.getCategoryId() == 0) query.apply("category_id IS NULL");
                else query.apply("category_id = {0}", req.getCategoryId());
            }
            return mapper.selectPage(req, query);
        }
    }
}