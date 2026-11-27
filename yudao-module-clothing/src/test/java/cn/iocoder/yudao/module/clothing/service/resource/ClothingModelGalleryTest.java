package cn.iocoder.yudao.module.clothing.service.resource;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.api.asset.AiBusinessAssetApi;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingModelDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.*;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockMultipartFile;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static cn.iocoder.yudao.module.clothing.service.resource.ClothingResourceService.Kind.MODEL;

class ClothingModelGalleryTest {
    ClothingModelMapper models;
    FileApi files;
    ClothingResourceService service;
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(10L);
        models = mock(ClothingModelMapper.class);
        files = mock(FileApi.class);
        service = new ClothingResourceService(models, mock(ClothingSceneMapper.class), mock(ClothingPropMapper.class),
                mock(ClothingMaterialMapper.class), mock(ClothingReferenceMapper.class), files, mock(AiBusinessAssetApi.class));
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(new com.baomidou.mybatisplus.core.MybatisConfiguration(), "gallery"), ClothingModelDO.class);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    ResourceSaveReqVO save(String purpose, String style) {
        var req = new ResourceSaveReqVO(); req.setName(" 图片 "); req.setGalleryPurpose(purpose); req.setStyleNo(style); return req;
    }
    @Test void defaultPageOnlyReferences() {
        when(models.selectPage(any(PageParam.class), any(Wrapper.class))).thenAnswer(call -> {
            LambdaQueryWrapper<?> q = call.getArgument(1);
            assertTrue(q.getSqlSegment().contains("gallery_purpose ="));
            assertTrue(q.getParamNameValuePairs().containsValue("REFERENCE"));
            assertTrue(q.getParamNameValuePairs().containsValue(10L));
            return new PageResult<>(List.of(), 0L);
        });
        service.page(MODEL, new ResourcePageReqVO());
        verify(models).selectPage(any(PageParam.class), any(Wrapper.class));
    }
    @Test void resultPageUsesNormalizedStyleAndPurpose() {
        var req = new ResourcePageReqVO(); req.setStyleNo(" 款1 "); req.setGalleryPurpose(" ai_original ");
        when(models.selectPage(any(PageParam.class), any(Wrapper.class))).thenAnswer(call -> {
            LambdaQueryWrapper<?> q = call.getArgument(1); q.getSqlSegment();
            assertTrue(q.getParamNameValuePairs().containsValue("款1"));
            assertTrue(q.getParamNameValuePairs().containsValue("AI_ORIGINAL"));
            return new PageResult<>(List.of(), 0L);
        });
        service.page(MODEL, req);
    }
    @Test void groupsAreDatabasePagedWithTenantAndFullTotal() {
        var req = new ResourcePageReqVO(); req.setGalleryPurpose("AI_RETOUCHED"); req.setStyleNo(" 款1 "); req.setPageNo(3); req.setPageSize(12);
        when(models.countStyleGroups(10L, req)).thenReturn(55L);
        when(models.selectStyleGroups(10L, req, 24L, 12)).thenReturn(List.of());
        assertEquals(55L, service.modelStyleGroups(req).getTotal());
        assertEquals("款1", req.getStyleNo());
        verify(models).selectStyleGroups(10L, req, 24L, 12);
    }
    @Test void rejectsInvalidPurposeAndEmptyOrLongStyle() {
        for (String style : new String[]{null, " \t ", "款".repeat(129)})
            assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MODEL, save("AI_ORIGINAL", style)));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MODEL, save("OTHER", "款")));
        assertThrows(IllegalArgumentException.class, () -> ClothingResourceService.validate(MODEL, save(" ai_re touched ", "款")));
        var req = save(" ai_retouched ", " 款 "); ClothingResourceService.validate(MODEL, req);
        assertEquals("款", req.getStyleNo()); assertEquals("AI_RETOUCHED", req.getGalleryPurpose());
    }
    @Test void legacyUploadsRemainReference() {
        var req = save(null, "旧调用款号"); ClothingResourceService.validate(MODEL, req);
        assertEquals("REFERENCE", req.getGalleryPurpose()); assertNull(req.getStyleNo());
    }
    @Test void rejectsNonImageBeforeFileCreation() {
        assertThrows(IllegalArgumentException.class, () -> service.upload(MODEL, save("AI_ORIGINAL", "款"),
                new MockMultipartFile("file", "a.mp4", "video/mp4", new byte[]{1})));
        verifyNoInteractions(files);
    }
    @Test void cannotMoveResultsIntoReferenceAndCannotEditOtherTenant() {
        var row = new ClothingModelDO(); row.setId(1L); row.setTenantId(10L); row.setGalleryPurpose("AI_ORIGINAL");
        when(models.selectById(1L)).thenReturn(row);
        var req = save("REFERENCE", null); req.setId(1L);
        assertThrows(IllegalArgumentException.class, () -> service.update(MODEL, req));
        row.setTenantId(20L);
        assertThrows(IllegalArgumentException.class, () -> service.get(MODEL, 1L));
        assertThrows(IllegalArgumentException.class, () -> service.update(MODEL, req));
        assertThrows(IllegalArgumentException.class, () -> service.delete(MODEL, 1L));
        verify(models, never()).updateById(any(ClothingModelDO.class));
    }
    @Test void rejectsUnboundedGroupsAndReferenceGroups() {
        var req = new ResourcePageReqVO();
        assertThrows(IllegalArgumentException.class, () -> service.modelStyleGroups(req));
        req.setGalleryPurpose("AI_ORIGINAL"); req.setPageSize(-1);
        assertThrows(IllegalArgumentException.class, () -> service.modelStyleGroups(req));
        verifyNoInteractions(models);
    }
    @Test void groupsRequireServerPermission() throws Exception {
        var method = ClothingResourceController.class.getMethod("styleGroups", ResourcePageReqVO.class);
        assertEquals("@ss.hasPermission('clothing:model:query')", method.getAnnotation(
                org.springframework.security.access.prepost.PreAuthorize.class).value());
    }
    @Test void dynamicGroupSqlParsesWithTenantInterceptor() throws Exception {
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        var req = new ResourcePageReqVO(); req.setGalleryPurpose("AI_ORIGINAL"); req.setStyleNo("款");
        req.setName("图片"); req.setType("image/");
        req.setCreateTime(new java.time.LocalDateTime[]{java.time.LocalDateTime.now().minusDays(1), java.time.LocalDateTime.now()});
        var interceptor = new com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor(
                new com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler() {
                    public net.sf.jsqlparser.expression.Expression getTenantId() {
                        return new net.sf.jsqlparser.expression.LongValue(10L);
                    }
                });
        for (var method : ClothingModelMapper.class.getDeclaredMethods()) {
            var select = method.getAnnotation(org.apache.ibatis.annotations.Select.class);
            if (select == null) continue;
            var source = new org.apache.ibatis.scripting.xmltags.XMLLanguageDriver().createSqlSource(
                    configuration, String.join(" ", select.value()), java.util.Map.class);
            var bound = source.getBoundSql(java.util.Map.of("tenantId", 10L, "req", req, "limit", 12, "offset", 24L));
            var parsed = interceptor.parserSingle(bound.getSql(), null);
            assertTrue(parsed.contains("tenant_id = 10"));
            assertTrue(parsed.contains("gallery_purpose = ?"));
            assertTrue(parsed.contains("style_no = ?"));
            assertFalse(parsed.contains("款"));
        }
    }
}