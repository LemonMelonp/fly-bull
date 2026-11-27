package cn.iocoder.yudao.module.ai.service.image;

import cn.hutool.extra.spring.SpringUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.AiImageGenerateReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.image.vo.AiImageNotificationContext;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.ai.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai.service.billing.AiBillingService;
import cn.iocoder.yudao.module.ai.service.model.AiModelService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 仅使用内存事务代理和 Mock，绝不连接数据库或调用收费模型。 */
class AiImageGenerationSubmissionTest {
    private AiImageGenerationTaskMapper tasks;
    private AiImageGenerationItemMapper items;
    private AiImageMapper images;
    private AiBillingService billing;
    private AiImageGenerationSubmitTransaction transaction;
    private AiImageGenerationSubmissionService submissions;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(1L);
        tasks = mock(AiImageGenerationTaskMapper.class);
        items = mock(AiImageGenerationItemMapper.class);
        images = mock(AiImageMapper.class);
        billing = mock(AiBillingService.class);
        transaction = new AiImageGenerationSubmitTransaction();
        ReflectionTestUtils.setField(transaction, "taskMapper", tasks);
        ReflectionTestUtils.setField(transaction, "itemMapper", items);
        ReflectionTestUtils.setField(transaction, "imageMapper", images);
        ReflectionTestUtils.setField(transaction, "billingService", billing);
        ReflectionTestUtils.setField(transaction, "workerGate", mock(cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerGate.class));
        submissions = new AiImageGenerationSubmissionService();
        ReflectionTestUtils.setField(submissions, "taskMapper", tasks);
        when(images.insert(any(AiImageDO.class))).thenAnswer(call -> {
            call.<AiImageDO>getArgument(0).setId(31L);
            return 1;
        });
        when(tasks.insert(any(AiImageGenerationTaskDO.class))).thenAnswer(call -> {
            call.<AiImageGenerationTaskDO>getArgument(0).setId(51L);
            return 1;
        });
        when(billing.reserve(anyLong(), anyLong(), anyLong(), anyString(), anyString(), anyInt())).thenReturn(41L);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
    }

    @Test
    void stableDigestNormalizesDefaultsAndMapOrderButKeepsImageOrder() {
        AiImageGenerateReqVO first = request();
        first.setOptions(new LinkedHashMap<>(Map.of("b", "2", "a", "1")));
        AiImageGenerateReqVO second = request();
        second.setRequestKey("另一个身份");
        second.setOptions(new LinkedHashMap<>());
        second.getOptions().put("a", "1");
        second.getOptions().put("b", "2");
        second.setAspectRatio("1:1");
        second.setImageSize("2k");
        second.setNumImages(1);
        second.setOriginalImages(List.of());
        second.setReferenceImages(List.of());
        assertEquals(AiImageGenerationRequest.of(first).hash(), AiImageGenerationRequest.of(second).hash());
        first.setOriginalImages(List.of("a", "b"));
        second.setOriginalImages(List.of("b", "a"));
        assertNotEquals(AiImageGenerationRequest.of(first).hash(), AiImageGenerationRequest.of(second).hash());
        second.setOriginalImages(List.of("a", "b"));
        second.setPrompt("不同提示词");
        assertNotEquals(AiImageGenerationRequest.of(first).hash(), AiImageGenerationRequest.of(second).hash());
        second.setPrompt(first.getPrompt());
        second.setModelId(99L);
        assertNotEquals(AiImageGenerationRequest.of(first).hash(), AiImageGenerationRequest.of(second).hash());
    }

    @Test
    void equivalentSizeAndBlankKeyAreNormalized() {
        AiImageGenerateReqVO first = request();
        first.setSize("1536x2048");
        AiImageGenerateReqVO second = request();
        second.setAspectRatio("3:4");
        second.setImageSize("2K");
        assertEquals(AiImageGenerationRequest.of(first).hash(), AiImageGenerationRequest.of(second).hash());
        first.setRequestKey("  ");
        assertNull(AiImageGenerationRequest.of(first).requestKey());
    }

    @Test
    void notificationContextIsFrozenInDigestAndOnlyNewContextTasksArePending() {
        AiImageGenerateReqVO req = request();
        AiImageGenerationRequest legacy = AiImageGenerationRequest.of(req);
        assertFalse(legacy.snapshot().contains("notificationContext"));
        req.setNotificationContext(null);
        assertEquals(legacy.hash(), AiImageGenerationRequest.of(req).hash());
        AiImageNotificationContext context = new AiImageNotificationContext();
        context.setTaskId("task-1");
        context.setStyleName("款式A");
        context.setBatchNo(1);
        req.setNotificationContext(context);
        AiImageGenerationRequest contextual = AiImageGenerationRequest.of(req);
        assertNotEquals(legacy.hash(), contextual.hash());
        assertEquals(contextual.hash(), AiImageGenerationRequest.of(req).hash());
        context.setTaskId("task-2");
        assertNotEquals(contextual.hash(), AiImageGenerationRequest.of(req).hash());
        assertTrue(contextual.snapshot().contains("task-1"));
        ReflectionTestUtils.setField(transaction, "workflowGuards", List.of((AiImageWorkflowSubmissionGuard) (user, data) -> true));
        transaction.create(image(), legacy);
        transaction.create(image(), contextual);
        ArgumentCaptor<AiImageGenerationTaskDO> capture = ArgumentCaptor.forClass(AiImageGenerationTaskDO.class);
        verify(tasks, times(2)).insert(capture.capture());
        assertEquals("NONE", capture.getAllValues().get(0).getNotificationStatus());
        assertEquals("PENDING", capture.getAllValues().get(1).getNotificationStatus());
        assertNull(capture.getAllValues().get(0).getWorkflowTaskId());
        assertEquals("task-1", capture.getAllValues().get(1).getWorkflowTaskId());
        assertTrue(capture.getAllValues().get(1).getRequestSnapshot().contains("serverWorkflowValidated"));
    }

    @Test
    void unverifiedWorkflowContextCannotInsertOrReserve() {
        var req = request();
        var context = new AiImageNotificationContext(); context.setTaskId("forged");
        req.setNotificationContext(context);
        assertThrows(IllegalArgumentException.class, () -> transaction.create(image(), AiImageGenerationRequest.of(req)));
        verify(tasks, never()).insert(any(AiImageGenerationTaskDO.class));
        verifyNoInteractions(billing);
    }

    @Test
    void sourceIdentityIsOptionalForLegacyDigestAndFrozenWhenPresent() {
        var req = request(); var context = new AiImageNotificationContext();
        context.setTaskId("t"); context.setStyleId("internal"); req.setNotificationContext(context);
        var legacy = AiImageGenerationRequest.of(req);
        assertFalse(legacy.snapshot().contains("sourceStyleId"));
        context.setSourceStyleId(null);
        assertEquals(legacy.hash(), AiImageGenerationRequest.of(req).hash());
        context.setSourceStyleId("upstream");
        var corrected = AiImageGenerationRequest.of(req);
        assertNotEquals(legacy.hash(), corrected.hash());
        assertTrue(corrected.snapshot().contains("upstream"));
        context.setSourceStyleId("other");
        assertNotEquals(corrected.hash(), AiImageGenerationRequest.of(req).hash());
    }

    @Test
    void onlyCreationRejectionBeforeInsertHasDefiniteNotAcceptedCode() {
        var req = request(); var context = new AiImageNotificationContext();
        context.setTaskId("t"); req.setNotificationContext(context);
        ServiceException rejection = new ServiceException(1009015000, "款式不属于本人");
        ReflectionTestUtils.setField(transaction, "workflowGuards", List.of((AiImageWorkflowSubmissionGuard) (user, data) -> { throw rejection; }));
        var request = AiImageGenerationRequest.of(req);
        var failure = assertThrows(ServiceException.class, () -> transaction.create(image(), request));
        assertEquals(cn.iocoder.yudao.module.ai.enums.ErrorCodeConstants.IMAGE_WORKFLOW_SUBMISSION_REJECTED.getCode(), failure.getCode());
        assertTrue(failure.getMessage().contains("款式不属于本人"));
        assertSame(rejection, assertThrows(ServiceException.class, () -> transaction.validateExisting(21L, request)));
        verifyNoInteractions(images, tasks, items, billing);
    }

    @Test
    void concurrentAcceptedKeyIsRecheckedAfterCreationGuardRejection() {
        var creator = mock(AiImageGenerationSubmitTransaction.class);
        ReflectionTestUtils.setField(submissions, "submitTransaction", creator);
        var req = request(); var context = new AiImageNotificationContext(); context.setTaskId("t"); req.setNotificationContext(context);
        var request = AiImageGenerationRequest.of(req);
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(null).thenReturn(existing(request).setUserId(21L));
        when(creator.create(any(), any())).thenThrow(new ServiceException(1040005009, "创建前校验拒绝"));
        assertFalse(submissions.submit(image(), request).created());
        verify(creator).validateExisting(21L, request);
        verifyNoInteractions(billing);
    }

    @Test
    void hitDoesNotEnterCreateOrReserveAndConflictIsRejected() {
        AiImageGenerationSubmitTransaction creator = mock(AiImageGenerationSubmitTransaction.class);
        ReflectionTestUtils.setField(submissions, "submitTransaction", creator);
        AiImageGenerationRequest request = AiImageGenerationRequest.of(request());
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(existing(request));
        assertFalse(submissions.submit(image(), request).created());
        verifyNoInteractions(creator, billing);
        AiImageGenerateReqVO changed = request();
        changed.setPrompt("另一种参数");
        assertThrows(ServiceException.class, () -> submissions.submit(image(), AiImageGenerationRequest.of(changed)));
        verifyNoInteractions(creator, billing);
    }

    @Test
    void atomicPlanCreatesSixItemsAndReservesOnceBeforeReturningCommitted() {
        RecordingTransactions manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        AiImageGenerateReqVO req = request();
        req.setOriginalImages(List.of("原图一", "原图二"));
        req.setReferenceImages(List.of("参考图"));
        req.setNumImages(3);
        AiImageGenerationSubmissionService.Submission result = submissions.submit(image(), AiImageGenerationRequest.of(req));
        assertTrue(result.created());
        assertEquals(1, manager.commits);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        verify(billing).reserve(21L, 31L, 11L, "1:1", "2K", 6);
        ArgumentCaptor<AiImageGenerationItemDO> capture = ArgumentCaptor.forClass(AiImageGenerationItemDO.class);
        verify(items, times(6)).insert(capture.capture());
        for (int i = 0; i < 6; i++) {
            AiImageGenerationItemDO item = capture.getAllValues().get(i);
            assertEquals(i, item.getItemNo());
            assertEquals(i / 3, item.getGroupNo());
            assertEquals(i % 3, item.getGenerationNo());
            assertTrue(item.getInputImages().contains(i < 3 ? "原图一" : "原图二"));
            assertTrue(item.getInputImages().contains("参考图"));
            assertEquals(1L, item.getTenantId());
        }
        verify(images).updateById(argThat((AiImageDO row) -> Long.valueOf(41L).equals(row.getBillingOrderId())));
    }

    @Test
    void duplicateRaceReadsWinnerOnlyAfterRollbackAndNeverReserves() {
        RecordingTransactions manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        AiImageGenerationRequest request = AiImageGenerationRequest.of(request());
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(null).thenAnswer(call -> {
            assertEquals(1, manager.rollbacks);
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return existing(request);
        });
        when(tasks.insert(any(AiImageGenerationTaskDO.class))).thenThrow(new DuplicateKeyException("模拟唯一身份竞争"));
        assertFalse(submissions.submit(image(), request).created());
        verifyNoInteractions(billing, items);
    }

    @Test
    void unrelatedDuplicateMustNotBecomeSuccessAndReserveFailureRollsBack() {
        RecordingTransactions manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        when(billing.reserve(anyLong(), anyLong(), anyLong(), anyString(), anyString(), anyInt()))
                .thenThrow(new IllegalStateException("模拟预占失败"));
        assertThrows(IllegalStateException.class, () -> submissions.submit(image(), AiImageGenerationRequest.of(request())));
        assertEquals(1, manager.rollbacks);
        assertEquals(0, manager.commits);
        when(tasks.insert(any(AiImageGenerationTaskDO.class))).thenThrow(new DuplicateKeyException("其他唯一键"));
        assertThrows(DuplicateKeyException.class, () -> submissions.submit(image(), AiImageGenerationRequest.of(request())));
    }

    @Test
    void noKeyAlwaysCreatesAndStoresNullIdentity() {
        ReflectionTestUtils.setField(submissions, "submitTransaction", transaction);
        AiImageGenerateReqVO req = request();
        req.setRequestKey(null);
        for (int i = 0; i < 2; i++) {
            assertTrue(submissions.submit(image(), AiImageGenerationRequest.of(req)).created());
        }
        verify(tasks, never()).selectIdentity(anyLong(), anyLong(), anyString());
        verify(tasks, times(2)).insert(argThat((AiImageGenerationTaskDO task) -> task.getRequestKey() == null));
        verify(billing, times(2)).reserve(21L, 31L, 11L, "1:1", "2K", 1);
    }

    @Test
    void identityLookupAlwaysBindsCurrentTenantAndUser() {
        ReflectionTestUtils.setField(submissions, "submitTransaction", transaction);
        AiImageGenerationRequest request = AiImageGenerationRequest.of(request());
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(existing(request));
        assertFalse(submissions.submit(image(), request).created());
        TenantContextHolder.setTenantId(2L);
        assertTrue(submissions.submit(image(), request).created());
        assertTrue(submissions.submit(image().setUserId(22L), request).created());
        verify(tasks).selectIdentity(2L, 21L, "键");
        verify(tasks).selectIdentity(2L, 22L, "键");
    }

    @Test
    void dispatchObservesCommittedSubmissionWithRealTransactionProxy() {
        RecordingTransactions manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        AiImageServiceImpl service = new AiImageServiceImpl();
        AiModelService models = mock(AiModelService.class);
        ReflectionTestUtils.setField(service, "modelService", models);
        ReflectionTestUtils.setField(service, "generationSubmissionService", submissions);
        when(models.validateModel(11L)).thenReturn(new AiModelDO().setId(11L)
                .setPlatform(AiPlatformEnum.GEMINI.getPlatform()).setModel("模拟模型"));
        AiImageServiceImpl executor = mock(AiImageServiceImpl.class);
        doAnswer(call -> {
            assertEquals(1, manager.commits);
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(executor).executeGenerateImage(any(), any(), any(), anyString(), anyString(), anyInt(), anyLong());
        try (MockedStatic<SpringUtil> spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(AiImageServiceImpl.class)).thenReturn(executor);
            assertEquals(31L, service.generateImage(21L, request()));
            verify(executor).executeGenerateImage(any(), any(), any(), eq("1:1"), eq("2K"), eq(1), eq(41L));
        }
    }

    @Test
    void imageServiceDispatchesOnlyNewSubmissionAndKeepsRejectionCompensation() {
        AiImageServiceImpl service = new AiImageServiceImpl();
        AiModelService models = mock(AiModelService.class);
        AiImageGenerationSubmissionService coordinator = mock(AiImageGenerationSubmissionService.class);
        ReflectionTestUtils.setField(service, "modelService", models);
        ReflectionTestUtils.setField(service, "generationSubmissionService", coordinator);
        ReflectionTestUtils.setField(service, "billingService", billing);
        ReflectionTestUtils.setField(service, "imageMapper", images);
        AiModelDO model = new AiModelDO().setId(11L).setPlatform(AiPlatformEnum.GEMINI.getPlatform()).setModel("模拟模型");
        when(models.validateModel(11L)).thenReturn(model);
        AiImageServiceImpl executor = mock(AiImageServiceImpl.class);
        try (MockedStatic<SpringUtil> spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(AiImageServiceImpl.class)).thenReturn(executor);
            when(coordinator.submit(any(), any())).thenReturn(new AiImageGenerationSubmissionService.Submission(31L, 41L, false));
            assertEquals(31L, service.generateImage(21L, request()));
            verifyNoInteractions(executor, billing);
            when(coordinator.submit(any(), any())).thenAnswer(call -> {
                call.<AiImageDO>getArgument(0).setId(31L);
                return new AiImageGenerationSubmissionService.Submission(31L, 41L, true);
            });
            doThrow(new RejectedExecutionException("模拟线程池拒绝"))
                    .when(executor).executeGenerateImage(any(), any(), any(), anyString(), anyString(), anyInt(), anyLong());
            assertThrows(ServiceException.class, () -> service.generateImage(21L, request()));
            verify(executor).executeGenerateImage(any(), any(), eq(model), eq("1:1"), eq("2K"), eq(1), eq(41L));
            verify(billing).releaseRemaining(41L);
            verify(images).updateById(argThat((AiImageDO row) -> Integer.valueOf(30).equals(row.getStatus())));
        }
    }

    @Test
    void workflowIdentityHitRevalidatesInTransactionAndRejectsFormerOwner() {
        var manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        var req = request();
        var context = new AiImageNotificationContext(); context.setTaskId("task-1");
        req.setNotificationContext(context);
        var request = AiImageGenerationRequest.of(req);
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(existing(request).setUserId(21L));
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        ReflectionTestUtils.setField(transaction, "workflowGuards", List.of((AiImageWorkflowSubmissionGuard) (user, data) -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(21L, user);
            return allowed.get();
        }));
        assertFalse(submissions.submit(image(), request).created());
        allowed.set(false);
        assertThrows(IllegalArgumentException.class, () -> submissions.submit(image(), request));
        assertEquals(1, manager.commits);
        assertEquals(1, manager.rollbacks);
        verifyNoInteractions(images, items, billing);
    }

    @Test
    void workflowDuplicateWinnerRevalidatesAfterFailedTransactionHasReleasedLocks() {
        var manager = new RecordingTransactions();
        ReflectionTestUtils.setField(submissions, "submitTransaction", proxy(transaction, manager));
        var req = request();
        var context = new AiImageNotificationContext(); context.setTaskId("task-1");
        req.setNotificationContext(context);
        var request = AiImageGenerationRequest.of(req);
        when(tasks.selectIdentity(1L, 21L, "键")).thenReturn(null).thenReturn(existing(request).setUserId(21L));
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        ReflectionTestUtils.setField(transaction, "workflowGuards", List.of((AiImageWorkflowSubmissionGuard) (user, data) -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            if (calls.incrementAndGet() == 1) return true;
            assertEquals(1, manager.rollbacks);
            return false;
        }));
        when(tasks.insert(any(AiImageGenerationTaskDO.class))).thenThrow(new DuplicateKeyException("模拟竞争"));
        assertThrows(IllegalArgumentException.class, () -> submissions.submit(image(), request));
        assertEquals(2, calls.get());
        assertEquals(2, manager.rollbacks);
        assertEquals(0, manager.commits);
        verifyNoInteractions(items, billing);
    }

    private static AiImageGenerateReqVO request() {
        AiImageGenerateReqVO req = new AiImageGenerateReqVO();
        req.setModelId(11L);
        req.setPrompt("测试提示词");
        req.setRequestKey("键");
        return req;
    }

    private static AiImageDO image() {
        return new AiImageDO().setUserId(21L).setModelId(11L);
    }

    private static AiImageGenerationTaskDO existing(AiImageGenerationRequest request) {
        return new AiImageGenerationTaskDO().setImageId(31L).setBillingOrderId(41L).setRequestHash(request.hash());
    }

    private static AiImageGenerationSubmitTransaction proxy(AiImageGenerationSubmitTransaction target, RecordingTransactions manager) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (AiImageGenerationSubmitTransaction) factory.getProxy();
    }

    /** 验证真实 Spring 事务拦截顺序，不声称替代 MySQL 原子性/并发集成测试。 */
    private static class RecordingTransactions extends AbstractPlatformTransactionManager {
        private int commits;
        private int rollbacks;
        @Override
        protected Object doGetTransaction() { return new Object(); }
        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override
        protected void doCommit(DefaultTransactionStatus status) { commits++; }
        @Override
        protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }
}
