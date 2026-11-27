package cn.iocoder.yudao.module.ai.service.model;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai.controller.admin.model.AiApiKeyController;
import cn.iocoder.yudao.module.ai.controller.admin.model.vo.apikey.*;
import cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO;
import cn.iocoder.yudao.module.ai.dal.mysql.model.AiApiKeyMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 只使用伪造凭证和 Mock，不连接数据库、缓存或模型供应商。 */
class AiApiKeySecurityTest {
    private AiApiKeyMapper mapper;
    private AiApiKeyServiceImpl service;
    private AiApiKeyController controller;

    @BeforeEach
    void setUp() {
        mapper = mock(AiApiKeyMapper.class);
        service = new AiApiKeyServiceImpl();
        ReflectionTestUtils.setField(service, "apiKeyMapper", mapper);
        controller = new AiApiKeyController();
        ReflectionTestUtils.setField(controller, "apiKeyService", service);
    }

    @Test
    void getAndPageNeverSerializeCredentialAndUseConstantMask() throws Exception {
        AiApiKeyDO first = key("synthetic-only-long-credential");
        AiApiKeyDO second = key("x");
        when(mapper.selectById(7L)).thenReturn(first);
        AiApiKeyPageReqVO request = new AiApiKeyPageReqVO();
        when(mapper.selectPage(request)).thenReturn(new PageResult<>(List.of(first, second, key("  ")), 3L));
        ObjectMapper json = new ObjectMapper();
        String detail = json.writeValueAsString(controller.getApiKey(7L).getData());
        assertFalse(detail.contains("synthetic-only"));
        assertFalse(json.readTree(detail).has("apiKey"));
        assertTrue(json.readTree(detail).get("hasCredential").asBoolean());
        assertEquals("********", json.readTree(detail).get("mask").asText());
        var page = controller.getApiKeyPage(request).getData();
        assertEquals(3L, page.getTotal());
        assertEquals(page.getList().get(0).getMask(), page.getList().get(1).getMask());
        assertFalse(page.getList().get(2).getHasCredential());
        assertEquals("", page.getList().get(2).getMask());
        String serialized = json.writeValueAsString(page);
        assertFalse(serialized.contains("synthetic-only"));
        assertFalse(serialized.contains("\"apiKey\""));
        assertNull(controller.getApiKey(999L).getData());
    }

    @Test
    void simpleListOnlyExposesIdAndName() throws Exception {
        when(mapper.selectList()).thenReturn(List.of(key("synthetic-only-secret")));
        var result = new ObjectMapper().valueToTree(controller.getApiKeySimpleList().getData()).get(0);
        assertEquals(7L, result.get("id").asLong());
        assertEquals("测试", result.get("name").asText());
        assertFalse(result.toString().contains("synthetic-only-secret"));
        assertFalse(result.has("apiKey"));
    }

    @Test
    void createRequiresCredentialEvenWhenIdIsProvided() {
        for (String value : new String[]{null, "", "  ", "********", " •••• "}) {
            AiApiKeySaveReqVO request = request(value);
            assertThrows(ServiceException.class, () -> service.createApiKey(request));
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void createAndRotateStoreExactInputWithoutChangingStorageFormat() {
        AiApiKeySaveReqVO request = request("synthetic-only-new");
        service.createApiKey(request);
        ArgumentCaptor<AiApiKeyDO> inserted = ArgumentCaptor.forClass(AiApiKeyDO.class);
        verify(mapper).insert(inserted.capture());
        assertEquals(request.getApiKey(), inserted.getValue().getApiKey());
        when(mapper.selectById(7L)).thenReturn(key("synthetic-only-old"));
        service.updateApiKey(request);
        ArgumentCaptor<AiApiKeyDO> updated = ArgumentCaptor.forClass(AiApiKeyDO.class);
        verify(mapper).updateById(updated.capture());
        assertEquals("synthetic-only-new", updated.getValue().getApiKey());
    }

    @Test
    void blankUpdatePreservesExistingCredentialAndStillUpdatesMetadata() {
        when(mapper.selectById(7L)).thenReturn(key("synthetic-only-old"));
        for (String value : new String[]{null, "", " \t "}) {
            service.updateApiKey(request(value));
        }
        ArgumentCaptor<AiApiKeyDO> updated = ArgumentCaptor.forClass(AiApiKeyDO.class);
        verify(mapper, times(3)).updateById(updated.capture());
        for (AiApiKeyDO value : updated.getAllValues()) {
            assertEquals("synthetic-only-old", value.getApiKey());
            assertEquals("修改名称", value.getName());
            assertEquals(1, value.getStatus());
        }
    }

    @Test
    void maskUpdateAndMissingRecordNeverWrite() {
        when(mapper.selectById(7L)).thenReturn(key("synthetic-only-old"));
        assertThrows(ServiceException.class, () -> service.updateApiKey(request("********")));
        AiApiKeySaveReqVO missing = request(null);
        missing.setId(99L);
        assertThrows(ServiceException.class, () -> service.updateApiKey(missing));
        verify(mapper, never()).updateById(any(AiApiKeyDO.class));
    }

    @Test
    void internalGetAndValidateStillReturnCredentialAndEnforceStatus() {
        AiApiKeyDO value = key("synthetic-only-internal");
        when(mapper.selectById(7L)).thenReturn(value);
        assertEquals("synthetic-only-internal", service.getApiKey(7L).getApiKey());
        assertEquals("synthetic-only-internal", service.validateApiKey(7L).getApiKey());
        value.setStatus(1);
        assertThrows(ServiceException.class, () -> service.validateApiKey(7L));
    }

    @Test
    void sensitiveMutationsDisableRequestAndResponseLoggingAndToString() throws Exception {
        for (String method : List.of("createApiKey", "updateApiKey")) {
            ApiAccessLog annotation = AiApiKeyController.class.getMethod(method, AiApiKeySaveReqVO.class)
                    .getAnnotation(ApiAccessLog.class);
            assertNotNull(annotation);
            assertFalse(annotation.requestEnable());
            assertFalse(annotation.responseEnable());
            assertTrue(List.of(annotation.sanitizeKeys()).contains("apiKey"));
        }
        assertFalse(request("synthetic-only-secret").toString().contains("synthetic-only-secret"));
    }

    private static AiApiKeyDO key(String credential) {
        return AiApiKeyDO.builder().id(7L).name("测试").apiKey(credential)
                .platform("OpenAI").status(0).build();
    }

    private static AiApiKeySaveReqVO request(String credential) {
        AiApiKeySaveReqVO request = new AiApiKeySaveReqVO();
        request.setId(7L);
        request.setName("修改名称");
        request.setPlatform("OpenAI");
        request.setStatus(1);
        request.setApiKey(credential);
        return request;
    }
}