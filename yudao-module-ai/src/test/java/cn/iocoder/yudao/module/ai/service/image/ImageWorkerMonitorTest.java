package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.image.ImageWorkerController;
import cn.iocoder.yudao.module.ai.controller.admin.image.ImageWorkerMonitorController;
import cn.iocoder.yudao.module.ai.service.image.worker.*;
import org.junit.jupiter.api.*;
import org.springframework.security.access.prepost.PreAuthorize;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImageWorkerMonitorTest {
    private ImageWorkerProperties properties;
    private ImageWorkerGate gate;
    private Clock clock;
    private ImageWorkerProperties.Route route;

    @BeforeEach void setup() {
        properties = new ImageWorkerProperties();
        properties.setEnabled(true);
        properties.setChannel("WORKER");
        properties.getTenants().add(7L);
        var identity = new ImageWorkerProperties.Identity();
        identity.setTokenSha256("secret-token-hash");
        identity.setTenants(Set.of(7L, 8L));
        identity.setModels(Set.of(9L));
        properties.getIdentities().put("worker", identity);
        clock = mock(Clock.class);
        when(clock.millis()).thenReturn(100000L);
        gate = new ImageWorkerGate(properties, clock);
        route = new ImageWorkerProperties.Route();
        route.setModel("gemini-test"); route.setCredentialRef("ref");
        properties.getRoutes().put(9L, route);
    }

    @AfterEach void clear() { TenantContextHolder.clear(); }

    private ImageWorkerGate.Metadata metadata(String error) {
        return new ImageWorkerGate.Metadata("1.2.3", "boot-1", 4, 2, Set.of("other"),
                Set.of("other-protocol"), Set.of(2), Set.of("endpoint-1"), error);
    }

    @Test void legacyJsonAndRouteRemainCompatible() {
        var body = JsonUtils.parseObject("{\"credentialRefs\":[\"ref\"]}", ImageWorkerController.Capabilities.class);
        assertNull(body.metadata());
        gate.ready("worker", body.credentialRefs());
        var oldRoute = JsonUtils.parseObject("{\"model\":\"gemini-test\",\"credentialRef\":\"ref\"}", ImageWorkerProperties.Route.class);
        assertTrue(gate.supports("worker", 7L, 9L, oldRoute));
        assertNull(gate.monitor(7L, "worker").metadata());
    }

    @Test void offlineBoundaryAndNeverRegisteredAreVisibleWithoutSleeping() {
        assertEquals("OFFLINE", gate.monitor(7L, "worker").status());
        assertNull(gate.monitor(7L, "worker").lastSeen());
        gate.ready("worker", Set.of("ref"));
        when(clock.millis()).thenReturn(159999L);
        assertEquals("ONLINE", gate.monitor(7L, "worker").status());
        when(clock.millis()).thenReturn(160000L);
        assertEquals("OFFLINE", gate.monitor(7L, "worker").status());
        assertEquals(Instant.ofEpochMilli(100000), gate.monitor(7L, "worker").lastSeen());
        assertFalse(gate.supports("worker", 7L, 9L, route));
    }

    @Test void metadataIsImmutableAndErrorsAreCategorizedNotEchoed() {
        gate.ready("worker", Set.of("ref"), metadata("Authorization: Bearer secret-key; leaseToken=secret-lease"));
        var result = gate.monitor(7L, "worker");
        assertEquals(2, result.metadata().executingCount());
        assertEquals("OTHER", result.metadata().errorCode());
        assertThrows(UnsupportedOperationException.class, () -> result.metadata().providers().add("evil"));
        String json = JsonUtils.toJsonString(result);
        for (String secret : List.of("tokenSha256", "tokenHash", "leaseToken", "secret-key", "secret-lease", "secret-token-hash"))
            assertFalse(json.contains(secret), secret);
        assertFalse(json.contains("\"tenants\""));
    }

    @Test void tenantIsolationAndRevocationAreImmediate() {
        gate.ready("worker", Set.of("ref"));
        assertTrue(gate.monitors(99L).isEmpty());
        assertThrows(Exception.class, () -> gate.monitor(99L, "worker"));
        properties.getTenants().clear();
        assertFalse(gate.monitor(7L, "worker").tenantAuthorized());
        assertFalse(gate.supports("worker", 7L, 9L, route));
        properties.getIdentities().clear();
        assertTrue(gate.monitors(7L).isEmpty());
    }

    @Test void extendedRoutesRequireEveryCapabilityAndLegacyCannotInheritThem() {
        route.setProvider("other"); route.setProtocol("other-protocol");
        route.setSchemaVersion(2); route.setEndpointRef("endpoint-1");
        gate.ready("worker", Set.of("ref"));
        assertFalse(gate.supports("worker", 7L, 9L, route));
        gate.ready("worker", Set.of("ref"), metadata(null));
        assertTrue(gate.supports("worker", 7L, 9L, route));
        assertFalse(gate.supports("worker", 7L, 99L, route));
        route.setEndpointRef("https://private/secret");
        assertFalse(gate.supports("worker", 7L, 9L, route));
        route.setEndpointRef("endpoint-1");
        route.setSchemaVersion(3);
        assertFalse(gate.supports("worker", 7L, 9L, route));
        route.setSchemaVersion(2);
        gate.ready("worker", Set.of("ref"));
        assertFalse(gate.supports("worker", 7L, 9L, route));
    }

    @Test void routingFailsClosedBeforeSubmission() {
        TenantContextHolder.setTenantId(7L);
        gate.ready("worker", Set.of("ref"));
        assertNotNull(gate.route(9L, "request-key"));
        route.setProvider("other");
        assertThrows(IllegalStateException.class, () -> gate.route(9L, "request-key"));
    }

    @Test void malformedMetadataDoesNotRefreshRegistration() {
        var bad = new ImageWorkerGate.Metadata("bad\nversion", null, -1, null, null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> gate.ready("worker", Set.of("ref"), bad));
        assertNull(gate.monitor(7L, "worker").lastSeen());
    }

    @Test void bothMonitorEndpointsRequireQueryPermissionAndTenantContext() throws Exception {
        for (var method : ImageWorkerMonitorController.class.getDeclaredMethods()) {
            assertEquals("@ss.hasPermission('ai:image-worker:query')", method.getAnnotation(PreAuthorize.class).value());
        }
        var controller = new ImageWorkerMonitorController(gate);
        assertThrows(Exception.class, controller::list);
        TenantContextHolder.setTenantId(99L);
        assertTrue(controller.list().getData().isEmpty());
        assertThrows(Exception.class, () -> controller.get("worker"));
    }
}