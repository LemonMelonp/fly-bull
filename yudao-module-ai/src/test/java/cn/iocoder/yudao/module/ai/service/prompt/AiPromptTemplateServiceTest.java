package cn.iocoder.yudao.module.ai.service.prompt;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.*;
import cn.iocoder.yudao.module.ai.dal.dataobject.prompt.AiPromptTemplateDO;
import cn.iocoder.yudao.module.ai.dal.mysql.prompt.AiPromptTemplateMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 纯 Mock 测试，不连接数据库、模型、缓存。 */
class AiPromptTemplateServiceTest {
    private AiPromptTemplateService service;
    private AiPromptTemplateMapper mapper;
    private SecurityFrameworkService security;
    @BeforeEach void setup() {
        service = new AiPromptTemplateService();
        mapper = mock(AiPromptTemplateMapper.class);
        security = mock(SecurityFrameworkService.class);
        ReflectionTestUtils.setField(service, "mapper", mapper);
        ReflectionTestUtils.setField(service, "security", security);
        LoginUser user = new LoginUser(); user.setId(10L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null));
        TenantContextHolder.setTenantId(1L);
        when(mapper.selectById(7L)).thenReturn(row());
    }
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); TenantContextHolder.clear(); }
    @Test void createOwnPrivateInitializesOwnerTenantAndVersion() {
        var req = request(); req.setId(999L); req.setVersion(99);
        service.create(req);
        var capture = ArgumentCaptor.forClass(AiPromptTemplateDO.class);
        verify(mapper).insert(capture.capture());
        var value = capture.getValue();
        assertNull(value.getId()); assertEquals(10L, value.getOwnerId());
        assertEquals(1L, value.getTenantId()); assertEquals(1, value.getVersion());
        assertEquals("测试", value.getName()); assertEquals("", value.getScene());
    }
    @Test void anonymousCannotCreate() {
        SecurityContextHolder.clearContext();
        assertEquals(401, assertThrows(ServiceException.class, () -> service.create(request())).getCode());
        verify(mapper, never()).insert(any(AiPromptTemplateDO.class));
    }
    @Test void normalUserCannotCreateShared() {
        var req = request(); req.setVisibility("SHARED");
        assertEquals(403, assertThrows(ServiceException.class, () -> service.create(req)).getCode());
        verify(mapper, never()).insert(any(AiPromptTemplateDO.class));
    }
    @Test void crossTenantAndOtherPrivateNeverReadableEvenForManager() {
        when(security.hasPermission(anyString())).thenReturn(true);
        var value = row(); value.setTenantId(2L); when(mapper.selectById(7L)).thenReturn(value);
        assertEquals(404, assertThrows(ServiceException.class, () -> service.use(7L, 1, "IMAGE")).getCode());
        value.setTenantId(1L); value.setOwnerId(20L);
        assertEquals(404, assertThrows(ServiceException.class, () -> service.delete(7L)).getCode());
        verify(mapper, never()).recordUsage(anyLong(), anyLong(), anyLong());
    }
    @Test void sharedCanBeUsedButNotEditedWithoutPermission() {
        var value = row(); value.setOwnerId(20L); value.setVisibility("SHARED");
        when(mapper.selectById(7L)).thenReturn(value);
        assertSame(value, service.use(7L, 1, "IMAGE"));
        verify(mapper).recordUsage(1L, 10L, 7L);
        assertEquals(403, assertThrows(ServiceException.class, () -> service.delete(7L)).getCode());
    }
    @Test void disabledAndStaleOrWrongTypeNeverRecordUsage() {
        var value = row(); when(mapper.selectById(7L)).thenReturn(value);
        assertEquals(409, assertThrows(ServiceException.class, () -> service.use(7L, 2, "IMAGE")).getCode());
        assertEquals(409, assertThrows(ServiceException.class, () -> service.use(7L, 1, "VIDEO")).getCode());
        value.setStatus(1);
        assertEquals(409, assertThrows(ServiceException.class, () -> service.use(7L, 1, "IMAGE")).getCode());
        assertThrows(ServiceException.class, () -> service.favorite(7L, true));
        verify(mapper, never()).recordUsage(anyLong(), anyLong(), anyLong());
        verify(mapper, never()).saveFavorite(anyLong(), anyLong(), anyLong(), anyBoolean());
    }
    @Test void favoriteUsesCurrentUserAndTenant() {
        service.favorite(7L, true); verify(mapper).saveFavorite(1L, 10L, 7L, true);
    }
    @Test void managementQueryRequiresPermission() {
        var req = new AiPromptTemplatePageReqVO(); req.setManagement(true);
        assertEquals(403, assertThrows(ServiceException.class, () -> service.page(req)).getCode());
    }
    @Test void staleUpdateRejectedBeforeWriting() {
        var req = request(); req.setVersion(2);
        assertEquals(409, assertThrows(ServiceException.class, () -> service.update(req)).getCode());
        verify(mapper, never()).update(any(AiPromptTemplateDO.class), any(Wrapper.class));
    }
    @Test void sharedManagerCanDeleteAndZeroAffectedIsConflict() {
        var value = row(); value.setVisibility("SHARED"); value.setOwnerId(20L);
        when(mapper.selectById(7L)).thenReturn(value);
        when(security.hasPermission("ai:prompt-template:manage")).thenReturn(true);
        when(mapper.delete(any(Wrapper.class))).thenReturn(1);
        service.delete(7L);
        when(mapper.delete(any(Wrapper.class))).thenReturn(0);
        assertEquals(409, assertThrows(ServiceException.class, () -> service.delete(7L)).getCode());
    }
    private AiPromptTemplateDO row() {
        var row = new AiPromptTemplateDO(); row.setId(7L); row.setTenantId(1L); row.setOwnerId(10L);
        row.setVisibility("PRIVATE"); row.setStatus(0); row.setVersion(1); row.setType("IMAGE"); row.setContent("内容");
        return row;
    }
    private AiPromptTemplateSaveReqVO request() {
        var req = new AiPromptTemplateSaveReqVO(); req.setId(7L); req.setVersion(1);
        req.setName(" 测试 "); req.setType("IMAGE"); req.setContent("内容"); req.setVisibility("PRIVATE"); req.setStatus(0);
        return req;
    }
}
