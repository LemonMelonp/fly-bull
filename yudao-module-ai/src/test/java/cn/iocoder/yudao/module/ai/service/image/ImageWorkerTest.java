package cn.iocoder.yudao.module.ai.service.image;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.service.image.worker.*;
import cn.iocoder.yudao.module.ai.controller.admin.image.ImageWorkerController;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.video.AiVideoMapper;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.infra.api.file.dto.FileInfoRespDTO;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.*;
import org.springframework.transaction.TransactionDefinition;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ImageWorkerTest {
    private ImageWorkerProperties properties;
    private ImageWorkerGate gate;
    private cn.iocoder.yudao.module.ai.dal.mysql.model.AiChatMapper models;
    private cn.iocoder.yudao.module.ai.dal.mysql.model.AiApiKeyMapper keys;
    private cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO model;
    private cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO apiKey;
    private ImageWorkerMapper mapper;
    private AiImageGenerationTaskMapper tasks;
    private AiImageGenerationItemMapper items;
    private AiImageGenerationAssetMapper assets;
    private AiBillingService billing;
    private FileApi files;
    private ImageWorkerService service;
    private AiImageGenerationItemDO item;
    private AiImageGenerationTaskDO task;
    private final ImageWorkerService.Event event = new ImageWorkerService.Event(1, 1, "lease");

    @BeforeEach void setUp() {
        properties = new ImageWorkerProperties();
        properties.setEnabled(true);
        properties.getTenants().add(7L);
        ImageWorkerProperties.Identity identity = new ImageWorkerProperties.Identity();
        identity.setTokenSha256(DigestUtil.sha256Hex("x".repeat(32)));
        identity.setModels(Set.of(9L)); identity.setTenants(Set.of(7L));
        properties.getIdentities().put("worker", identity);
        models = mock(cn.iocoder.yudao.module.ai.dal.mysql.model.AiChatMapper.class);
        keys = mock(cn.iocoder.yudao.module.ai.dal.mysql.model.AiApiKeyMapper.class);
        gate = new ImageWorkerGate(properties, new ImageWorkerConnections(models, keys));
        mapper = mock(ImageWorkerMapper.class); tasks = mock(AiImageGenerationTaskMapper.class);
        when(mapper.databaseNow()).thenAnswer(invocation -> LocalDateTime.now());
        items = mock(AiImageGenerationItemMapper.class); assets = mock(AiImageGenerationAssetMapper.class);
        billing = mock(AiBillingService.class);
        AbstractPlatformTransactionManager manager = new AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object transaction, TransactionDefinition definition) { }
            protected void doCommit(DefaultTransactionStatus status) { }
            protected void doRollback(DefaultTransactionStatus status) { }
        };
        files = mock(FileApi.class);
        service = new ImageWorkerService(mapper, tasks, items, assets, mock(AiImageMapper.class),
            mock(AiVideoMapper.class), billing,
            files, gate, properties, new TransactionTemplate(manager));
        item = new AiImageGenerationItemDO().setId(1L).setTaskId(2L).setItemNo(0).setVersion(0)
                .setAttemptNo(1).setWorkerId("worker").setTokenHash(DigestUtil.sha256Hex("lease"))
                .setLeaseUntil(LocalDateTime.now().plusMinutes(2)).setExecutionStatus("CALLING");
        item.setTenantId(7L);
        task = new AiImageGenerationTaskDO().setId(2L).setModelId(9L).setImageId(3L).setBillingOrderId(4L)
                .setRouteSnapshot("{\"model\":\"gemini-test\",\"credentialRef\":\"ref\"}").setRequestSnapshot("{}");
        when(mapper.locate(1)).thenReturn(item); when(mapper.lockItem(1)).thenReturn(item);
        when(mapper.lockTask(2)).thenReturn(task); when(tasks.selectById(2L)).thenReturn(task);
        when(items.selectList(any())).thenReturn(List.of(item));
        when(assets.selectList(any())).thenReturn(List.of(new AiImageGenerationAssetDO().setContentHash("hash").setUrl("https://files.test/result")));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void uploadPersistsFileIdAndRetryDoesNotUploadAgain() throws Exception {
        var image = new java.awt.image.BufferedImage(1,1,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",output);
        byte[] bytes=output.toByteArray();
        var info = new FileInfoRespDTO();
        info.setId(99L); info.setUrl("https://files.test/result.png");
        when(files.createFileWithInfo(eq(bytes),anyString(),eq("ai-worker"),eq("image/png"))).thenReturn(info);
        String hash=service.upload("worker",event,0,bytes,"image/png");
        var captured=org.mockito.ArgumentCaptor.forClass(AiImageGenerationAssetDO.class);
        verify(assets).insert(captured.capture());
        assertEquals(99L,captured.getValue().getFileId());
        assertEquals(info.getUrl(),captured.getValue().getUrl());
        when(assets.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(captured.getValue());
        assertEquals(hash,service.upload("worker",event,0,bytes,"image/png"));
        verify(files,times(1)).createFileWithInfo(eq(bytes),anyString(),eq("ai-worker"),eq("image/png"));
    }

    private ImageWorkerConnections.Snapshot databaseSetup() {
        properties.setChannel("WORKER"); properties.setConfigurationSource("DATABASE");
        model = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(9L).keyId(10L).model("gemini-test").platform("Gemini").type(2).status(0).build();
        model.setUpdateTime(LocalDateTime.of(2026, 1, 1, 0, 0));
        apiKey = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO.builder()
                .id(10L).platform("Gemini").status(0).apiKey("仅测试密钥").url("https://provider.test").build();
        apiKey.setUpdateTime(model.getUpdateTime());
        when(models.selectById(9L)).thenReturn(model); when(keys.selectById(10L)).thenReturn(apiKey);
        gate.ready("worker", null, new ImageWorkerGate.Metadata("2", "instance", 1, 0,
                Set.of("gemini"), Set.of("gemini"), Set.of(2), Set.of(), "NONE"));
        TenantContextHolder.setTenantId(7L);
        String snapshot = gate.route(9L, "request-key");
        task.setRouteSnapshot(snapshot).setExecutorType("WORKER"); task.setTenantId(7L);
        item.setExecutionStatus("CLAIMED");
        return cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(snapshot, ImageWorkerConnections.Snapshot.class);
    }

        @Test void databaseAuthorizationClaimSubmissionAndAllReportsRejectRevokedPair() {
        databaseSetup();
        var authorization = mock(ImageWorkerAuthorizationService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(gate, "authorization", authorization);
        properties.setAuthorizationSource("DATABASE");
        properties.getTenants().clear(); properties.getIdentities().clear();
        when(authorization.credential("worker")).thenReturn(new ImageWorkerAuthorizationService.Credential(
            "worker", true, DigestUtil.sha256Hex("x".repeat(32))));
        when(authorization.authorized("worker", 7L, 9L)).thenReturn(true);
        var metadata = new ImageWorkerGate.Metadata("2", "instance", 1, 0,
            Set.of("gemini"), Set.of("gemini"), Set.of(2), Set.of(), "NONE");
        item.setExecutionStatus("WAITING");
        when(mapper.authorizedCandidates("worker", true, Set.of())).thenReturn(List.of(item));
        when(mapper.claim(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        assertNotNull(service.claim("worker", null, metadata));
        verify(mapper).authorizedCandidates("worker", true, Set.of());
        verify(mapper, never()).databaseCandidates(anySet(), anySet());
        verify(mapper, never()).candidates(anySet(), anySet(), anySet());
        assertNotNull(gate.route(9L, "request"));
        item.setExecutionStatus("CLAIMED");
        service.heartbeat("worker", event);
        when(authorization.authorized("worker", 7L, 9L)).thenReturn(false);
        assertThrows(Exception.class, () -> gate.route(9L, "request"));
        assertThrows(Exception.class, () -> gate.queryConnections("worker", 7L, Set.of(9L)));
        assertNull(service.claim("worker", null, metadata));
        assertThrows(Exception.class, () -> service.started("worker", event));
        assertThrows(Exception.class, () -> service.heartbeat("worker", event));
        assertThrows(Exception.class, () -> service.fail("worker", event));
        assertThrows(Exception.class, () -> service.complete("worker", new ImageWorkerService.Completion(event, List.of("hash"))));
        verifyNoInteractions(billing);
        }

        @Test void databaseSnapshotAndQueryNeverExposeSecretAndNeedNoRoutesOrReferences() {
        var snapshot = databaseSetup();
        assertEquals(2, snapshot.schemaVersion());
        assertTrue(properties.getRoutes().isEmpty());
        assertFalse(task.getRouteSnapshot().contains(apiKey.getApiKey()));
        assertEquals(List.of(snapshot), gate.queryConnections("worker", 7L, Set.of(9L)));
        assertThrows(Exception.class, () -> gate.queryConnections("worker", 8L, Set.of(9L)));
        assertThrows(Exception.class, () -> gate.queryConnections("worker", 7L, Set.of(99L)));
        apiKey.setStatus(1);
        assertTrue(gate.queryConnections("worker", 7L, Set.of(9L)).isEmpty());
    }

    @Test void databaseClaimMatchesV2WithoutCredentialRefsAndRejectsOldWorker() {
        databaseSetup(); item.setExecutionStatus("WAITING");
        var metadata = new ImageWorkerGate.Metadata("2", "instance", 1, 0, Set.of("gemini"), Set.of("gemini"), Set.of(2), Set.of(), "NONE");
        when(mapper.databaseCandidates(anySet(), anySet())).thenReturn(List.of(item));
        when(mapper.claim(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        assertNotNull(service.claim("worker", null, metadata));
        verify(mapper).databaseCandidates(Set.of(7L), Set.of(9L));
        verify(mapper, never()).candidates(anySet(), anySet(), anySet());
        assertNull(service.claim("worker", Set.of("ref")));
    }

    @Test void databaseMultipleAuthorizedModelsNeedNoRoutesButNeverExpandAuthorization() {
        databaseSetup();
        properties.getIdentities().get("worker").setModels(Set.of(9L, 11L));
        var second = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(11L).keyId(10L).model("gemini-second-test").platform("Gemini").type(2).status(0).build();
        second.setUpdateTime(model.getUpdateTime());
        when(models.selectById(11L)).thenReturn(second);
        var snapshots = gate.queryConnections("worker", 7L, Set.of(11L, 9L));
        assertEquals(List.of(9L, 11L), snapshots.stream().map(ImageWorkerConnections.Snapshot::modelId).toList());
        assertEquals(11L, cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(
                gate.route(11L, "request-key-second"), ImageWorkerConnections.Snapshot.class).modelId());
        assertTrue(properties.getRoutes().isEmpty());
        assertThrows(Exception.class, () -> gate.route(12L, "request-key"));
        assertThrows(Exception.class, () -> gate.queryConnections("worker", 7L, Set.of(12L)));
        task.setModelId(11L).setRouteSnapshot(gate.route(11L, "request-key-second"));
        item.setExecutionStatus("WAITING");
        when(mapper.databaseCandidates(anySet(), anySet())).thenReturn(List.of(item));
        when(mapper.claim(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        var metadata = new ImageWorkerGate.Metadata("2", "instance", 1, 0,
                Set.of("gemini"), Set.of("gemini"), Set.of(2), Set.of(), "NONE");
        assertNotNull(service.claim("worker", Set.of(), metadata));
        verify(mapper).databaseCandidates(Set.of(7L), Set.of(9L, 11L));
    }

    @Test void databaseGlobalReadsIgnoreTenantOnlyWithinBindingAndRestoreContext() {
        databaseSetup();
        when(models.selectById(9L)).thenAnswer(call -> {
            assertTrue(TenantContextHolder.isIgnore());
            return model;
        });
        when(keys.selectById(10L)).thenAnswer(call -> {
            assertTrue(TenantContextHolder.isIgnore());
            return apiKey;
        });
        TenantContextHolder.setIgnore(false);
        var snapshot = gate.queryConnections("worker", 7L, Set.of(9L)).get(0);
        assertFalse(TenantContextHolder.isIgnore());
        TenantContextHolder.setIgnore(true);
        when(mapper.lockItem(1)).thenAnswer(call -> {
            assertFalse(TenantContextHolder.isIgnore());
            assertEquals(7L, TenantContextHolder.getTenantId());
            return item;
        });
        assertNotNull(service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(event, snapshot)));
        assertTrue(TenantContextHolder.isIgnore());
        assertEquals(7L, TenantContextHolder.getTenantId());
    }

    @Test void databaseReadyCapabilityDowngradeAndTenantMismatchFailClosed() {
        var snapshot = databaseSetup();
        gate.ready("worker", Set.of(), new ImageWorkerGate.Metadata("1", "old", 1, 0,
                Set.of("gemini"), Set.of("gemini"), Set.of(1), Set.of(), "NONE"));
        assertFalse(gate.supportsDatabase("worker", 7L, 9L));
        assertThrows(Exception.class, () -> gate.route(9L, "request-key"));
        task.setTenantId(8L);
        assertThrows(Exception.class, () -> service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(event, snapshot)));
        verifyNoInteractions(billing);
    }

    @Test void machineExceptionNeverEchoesSecretsAndMvcBindingErrorsAreNoStore() throws Exception {
        var controller = new ImageWorkerController(gate, service, properties);
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        var result = controller.machineException(response, new IllegalArgumentException("synthetic-secret SQL lease"));
        assertFalse(result.getMsg().contains("synthetic-secret"));
        assertEquals("no-store", response.getHeader("Cache-Control"));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var invalid = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/ai/image-worker/v1/connections/resolve")
                .contentType("application/json").content("{\"event\":\"synthetic-secret\"}"))
                .andReturn().getResponse();
        assertEquals("no-store", invalid.getHeader("Cache-Control"));
        assertFalse(invalid.getContentAsString().contains("synthetic-secret"));
        assertNotNull(ImageWorkerController.class.getAnnotation(cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore.class));
    }

    @Test void databaseResolveRequiresClaimedLeaseSnapshotAndCurrentAuthorization() {
        var snapshot = databaseSetup();
        var request = new ImageWorkerService.ConnectionResolve(event, snapshot);
        assertEquals(apiKey.getApiKey(), service.resolveConnection("worker", request).apiKey());
        assertFalse(service.resolveConnection("worker", request).toString().contains(apiKey.getApiKey()));
        assertThrows(Exception.class, () -> service.resolveConnection("other", request));
        assertThrows(Exception.class, () -> service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(
                new ImageWorkerService.Event(1, 2, "lease"), snapshot)));
        item.setExecutionStatus("CALLING");
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        item.setExecutionStatus("CLAIMED"); item.setLeaseUntil(LocalDateTime.now().minusSeconds(1));
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        item.setLeaseUntil(LocalDateTime.now().plusMinutes(2)); properties.getTenants().clear();
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
    }

    @Test void databaseRevisionDriftDisablingAndPlatformMismatchRejectResolveAndStarted() {
        var snapshot = databaseSetup();
        var request = new ImageWorkerService.ConnectionResolve(event, snapshot);
        apiKey.setUpdateTime(apiKey.getUpdateTime().plusNanos(1000));
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        assertThrows(Exception.class, () -> service.started("worker", event));
        assertEquals("CLAIMED", item.getExecutionStatus());
        apiKey.setUpdateTime(model.getUpdateTime()); apiKey.setPlatform("OpenAI");
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        apiKey.setPlatform("Gemini"); model.setStatus(1);
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        model.setStatus(0); apiKey.setStatus(1);
        assertThrows(Exception.class, () -> service.resolveConnection("worker", request));
        verifyNoInteractions(billing);
    }

    @Test void databaseResolveRejectsChangedSnapshotAndModelBinding() {
        var snapshot = databaseSetup();
        var changed = new ImageWorkerConnections.Snapshot(2, 9L, "other", "gemini", "gemini", 10L,
                snapshot.baseUrl(), snapshot.modelRevision(), snapshot.apiKeyRevision(), snapshot.connectionFingerprint());
        assertThrows(Exception.class, () -> service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(event, changed)));
        model.setKeyId(11L);
        assertThrows(Exception.class, () -> service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(event, snapshot)));
        model.setKeyId(10L); model.setUpdateTime(model.getUpdateTime().plusSeconds(1));
        assertThrows(Exception.class, () -> service.resolveConnection("worker", new ImageWorkerService.ConnectionResolve(event, snapshot)));
    }

    @Test void databaseConnectionEndpointsDisableLogsAndCaching() throws Exception {
        var snapshot = databaseSetup();
        var controller = new ImageWorkerController(gate, service, properties);
        var request = new MockHttpServletRequest();
        request.addHeader("X-Worker-Id", "worker"); request.addHeader("X-Worker-Token", "x".repeat(32));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        controller.resolveConnection(request, response, new ImageWorkerService.ConnectionResolve(event, snapshot));
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        for (var method : ImageWorkerController.class.getDeclaredMethods()) {
            if (!Set.of("queryConnections", "resolveConnection").contains(method.getName())) continue;
            var log = method.getAnnotation(cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog.class);
            assertFalse(log.enable()); assertFalse(log.requestEnable()); assertFalse(log.responseEnable());
        }
    }

    @Test void databaseCandidateSqlFiltersBeforeLimitAndHasNoCredentialRefs() throws Exception {
        String sql = String.join(" ", ImageWorkerMapper.class.getMethod("databaseCandidates", Set.class, Set.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        assertTrue(sql.indexOf("collection='models'") < sql.indexOf("LIMIT 100"));
        assertTrue(sql.indexOf("$.schemaVersion") < sql.indexOf("LIMIT 100"));
        for (String field : List.of("schemaVersion", "modelId", "apiKeyId", "provider", "protocol", "model",
                "baseUrl", "modelRevision", "apiKeyRevision", "connectionFingerprint")) {
            assertTrue(sql.indexOf("$." + field) < sql.indexOf("LIMIT 100"));
            assertTrue(sql.contains("$." + field));
        }
        assertTrue(sql.contains("JSON_TYPE(JSON_EXTRACT(t.route_snapshot, '$.schemaVersion'))='INTEGER'"));
        assertFalse(sql.contains("credentialRef"));
        var source = new org.apache.ibatis.scripting.xmltags.XMLLanguageDriver().createSqlSource(
                new org.apache.ibatis.session.Configuration(), sql, Map.class);
        assertTrue(source.getBoundSql(Map.of("tenants", Set.of(7L), "models", Set.of(9L)))
                .getSql().contains("i.lease_until <= NOW()"));
    }

    @Test void readyRequiresMachineAuthenticationAndReplacesFullReferences() {
        var controller = new ImageWorkerController(gate, service, properties);
        assertThrows(Exception.class, () -> controller.ready(new MockHttpServletRequest(),
                new ImageWorkerController.Capabilities(Set.of("ref"))));
        var request = new MockHttpServletRequest();
        request.addHeader("X-Worker-Id", "worker"); request.addHeader("X-Worker-Token", "x".repeat(32));
        controller.ready(request, new ImageWorkerController.Capabilities(Set.of("ref", "another")));
        assertTrue(gate.supports("worker", 7L, 9L, "ref"));
        assertFalse(gate.supports("worker", 7L, 999L, "ref"));
        controller.ready(request, new ImageWorkerController.Capabilities(Set.of("another")));
        assertFalse(gate.supports("worker", 7L, 9L, "ref"));
        assertTrue(gate.supports("worker", 7L, 9L, "another"));
    }

    @Test void claimFiltersByConfiguredIdentityNotSelfReportedModels() {
        service.claim("worker", Set.of("ref"));
        verify(mapper).candidates(Set.of(7L), Set.of(9L), Set.of("ref"));
        properties.getTenants().clear();
        clearInvocations(mapper);
        assertNull(service.claim("worker", Set.of("ref")));
        verifyNoInteractions(mapper);
    }

    @Test void legacyWorkerCannotClaimExtendedProviderSnapshot() {
        item.setExecutionStatus("WAITING");
        task.setRouteSnapshot("{\"model\":\"other-model\",\"credentialRef\":\"ref\",\"provider\":\"other\"}");
        when(mapper.candidates(anySet(), anySet(), anySet())).thenReturn(List.of(item));
        assertNull(service.claim("worker", Set.of("ref")));
        verify(mapper, never()).claim(anyLong(), anyInt(), anyString(), anyString(), anyInt());
        verifyNoInteractions(billing);
    }

    @Test void candidateSqlAppliesAuthorizationAndSnapshotReferenceBeforeLimit() throws Exception {
        String sql = String.join(" ", ImageWorkerMapper.class.getMethod("candidates", Set.class, Set.class, Set.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        assertTrue(sql.indexOf("collection='tenants'") < sql.indexOf("LIMIT 100"));
        assertTrue(sql.indexOf("collection='models'") < sql.indexOf("LIMIT 100"));
        assertTrue(sql.indexOf("JSON_EXTRACT(t.route_snapshot, '$.credentialRef')") < sql.indexOf("LIMIT 100"));
        // 使用实际 MyBatis 解析动态 SQL，防止 XML 比较符/绑定语法只在运行时失败。
        var configuration = new org.apache.ibatis.session.Configuration();
        var source = new org.apache.ibatis.scripting.xmltags.XMLLanguageDriver().createSqlSource(configuration, sql, Map.class);
        String bound = source.getBoundSql(Map.of("tenants", Set.of(7L), "models", Set.of(9L), "references", Set.of("ref"))).getSql();
        assertTrue(bound.contains("i.lease_until <= NOW()"));
    }

        @Test void databaseClockBehindJvmDoesNotExpireFreshLease() {
            // 复现数据库 UTC、本机东八区：数据库中的有效租约不能被 JVM 判为过期。
            LocalDateTime databaseTime = LocalDateTime.now().minusHours(8);
            when(mapper.databaseNow()).thenReturn(databaseTime);
            item.setExecutionStatus("CLAIMED").setLeaseUntil(databaseTime.plusSeconds(120));
            service.started("worker", event);
            assertEquals("CALLING", item.getExecutionStatus());
            assertEquals(databaseTime, item.getCallingTime());
            service.heartbeat("worker", event);
            assertEquals(databaseTime, item.getHeartbeatTime());
            assertEquals(databaseTime.plusSeconds(120), item.getLeaseUntil());
            when(mapper.expired()).thenReturn(List.of(item));
            service.scan();
            assertEquals("CALLING", item.getExecutionStatus());
            verifyNoInteractions(billing);
        }

        @Test void databaseClockAheadAndExactExpiryCannotExtendLease() {
            LocalDateTime databaseTime = LocalDateTime.now().plusHours(8);
            when(mapper.databaseNow()).thenReturn(databaseTime);
            item.setLeaseUntil(databaseTime);
            assertThrows(Exception.class, () -> service.heartbeat("worker", event));
            when(mapper.expired()).thenReturn(List.of(item));
            service.scan();
            assertEquals("UNKNOWN", item.getExecutionStatus());
            verifyNoInteractions(billing);
        }

    @Test void unauthenticatedControllerCannotClaim() {
        ImageWorkerController controller = new ImageWorkerController(gate, service, properties);
        assertThrows(Exception.class, () -> controller.claim(new MockHttpServletRequest(), new ImageWorkerController.Capabilities(Set.of("ref"))));
        verifyNoInteractions(mapper);
        assertThrows(Exception.class, () -> gate.authenticate("worker", "bad"));
        assertNotNull(gate.authenticate("worker", "x".repeat(32)));
        properties.setEnabled(false);
        assertThrows(Exception.class, () -> gate.authenticate("worker", "x".repeat(32)));
    }
    @Test void completeSettlesOnceAndSameCompletedCredentialConfirmsEvenAfterExpiry() {
        var complete = new ImageWorkerService.Completion(event, List.of("hash"));
        service.complete("worker", complete);
        item.setLeaseUntil(LocalDateTime.now().minusMinutes(1));
        service.complete("worker", complete);
        verify(billing, times(1)).settleItem(4L, 0);
        assertEquals("SUCCEEDED", item.getExecutionStatus());
        assertThrows(Exception.class, () -> service.complete("worker", new ImageWorkerService.Completion(event, List.of("other"))));
    }
    @Test void expiredOrWrongCredentialCannotMutateOrSettle() {
        item.setLeaseUntil(LocalDateTime.now().minusSeconds(1));
        assertThrows(Exception.class, () -> service.complete("worker", new ImageWorkerService.Completion(event, List.of("hash"))));
        assertThrows(Exception.class, () -> service.heartbeat("worker", event));
        assertThrows(Exception.class, () -> service.started("worker", new ImageWorkerService.Event(1, 2, "lease")));
        verifyNoInteractions(billing);
    }
    @Test void callingFailureIsUnknownAndDoesNotRelease() {
        service.fail("worker", event);
        assertEquals("UNKNOWN", item.getExecutionStatus());
        verifyNoInteractions(billing);
    }
    @Test void claimedFailureCanReleaseBeforeModelCall() {
        item.setExecutionStatus("CLAIMED");
        service.fail("worker", event);
        assertEquals("FAILED", item.getExecutionStatus());
        verify(billing).releaseItem(4L, 0);
    }
    @Test void leaseScanDoesNotRequeueCallingButRequeuesUnstartedClaim() {
        item.setLeaseUntil(LocalDateTime.now().minusMinutes(1));
        when(mapper.expired()).thenReturn(List.of(item));
        service.scan();
        assertEquals("UNKNOWN", item.getExecutionStatus());
        verifyNoInteractions(billing);
        item.setExecutionStatus("CLAIMED");
        service.scan();
        assertEquals("WAITING", item.getExecutionStatus());
        assertEquals("", item.getTokenHash());
    }
    @Test void casLoserReceivesNoClaimAndTenantContextIsRestored() {
        item.setExecutionStatus("WAITING");
        when(mapper.candidates(anySet(), anySet(), anySet())).thenReturn(List.of(item));
        when(mapper.claim(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(0);
        TenantContextHolder.setTenantId(88L);
        assertNull(service.claim("worker", Set.of("ref")));
        assertEquals(88L, TenantContextHolder.getTenantId());
        verify(mapper).claim(eq(1L), eq(0), eq("worker"), anyString(), anyInt());
        verifyNoInteractions(billing);
    }
    @Test void databaseMultiProviderSnapshotsRequireMatchingCapabilitiesAndWhitelistedHttp() {
        databaseSetup();
        properties.getIdentities().get("worker").setModels(Set.of(9L, 21L, 22L, 23L, 24L));
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);

        var rhKey = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO.builder()
                .id(31L).platform("RunningHub").status(0).apiKey("rh-secret").url("https://www.runninghub.ai").build();
        rhKey.setUpdateTime(now);
        var rhModel = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(21L).keyId(31L).model("rh-nano-banana-2").platform("RunningHub").type(2).status(0).build();
        rhModel.setUpdateTime(now);

        var doubaoKey = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO.builder()
                .id(32L).platform("DouBao").status(0).apiKey("db-secret").url("https://ark.cn-beijing.volces.com/api/v3").build();
        doubaoKey.setUpdateTime(now);
        var doubaoModel = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(22L).keyId(32L).model("doubao-seedream-5-0-260128").platform("DouBao").type(2).status(0).build();
        doubaoModel.setUpdateTime(now);

        var zchKey = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO.builder()
                .id(33L).platform("Gemini").status(0).apiKey("zch-secret").url("http://www.zchmy.top/v1").build();
        zchKey.setUpdateTime(now);
        var zchModel = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(23L).keyId(33L).model("gemini-3.1-flash-image-preview-token").platform("Gemini").type(2).status(0).build();
        zchModel.setUpdateTime(now);

        var unsafeHttpKey = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiApiKeyDO.builder()
                .id(34L).platform("Gemini").status(0).apiKey("bad-secret").url("http://provider.test").build();
        unsafeHttpKey.setUpdateTime(now);
        var unsafeHttpModel = cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO.builder()
                .id(24L).keyId(34L).model("gemini-test").platform("Gemini").type(2).status(0).build();
        unsafeHttpModel.setUpdateTime(now);

        when(keys.selectById(31L)).thenReturn(rhKey);
        when(models.selectById(21L)).thenReturn(rhModel);
        when(keys.selectById(32L)).thenReturn(doubaoKey);
        when(models.selectById(22L)).thenReturn(doubaoModel);
        when(keys.selectById(33L)).thenReturn(zchKey);
        when(models.selectById(23L)).thenReturn(zchModel);
        when(keys.selectById(34L)).thenReturn(unsafeHttpKey);
        when(models.selectById(24L)).thenReturn(unsafeHttpModel);

        // 仅声明 gemini 能力的旧 Worker 不能接 RunningHub / DouBao 任务
        assertFalse(gate.supportsDatabase("worker", 7L, 21L));
        assertFalse(gate.supportsDatabase("worker", 7L, 22L));
        assertTrue(gate.supportsDatabase("worker", 7L, 23L));
        assertFalse(gate.supportsDatabase("worker", 7L, 24L));

        // 声明多协议能力的新 Worker 可正常路由 RunningHub / DouBao / ZCH，但仍拒绝非白名单 HTTP
        gate.ready("worker", null, new ImageWorkerGate.Metadata("2", "instance", 4, 0,
                Set.of("gemini", "runninghub", "doubao"),
                Set.of("gemini", "runninghub", "ark"), Set.of(2), Set.of(), "NONE"));
        var rhSnapshot = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(
                gate.route(21L, "req-rh"), ImageWorkerConnections.Snapshot.class);
        assertEquals("runninghub", rhSnapshot.provider());
        assertEquals("runninghub", rhSnapshot.protocol());

        var dbSnapshot = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(
                gate.route(22L, "req-db"), ImageWorkerConnections.Snapshot.class);
        assertEquals("doubao", dbSnapshot.provider());
        assertEquals("ark", dbSnapshot.protocol());

        var zchSnapshot = cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(
                gate.route(23L, "req-zch"), ImageWorkerConnections.Snapshot.class);
        assertEquals("http://www.zchmy.top/v1", zchSnapshot.baseUrl());
        assertThrows(Exception.class, () -> gate.route(24L, "req-unsafe"));

        assertTrue(cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi
                .isGoogleOfficialHost("https://generativelanguage.googleapis.com"));
        assertFalse(cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi
                .isGoogleOfficialHost("https://www.linkaihub.com"));
        assertEquals("/v1/models/gemini-3.1-flash-image-preview-token:generateContent",
                cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi
                        .resolveGenerateUri("http://www.zchmy.top", "gemini-3.1-flash-image-preview-token"));
        assertEquals("/models/gemini-3.1-flash-image-preview-token:generateContent",
                cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api.GeminiImageApi
                        .resolveGenerateUri("http://www.zchmy.top/v1", "gemini-3.1-flash-image-preview-token"));
    }
    @Test void workerRoutingRequiresKeyAuthorizationAndLiveCapability() {
        properties.setChannel("WORKER"); TenantContextHolder.setTenantId(7L);
        ImageWorkerProperties.Route route = new ImageWorkerProperties.Route();
        route.setModel("gemini-test"); route.setCredentialRef("ref"); properties.getRoutes().put(9L, route);
        assertThrows(Exception.class, () -> gate.route(9L, "key"));
        gate.ready("worker", Set.of("ref"));
        assertNotNull(gate.route(9L, "key"));
        assertThrows(Exception.class, () -> gate.route(9L, null));
        TenantContextHolder.setTenantId(8L);
        assertThrows(Exception.class, () -> gate.route(9L, "key"));
    }
}