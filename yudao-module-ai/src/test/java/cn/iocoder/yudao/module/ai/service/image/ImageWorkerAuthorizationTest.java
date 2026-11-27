package cn.iocoder.yudao.module.ai.service.image;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.ai.service.image.worker.*;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.*;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ImageWorkerAuthorizationTest {
    ImageWorkerAuthorizationMapper mapper;
    SecurityFrameworkService security;
    ImageWorkerAuthorizationService authorization;
    ImageWorkerProperties properties;
    ImageWorkerGate gate;
    String token = "offline-test-token-".repeat(3);
    @BeforeEach void setup() {
        mapper = mock(ImageWorkerAuthorizationMapper.class); security = mock(SecurityFrameworkService.class);
        authorization = new ImageWorkerAuthorizationService(mapper, security, new ImageWorkerAuthorizationReader(mapper));
        properties = new ImageWorkerProperties(); properties.setEnabled(true); properties.setChannel("WORKER");
        properties.setAuthorizationSource("DATABASE");
        gate = new ImageWorkerGate(properties, (ImageWorkerConnections) null, authorization);
        when(mapper.credential("worker")).thenReturn(new Credential("worker", true, DigestUtil.sha256Hex(token)));
        when(mapper.identities()).thenReturn(List.of(new IdentityView("worker", true, true)));
        when(mapper.grants("worker")).thenReturn(List.of(new Grant(1L, 63L), new Grant(2L, 64L)));
        when(mapper.authorized("worker", 1L, 63L)).thenReturn(1);
        when(mapper.authorized("worker", 2L, 64L)).thenReturn(1);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }
    void manage() {
        TenantContextHolder.setTenantId(1L);
        when(security.hasPermission("ai:image-worker:manage")).thenReturn(true);
        when(mapper.systemTenant(1L)).thenReturn(1);
        when(mapper.tenants()).thenReturn(List.of(new TenantOption(1L, "系统"), new TenantOption(2L, "业务")));
        when(mapper.models()).thenReturn(List.of(new ModelOption(63L, "绘图", "test", "Gemini")));
    }
    @Test void defaultsAndInvalidSourceFailClosed() {
        assertEquals("CONFIG", new ImageWorkerProperties().getAuthorizationSource());
        properties.setAuthorizationSource("invalid");
        assertThrows(IllegalStateException.class, () -> gate.authenticate("worker", token));
    }
    @Test void databaseAuthenticationNeverFallsBackAndDisabledIdentityRejected() {
        assertNotNull(gate.authenticate("worker", token));
        properties.getIdentities().put("worker", new ImageWorkerProperties.Identity());
        when(mapper.credential("worker")).thenReturn(null);
        assertThrows(Exception.class, () -> gate.authenticate("worker", token));
        assertThrows(Exception.class, () -> gate.ready("worker", Set.of()));
        when(mapper.credential("worker")).thenReturn(new Credential("worker", false, DigestUtil.sha256Hex(token)));
        assertThrows(Exception.class, () -> gate.authenticate("worker", token));
    }
    @Test void exactPairsNoCartesianProductAndRevocationImmediate() {
        assertTrue(gate.authorized("worker", 1L, 63L));
        assertTrue(gate.authorized("worker", 2L, 64L));
        assertFalse(gate.authorized("worker", 1L, 64L));
        assertFalse(gate.authorized("worker", 2L, 63L));
        gate.ready("worker", Set.of("ref"));
        assertTrue(gate.supports("worker", 1L, 63L, "ref"));
        when(mapper.authorized("worker", 1L, 63L)).thenReturn(0);
        assertFalse(gate.supports("worker", 1L, 63L, "ref"));
        assertTrue(gate.monitors(1L).isEmpty());
    }
    @Test void monitorsOnlyExposeCurrentTenantModels() {
        assertEquals(Set.of(63L), gate.monitors(1L).get(0).authorizedModelIds());
        assertEquals(Set.of(64L), gate.monitors(2L).get(0).authorizedModelIds());
        assertTrue(gate.monitors(3L).isEmpty());
    }
    @Test void everyManagementServiceMethodChecksBothPermissionAndSystemTenant() {
        assertThrows(AccessDeniedException.class, () -> authorization.list());
        manage(); when(mapper.systemTenant(1L)).thenReturn(0);
        assertThrows(AccessDeniedException.class, () -> authorization.list());
        assertThrows(AccessDeniedException.class, () -> authorization.options());
        assertThrows(AccessDeniedException.class, () -> authorization.save(null));
        when(mapper.systemTenant(1L)).thenReturn(1);
        when(security.hasPermission("ai:image-worker:manage")).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> authorization.list());
    }
    @Test void createNeedsTokenEditOmissionPreservesAndRotationHashes() {
        manage();
        assertThrows(IllegalArgumentException.class, () -> authorization.save(new Save("new", true, List.of(), null)));
        assertTrue(authorization.save(new Save("new", true, List.of(new Grant(1L, 63L)), token)));
        verify(mapper).save("new", true, DigestUtil.sha256Hex(token));
        assertTrue(authorization.save(new Save("worker", false, List.of(), null)));
        verify(mapper).setEnabled("worker", false);
        assertTrue(authorization.save(new Save("worker", true, List.of(), token)));
        verify(mapper).save("worker", true, DigestUtil.sha256Hex(token));
        assertThrows(IllegalArgumentException.class, () -> authorization.save(new Save("worker", true, List.of(), "")));
    }
    @Test void invalidGrantsRejectedAndResponsesNeverContainCredential() {
        manage();
        assertThrows(IllegalArgumentException.class, () -> authorization.save(new Save("worker", true,
                List.of(new Grant(1L, 63L), new Grant(1L, 63L)), null)));
        assertThrows(IllegalArgumentException.class, () -> authorization.save(new Save("worker", true,
                List.of(new Grant(9L, 63L)), null)));
        String json = cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(authorization.list());
        assertFalse(json.contains(token)); assertFalse(json.contains("tokenHash")); assertFalse(json.contains(DigestUtil.sha256Hex(token)));
        assertFalse(new Save("worker", true, List.of(), token).toString().contains(token));
        assertEquals(2, authorization.options().tenants().size());
        verify(mapper, never()).save(anyString(), anyBoolean(), any());
    }
    @Test void candidateSqlBindsExactWorkerTenantModelBeforeLimitForBothConnectionModes() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        var builder = new org.apache.ibatis.builder.annotation.MapperAnnotationBuilder(config, ImageWorkerMapper.class);
        builder.parse();
        for (boolean database : List.of(true, false)) {
            String sql = config.getMappedStatement(ImageWorkerMapper.class.getName() + ".authorizedCandidates")
                .getBoundSql(Map.of("worker", "worker", "database", database, "references", Set.of("ref"))).getSql();
            assertTrue(sql.indexOf("EXISTS") < sql.indexOf("LIMIT 100"));
            assertTrue(sql.contains("g.tenant_id=i.tenant_id AND g.model_id=t.model_id"));
            assertTrue(sql.contains("w.enabled=1")); assertFalse(sql.contains("tenant_id IN"));
        }
    }

    @Test void readerProxyUsesIndependentReadCommittedTransactionsForEveryCheck() {
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> new org.springframework.transaction.support.SimpleTransactionStatus());
        var factory = new org.springframework.aop.framework.ProxyFactory(new ImageWorkerAuthorizationReader(mapper));
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        var reader = (ImageWorkerAuthorizationReader) factory.getProxy();
        var service = new ImageWorkerAuthorizationService(mapper, security, reader);
        var outer = new org.springframework.transaction.support.TransactionTemplate(manager);
        outer.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        when(mapper.authorized("worker", 1L, 63L)).thenReturn(1, 0);
        outer.executeWithoutResult(status -> {
            assertTrue(service.authorized("worker", 1L, 63L));
            assertFalse(service.authorized("worker", 1L, 63L));
            assertNotNull(service.credential("worker"));
            assertEquals(1, service.registry().size());
        });
        var definitions = org.mockito.ArgumentCaptor.forClass(org.springframework.transaction.TransactionDefinition.class);
        verify(manager, times(5)).getTransaction(definitions.capture());
        assertEquals(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ,
                definitions.getAllValues().get(0).getIsolationLevel());
        for (var definition : definitions.getAllValues().subList(1, 5)) {
            assertEquals(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW,
                    definition.getPropagationBehavior());
            assertEquals(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED,
                    definition.getIsolationLevel());
            assertTrue(definition.isReadOnly());
        }
        verify(mapper, times(2)).authorized("worker", 1L, 63L);
    }

    @Test void repeatedIdentityChecksObserveRotationDisableAndRemovalWithoutCaching() {
        when(mapper.credential("worker")).thenReturn(new Credential("worker", true, DigestUtil.sha256Hex(token)),
                new Credential("worker", true, DigestUtil.sha256Hex("rotated-offline-token".repeat(3))),
                new Credential("worker", false, DigestUtil.sha256Hex(token)), null);
        assertNotNull(gate.authenticate("worker", token));
        assertThrows(Exception.class, () -> gate.authenticate("worker", token));
        assertThrows(Exception.class, () -> gate.ready("worker", Set.of()));
        assertThrows(Exception.class, () -> gate.authenticate("worker", token));
        verify(mapper, times(4)).credential("worker");
    }

    @Test void securityReadsDisableBothMyBatisCaches() throws Exception {
        for (String method : List.of("credential", "authorized", "identities", "grants")) {
            var declaration = Arrays.stream(ImageWorkerAuthorizationMapper.class.getMethods())
                    .filter(m -> m.getName().equals(method)).findFirst().orElseThrow();
            var options = declaration.getAnnotation(org.apache.ibatis.annotations.Options.class);
            assertFalse(options.useCache());
            assertEquals(org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE, options.flushCache());
        }
    }

    @Test void localConfigurationDisablesSlowSqlAndAllSensitiveMapperNamespaces() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (root != null && !java.nio.file.Files.isDirectory(root.resolve("yudao-server"))) root = root.getParent();
        assertNotNull(root, "应能定位后端仓库");
        String config = java.nio.file.Files.readString(root.resolve("yudao-server/src/main/resources/application-local.yaml"));
        assertTrue(config.matches("(?s).*\\blog-slow-sql: false\\s*#.*"));
        assertFalse(config.matches("(?s).*\\blog-slow-sql: true\\b.*"));
        for (String mapperName : List.of("ImageWorkerAuthorizationMapper", "ImageWorkerMapper",
                "AiImageGenerationItemMapper", "AiImageGenerationTaskMapper")) {
            assertTrue(config.contains("cn.iocoder.yudao.module.ai.dal.mysql.image." + mapperName + ": 'OFF'"));
        }
    }
}