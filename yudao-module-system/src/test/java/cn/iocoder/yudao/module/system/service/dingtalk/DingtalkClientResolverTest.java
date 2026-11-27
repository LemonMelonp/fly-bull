package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkMessageTestReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkReqVO;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DingtalkClientResolverTest {
    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
    }

    @Test
    void configurationBindingPreservesTenantClientKey() {
        DingtalkProperties p = new Binder(new MapConfigurationPropertySource(Map.of(
                "yudao.dingtalk.clients.[1:7].app-key", "测试应用",
                "yudao.dingtalk.clients.[1:7].app-secret", "测试密钥",
                "yudao.dingtalk.clients.[1:7].agent-id", "123",
                "yudao.dingtalk.default-clients.1", "7",
                "yudao.dingtalk.client-corp-ids.[1:7]", "ding-test")))
                .bind("yudao.dingtalk", Bindable.of(DingtalkProperties.class)).get();
        TenantContextHolder.setTenantId(1L);
        assertEquals(7L, DingtalkClientResolver.defaultClient(p, null));
        assertEquals("ding-test", DingtalkClientResolver.corp(p, 7L, null));
        assertEquals("测试密钥", p.getClients().get("1:7").getAppSecret());
        assertFalse(p.toString().contains("测试密钥"));
        TenantContextHolder.setTenantId(2L);
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> DingtalkClientResolver.defaultClient(p, null));
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> DingtalkClientResolver.corp(p, 7L, null));
        TenantContextHolder.setTenantId(1L);
        TenantContextHolder.setIgnore(true);
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> DingtalkClientResolver.defaultClient(p, null));
    }

    @Test
    void realValidatorAllowsOmittedApplicationParameters() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            DingtalkReqVO.Sync sync = new DingtalkReqVO.Sync();
            sync.setRootDeptId(100L);
            assertTrue(validator.validate(sync).isEmpty());
            DingtalkReqVO.BindDept dept = new DingtalkReqVO.BindDept();
            dept.setLocalDeptId(100L);
            dept.setDingtalkDeptId(1L);
            assertTrue(validator.validate(dept).isEmpty());
            DingtalkReqVO.BindUser user = new DingtalkReqVO.BindUser();
            user.setLocalUserId(10L);
            user.setDingtalkUserId("employee");
            assertTrue(validator.validate(user).isEmpty());
            DingtalkMessageTestReqVO message = new DingtalkMessageTestReqVO();
            message.setUserId(10L);
            message.setTitle("通知");
            message.setContent("正文");
            assertTrue(validator.validate(message).isEmpty());
        }
    }
}