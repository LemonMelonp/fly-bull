package cn.iocoder.yudao.module.clothing.service.resource;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.api.asset.AiBusinessAssetApi;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourcePageReqVO;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.ResourceSaveReqVO;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingMaterialDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.*;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.infra.api.file.FileApiImpl;
import cn.iocoder.yudao.module.infra.api.file.dto.FileInfoRespDTO;
import cn.iocoder.yudao.module.infra.dal.mysql.file.FileMapper;
import cn.iocoder.yudao.module.infra.service.file.FileConfigService;
import cn.iocoder.yudao.module.infra.service.file.FileServiceImpl;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static cn.iocoder.yudao.module.clothing.service.resource.ClothingResourceService.Kind.*;

class ClothingResourceServiceTest {
    private ClothingMaterialMapper mapper;
    private FileApi files;
    private AiBusinessAssetApi assets;
    private ClothingResourceService service;
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(10L);
        mapper = mock(ClothingMaterialMapper.class);
        files = mock(FileApi.class);
        assets = mock(AiBusinessAssetApi.class);
        service = new ClothingResourceService(mock(ClothingModelMapper.class),mock(ClothingSceneMapper.class),
                mock(ClothingPropMapper.class),mapper,mock(ClothingReferenceMapper.class),files,assets);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void categoryUpdatePreservesClearsAndAssigns() {
        var categories = mock(ClothingResourceCategoryService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"categories",categories);
        var row = new ClothingMaterialDO(); row.setId(1L); row.setTenantId(10L); row.setCategoryId(5L);
        when(mapper.selectById(1L)).thenReturn(row);
        var req = request(); req.setId(1L);
        service.update(MATERIAL,req); assertEquals(5L,row.getCategoryId());
        req.setCategoryId(0L); service.update(MATERIAL,req); assertNull(row.getCategoryId());
        req.setCategoryId(7L); service.update(MATERIAL,req); assertEquals(7L,row.getCategoryId());
        assertEquals(7L,service.get(MATERIAL,1L).getCategoryId());
        verify(categories).validateAssignment("material",7L,null);
    }
    @Test void assetPageForwardsDisplayedNameAndPreservesMapping() {
        var req = new ResourcePageReqVO(); req.setName("生成资产-27"); req.setType("image/");
        when(assets.pageOwnCompletedAssets(same(req), eq("image/"), isNull(), eq("生成资产-27")))
                .thenReturn(new PageResult<>(java.util.List.of(
                        new AiBusinessAssetApi.Asset(27L, 9L, "/27.png", "image/png", 1L)), 1L));
        var page = service.page(ASSET, req);
        assertEquals(1L, page.getTotal());
        assertEquals("生成资产-27", page.getList().get(0).getName());
        assertEquals(27L, page.getList().get(0).getSourceAssetId());
        assertEquals("AI_ASSET", page.getList().get(0).getSourceType());
        verify(assets).pageOwnCompletedAssets(same(req), eq("image/"), isNull(), eq("生成资产-27"));
    }
    private ResourceSaveReqVO request() {
        var req = new ResourceSaveReqVO();
        req.setName(" 示例 "); req.setStyleNo(" 款号 "); req.setColor(" 红 "); req.setSourceAssetId(8L);
        return req;
    }
    @Test void propCategoryDefaultsToPropAndNormalizes() {
        var req = request();
        // 老调用不带分类时默认归入道具图，避免历史表单上传失败。
        ClothingResourceService.validate(PROP, req);
        assertEquals("PROP", req.getCategory());
        req.setCategory(" accessory ");
        ClothingResourceService.validate(PROP, req);
        assertEquals("ACCESSORY", req.getCategory());
        req.setCategory("配饰");
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(PROP, req));
    }
    @Test void referenceCategoryIsRequiredAndNormalized() {
        var req = request();
        req.setCategory(" plan ");
        ClothingResourceService.validate(REFERENCE, req);
        assertEquals("PLAN", req.getCategory());
        // 参考图库不使用款号/颜色，避免客户端夹带脏数据。
        assertNull(req.getStyleNo());
        assertNull(req.getColor());
        // 资源库兜底存放四个专用库之外的图片，新用途只要求合法标识，无需改后端。
        req.setCategory("retouch_draft");
        ClothingResourceService.validate(REFERENCE, req);
        assertEquals("RETOUCH_DRAFT", req.getCategory());
        req.setCategory("含中文");
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(REFERENCE, req));
        req.setCategory("A".repeat(33));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(REFERENCE, req));
        req.setCategory("   ");
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(REFERENCE, req));
    }
    @Test void nonReferenceIgnoresClientCategory() {
        var req = request();
        req.setCategory("PLAN");
        ClothingResourceService.validate(MATERIAL, req);
        assertNull(req.getCategory());
    }
    @Test void trimsMaterial() {
        var req=request(); ClothingResourceService.validate(MATERIAL,req);
        assertEquals("示例",req.getName());
        assertEquals("款号",req.getStyleNo()); assertEquals("红",req.getColor());
    }
    @Test void validatesTrimmedBoundaries() {
        var req=request();
        req.setName(" " + "名".repeat(255) + " ");
        req.setStyleNo(" " + "款".repeat(128) + " ");
        req.setColor(" " + "红".repeat(64) + " ");
        assertDoesNotThrow(() -> ClothingResourceService.validate(MATERIAL,req));
        req.setName("名".repeat(256));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MATERIAL,req));
        req.setName("名称"); req.setColor("红".repeat(65));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MATERIAL,req));
        req.setColor("红"); req.setName("   ");
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MATERIAL,req));
    }
    @Test void pageUsesMimePrefix() {
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(configuration,"resource-test"), ClothingMaterialDO.class);
        when(mapper.selectPage(any(PageParam.class),
                any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenAnswer(invocation -> {
            var query = (com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<?>) invocation.getArgument(1);
            assertTrue(query.getSqlSegment().contains("type LIKE"));
            assertTrue(query.getParamNameValuePairs().containsValue("image/%")
                    || query.getParamNameValuePairs().containsValue("video/%"));
            assertTrue(query.getParamNameValuePairs().containsValue(10L));
            return new PageResult<>(java.util.List.of(),0L);
        });
        for (String type : new String[]{" image/ ","video/"}) {
            var req = new ResourcePageReqVO();
            req.setType(type);
            service.page(MATERIAL,req);
        }
    }
    @Test void springStartsWithoutCircularReferences() {
        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
            context.registerBean(ClothingModelMapper.class, () -> mock(ClothingModelMapper.class));
            context.registerBean(ClothingSceneMapper.class, () -> mock(ClothingSceneMapper.class));
            context.registerBean(ClothingPropMapper.class, () -> mock(ClothingPropMapper.class));
            context.registerBean(ClothingMaterialMapper.class, () -> mapper);
            context.registerBean(ClothingReferenceMapper.class, () -> mock(ClothingReferenceMapper.class));
            context.registerBean(AiBusinessAssetApi.class, () -> assets);
            context.registerBean(ClothingResourceCategoryService.class, () -> mock(ClothingResourceCategoryService.class));
                context.registerBean(FileMapper.class,
                    () -> mock(FileMapper.class));
                context.registerBean(FileConfigService.class,
                    () -> mock(FileConfigService.class));
            context.register(ClothingResourceService.class,
                    FileApiImpl.class,
                    FileServiceImpl.class);
            context.refresh();
                var fileService = context.getBean(FileServiceImpl.class);
            var checkers = (java.util.List<?>) org.springframework.test.util.ReflectionTestUtils
                    .getField(fileService,"referenceCheckers");
            assertTrue(checkers.contains(context.getBean(ClothingResourceService.class)));
        }
    }
    @Test void optionalMetadataAcrossAllWriteEntries() throws Exception {
        var file = new FileInfoRespDTO();
        file.setId(9L); file.setUrl("/a.png"); file.setType("image/png"); file.setSize(1L);
        when(files.createFileWithInfo(any(),anyString(),anyString(),anyString())).thenReturn(file);
        when(assets.getOwnCompletedImage(8L)).thenReturn(
                new AiBusinessAssetApi.Asset(8L,9L,"/a.png","image/png",1L));
        var stored = new ClothingMaterialDO(); stored.setId(1L); stored.setTenantId(10L);
        when(mapper.selectById(1L)).thenReturn(stored);
        doAnswer(invocation -> {
            ClothingMaterialDO row = invocation.getArgument(0);
            assertEquals("",row.getStyleNo()); assertEquals("",row.getColor());
            row.setId(1L);
            return 1;
        }).when(mapper).insert(any(ClothingMaterialDO.class));
        for (String value : new String[]{null,""," \t "}) {
            var req=request(); req.setStyleNo(value); req.setColor(value);
            assertNotNull(service.upload(MATERIAL,req,
                    new MockMultipartFile("file","a.png","image/png",new byte[]{1})));
            req=request(); req.setStyleNo(value); req.setColor(value);
            assertNotNull(service.createFromAsset(req));
            stored.setStyleNo("旧款"); stored.setColor("红");
            req=request(); req.setId(1L); req.setStyleNo(value); req.setColor(value);
            service.update(MATERIAL,req);
            assertEquals("",stored.getStyleNo()); assertEquals("",stored.getColor());
        }
        verify(mapper,times(6)).insert(any(ClothingMaterialDO.class));
        verify(mapper,times(3)).updateById(argThat((ClothingMaterialDO row) ->
                "".equals(row.getStyleNo()) && "".equals(row.getColor())));
    }
    @Test void rejectsLongMetadataBeforeAllWriteEntries() {
        for (boolean style : new boolean[]{true,false}) {
            var req=request();
            if (style) req.setStyleNo("款".repeat(129));
            else req.setColor("红".repeat(65));
            assertThrows(IllegalArgumentException.class, () -> service.upload(MATERIAL,req,
                    new MockMultipartFile("file","a.png","image/png",new byte[]{1})));
            assertThrows(IllegalArgumentException.class, () -> service.update(MATERIAL,req));
            assertThrows(IllegalArgumentException.class, () -> service.createFromAsset(req));
        }
        verifyNoInteractions(files,mapper,assets);
    }
    @Test void otherLibrariesDoNotRequireMetadata() {
        var req=request(); req.setStyleNo(null); req.setColor(null);
        assertDoesNotThrow(() -> ClothingResourceService.validate(MODEL,req));
    }
    @Test void rejectsLongMetadata() {
        var req=request(); req.setStyleNo("中".repeat(129));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MATERIAL,req));
        req.setStyleNo("中".repeat(128)); req.setColor("红".repeat(64));
        assertDoesNotThrow(() -> ClothingResourceService.validate(MATERIAL,req));
    }
    @Test void rejectsCrossTenantReadEvenWhenMapperReturnsRow() {
        var row=new ClothingMaterialDO(); row.setId(1L); row.setTenantId(20L);
        when(mapper.selectById(1L)).thenReturn(row);
        assertThrows(IllegalArgumentException.class, () -> service.get(MATERIAL,1L));
    }
    @Test void deletesOnlyBusinessReference() {
        var row=new ClothingMaterialDO(); row.setId(1L); row.setTenantId(10L); row.setFileId(9L);
        when(mapper.selectById(1L)).thenReturn(row);
        service.delete(MATERIAL,1L);
        verify(mapper).deleteById(1L); verifyNoInteractions(files);
    }
    @Test void existingAssetStillRequiresOwnershipAuthorization() {
        when(assets.getOwnCompletedImage(8L)).thenThrow(new IllegalArgumentException("无权访问"));
        assertThrows(IllegalArgumentException.class, () -> service.createFromAsset(request()));
        verifyNoInteractions(mapper,files);
    }
}