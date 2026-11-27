package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ClothingTaskQueryPermissionTest {
    @Test
    void onlyExactStagePermissionGrantsListAccess() {
        var service = mock(PermissionService.class);
        var permission = new ClothingTaskQueryPermission();
        ReflectionTestUtils.setField(permission, "permissionService", service);
        try (var security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            when(service.hasAnyPermissions(7L, "clothing:retouch:query")).thenReturn(true);
            assertTrue(permission.hasNodeQuery("retouch"));
            assertFalse(permission.hasNodeQuery("styling_output"));
            assertFalse(permission.hasNodeQuery("clothing:retouch:query"));
            assertFalse(permission.hasNodeQuery("retouch' OR 1=1"));
            verify(service, never()).hasAnyPermissions(7L, "clothing:task:query");
        }
    }

    @Test
    void nodeOnlyRoleCanEnterSharedDetailPermissionGate() {
        var service = mock(PermissionService.class);
        var permission = new ClothingTaskQueryPermission();
        ReflectionTestUtils.setField(permission, "permissionService", service);
        try (var security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            when(service.hasAnyPermissions(eq(7L), any(String[].class))).thenAnswer(call ->
                    Arrays.asList((String[]) call.getRawArguments()[1]).contains("clothing:page-listing:query"));
            assertTrue(permission.hasAnyQuery());
        }
    }

    @Test
    void anonymousCannotUseQueryGate() {
        var service = mock(PermissionService.class);
        var permission = new ClothingTaskQueryPermission();
        ReflectionTestUtils.setField(permission, "permissionService", service);
        try (var security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);
            assertFalse(permission.hasAnyQuery());
            assertFalse(permission.hasNodeQuery("retouch"));
            verifyNoInteractions(service);
        }
    }
}
