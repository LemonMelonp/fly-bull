package cn.iocoder.yudao.module.clothing.service.resource;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.clothing.controller.admin.resource.*;
import cn.iocoder.yudao.module.clothing.dal.dataobject.resource.ClothingResourceCategoryDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.resource.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingResourceCategoryServiceTest {
    private ClothingResourceCategoryMapper mapper;
    private ClothingResourceImageMapper images;
    private ClothingResourceCategoryService service;
    @BeforeEach void setup() {
        TenantContextHolder.setTenantId(10L);
        mapper = mock(ClothingResourceCategoryMapper.class);
        images = mock(ClothingResourceImageMapper.class);
        service = new ClothingResourceCategoryService(mapper, images);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    private ClothingResourceCategoryDO row() {
        var row = new ClothingResourceCategoryDO();
        row.setId(1L); row.setTenantId(10L); row.setLibrary("material"); row.setStatus(0);
        when(mapper.selectById(1L)).thenReturn(row); return row;
    }
    @Test void rejectsCrossTenantAndWrongLibrary() {
        var row = row();
        assertThrows(IllegalArgumentException.class, () -> service.validateAssignment("model", 1L, null));
        row.setTenantId(20L);
        assertThrows(IllegalArgumentException.class, () -> service.get(1L));
        assertThrows(IllegalArgumentException.class, () -> service.delete(1L));
        assertThrows(IllegalArgumentException.class, () -> service.validateAssignment("material", 1L, null));
        verify(mapper, never()).deleteById(anyLong());
    }
    @Test void disabledCategoryCanOnlyBePreserved() {
        row().setStatus(1);
        assertThrows(IllegalArgumentException.class, () -> service.validateAssignment("material", 1L, null));
        assertDoesNotThrow(() -> service.validateAssignment("material", 1L, 1L));
        assertDoesNotThrow(() -> service.validateAssignment("material", 0L, 1L));
        assertThrows(IllegalArgumentException.class, () -> service.validateAssignment("material", -1L, null));
    }
    @Test void referencedCategoryCannotBeDeleted() {
        row(); when(images.references(10L, 1L)).thenReturn(1L);
        assertThrows(IllegalArgumentException.class, () -> service.delete(1L));
        verify(mapper, never()).deleteById(anyLong());
        when(images.references(10L, 1L)).thenReturn(0L);
        service.delete(1L); verify(mapper).deleteById(1L);
    }
    @Test void createSanitizesClientIdAndSetsTenantDefaults() {
        var req = new ResourceCategoryVO(); req.setId(999L); req.setName(" 分类 "); req.setLibrary("scene");
        doAnswer(call -> {
            ClothingResourceCategoryDO row = call.getArgument(0);
            assertNull(row.getId()); assertEquals(10L,row.getTenantId()); assertEquals("分类",row.getName());
            assertEquals(0,row.getStatus()); assertEquals(0,row.getSort()); row.setId(7L); return 1;
        }).when(mapper).insert(any(ClothingResourceCategoryDO.class));
        assertEquals(7L,service.create(req));
        req.setLibrary("reference"); assertThrows(IllegalArgumentException.class, () -> service.create(req));
    }
    @Test void categoryLibraryCannotBeChanged() {
        row(); var req = new ResourceCategoryVO(); req.setId(1L); req.setName("名称"); req.setLibrary("model");
        assertThrows(IllegalArgumentException.class, () -> service.update(req));
        verify(mapper,never()).updateById(any(ClothingResourceCategoryDO.class));
    }
    @Test void pageUsesTenantAndGlobalOffset() {
        var req = new ResourceImagePageReqVO(); req.setPageNo(3); req.setPageSize(20);
        when(images.count(10L,req)).thenReturn(50L);
        when(images.page(10L,req,40L)).thenReturn(java.util.List.of());
        assertEquals(50L,service.page(req).getTotal()); verify(images).page(10L,req,40L);
        req.setLibrary("asset"); assertThrows(IllegalArgumentException.class, () -> service.page(req));
        req.setLibrary(null); req.setPageSize(-1); assertThrows(IllegalArgumentException.class, () -> service.page(req));
    }
    @Test void sqlIsBoundAndTenantScopedForEveryBranch() {
        String sql = ClothingResourceImageMapper.Sql.page();
        assertEquals(4,sql.split("tenant_id=#\\{tenantId}",-1).length-1);
        assertEquals(4,sql.split("deleted=0",-1).length-1);
        assertTrue(sql.contains("UNION ALL")); assertTrue(sql.contains("#{req.categoryId}"));
        assertTrue(sql.contains("#{req.name}")); assertTrue(sql.contains("category_id IS NULL"));
        assertTrue(sql.contains("type LIKE 'image/%'")); assertFalse(sql.contains("${"));
        assertFalse(sql.contains("clothing_reference")); assertFalse(sql.contains("gallery_purpose='REFERENCE'"));
        // 用MyBatis实际解析动态SQL，防止OGNL或脚本格式错误。
        var configuration = new org.apache.ibatis.session.Configuration();
        var source = new org.apache.ibatis.scripting.xmltags.XMLLanguageDriver().createSqlSource(configuration,sql,java.util.Map.class);
        var req = new ResourceImagePageReqVO(); req.setCategoryId(0L);
        String bound = source.getBoundSql(java.util.Map.of("tenantId",10L,"req",req,"offset",0L)).getSql();
        assertTrue(bound.contains("category_id IS NULL"));
    }
}