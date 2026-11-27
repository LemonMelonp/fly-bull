package cn.iocoder.yudao.module.system.api.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaCard;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaStatus;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkMessageEvent;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkProperties;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 显式模拟 Spring 事务回调，不启动数据库与线程池。 */
class DingtalkMessageApiTest {
    private DingtalkProperties properties;
    private ApplicationEventPublisher publisher;
    private DingtalkMessageApiImpl api;
    private DingtalkMessageSendReqDTO req;

    @BeforeEach
    void setup() {
        TenantContextHolder.setTenantId(1L);
        properties = new DingtalkProperties();
        properties.getClientCorpIds().put("1:7", "ding-test");
        publisher = mock(ApplicationEventPublisher.class);
        api = new DingtalkMessageApiImpl(properties, publisher);
        req = new DingtalkMessageSendReqDTO(10L, "审批", "正文", null, "task:1");
    }

    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
        TransactionSynchronizationManager.clear();
    }

    private void enable() {
        properties.getBpmClients().put(1L, 7L);
    }

    @Test void returnedSnapshotSanitizesRichTextAndKeepsImmutableUtf8Metadata() {
        enable();
        begin();
        var due = java.time.Instant.parse("2026-11-02T18:34:56Z");
        req.setOaCard(new OaCard(OaStatus.RETURNED, "流程", "任务", "提交人",
                "<script>秘密</script><p>修改 &amp; 检查😀</p>".repeat(100), due,
                "<b>退回人😀</b>".repeat(100), 3L));
        api.sendBpmMessage(req);
        req.setOaCard(new OaCard(OaStatus.PENDING, "其他", null, null, null));
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        var event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        var card = ((DingtalkMessageEvent) event.getValue()).oaCard();
        assertEquals(OaStatus.RETURNED, card.status());
        assertEquals(3L, card.returnCount());
        assertEquals("🟠【第3次退回·待修改】任务", card.returnedTitle());
        assertEquals(due, card.dueTime());
        assertFalse(card.reason().contains("秘密"));
        assertFalse(card.reason().contains("<"));
        assertTrue(card.reason().contains("修改 & 检查😀"));
        assertTrue(card.reason().getBytes(StandardCharsets.UTF_8).length <= 192);
        assertTrue(card.returner().getBytes(StandardCharsets.UTF_8).length <= 96);
        assertEquals(card.reason(), new String(card.reason().getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertEquals("安全", DingtalkMessageSendReqDTO.plainText("<p>安\u202e全</p><style>隐藏</style>", 192));
    }

    private void begin() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    @Test
    void defaultDisabledSkipsBothEntrypoints() {
        api.sendBpmMessage(req);
        api.sendBpmMessageAfterCompletion(req);
        verifyNoInteractions(publisher);
    }

    @Test
    void noTransactionDispatchesImmediatelyWithTenantSnapshot() {
        enable();
        api.sendBpmMessage(req);
        req.setTitle("已修改");
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        DingtalkMessageEvent captured = (DingtalkMessageEvent) event.getValue();
        assertEquals(1L, captured.tenantId());
        assertEquals(7L, captured.clientId());
        assertEquals("审批", captured.title());
    }

    @Test
    void normalTransactionOnlyDispatchesAfterCommit() {
        enable();
        begin();
        api.sendBpmMessage(req);
        verifyNoInteractions(publisher);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    void longBpmSnapshotIsTruncatedByUtf8WithoutChangingDtoOrUrl() {
        enable();
        begin();
        String title = "长流程😀".repeat(100);
        String content = "拒绝理由😀".repeat(1000);
        String businessKey = "业务😀".repeat(100);
        String url = "https://example.test/" + "a".repeat(2200);
        req.setTitle(title);
        req.setContent(content);
        req.setBusinessKey(businessKey);
        req.setUrl(url);
        api.sendBpmMessage(req);
        assertEquals(title, req.getTitle());
        assertEquals(content, req.getContent());
        assertEquals(businessKey, req.getBusinessKey());
        req.setContent("提交前被修改");
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        DingtalkMessageEvent captured = (DingtalkMessageEvent) event.getValue();
        assertTruncated(title, captured.title(), 64);
        assertTruncated(content, captured.content(), 512);
        assertTruncated(businessKey, captured.businessKey(), 256);
        assertEquals(url, captured.url());
    }

    private static void assertTruncated(String source, String actual, int maxBytes) {
        assertTrue(actual.endsWith("…"));
        assertTrue(actual.getBytes(StandardCharsets.UTF_8).length <= maxBytes);
        String prefix = actual.substring(0, actual.length() - 1);
        assertTrue(source.startsWith(prefix));
        assertFalse(Character.isHighSurrogate(prefix.charAt(prefix.length() - 1)));
        int next = source.codePointAt(prefix.length());
        assertTrue(actual.getBytes(StandardCharsets.UTF_8).length
            + new String(Character.toChars(next)).getBytes(StandardCharsets.UTF_8).length > maxBytes);
        assertEquals(actual, new String(actual.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
    }

    @Test
    void exactUtf8LimitsAreNotTruncatedForCompletionEntrypoint() {
        enable();
        req.setTitle("a".repeat(64));
        req.setContent("😀".repeat(128));
        req.setBusinessKey("b".repeat(256));
        api.sendBpmMessageAfterCompletion(req);
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        DingtalkMessageEvent captured = (DingtalkMessageEvent) event.getValue();
        assertEquals(req.getTitle(), captured.title());
        assertEquals(req.getContent(), captured.content());
        assertEquals(req.getBusinessKey(), captured.businessKey());
    }

    @Test
    void oaSnapshotCopiesEveryFieldWithUtf8BudgetsBeforeCommit() {
        enable();
        begin();
        String longText = "中文😀".repeat(200);
        OaCard original = new OaCard(OaStatus.REJECTED, longText, longText, longText, longText,
            java.time.Instant.parse("2026-11-02T18:34:56Z"));
        req.setOaCard(original);
        req.setUrl("https://example.test/task?id=1&taskId=2");
        api.sendBpmMessage(req);
        verifyNoInteractions(publisher);
        assertSame(original, req.getOaCard());
        req.setOaCard(new OaCard(OaStatus.APPROVED, "已修改", null, null, null));
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        DingtalkMessageEvent captured = (DingtalkMessageEvent) event.getValue();
        OaCard snapshot = captured.oaCard();
        assertNotSame(original, snapshot);
        assertEquals(OaStatus.REJECTED, snapshot.status());
        assertEquals(original.dueTime(), snapshot.dueTime());
        assertTruncated(longText, snapshot.processName(), 128);
        assertTruncated(longText, snapshot.taskName(), 128);
        assertTruncated(longText, snapshot.submitter(), 96);
        assertTruncated(longText, snapshot.reason(), 192);
        assertEquals(longText, original.reason());
        assertEquals(req.getUrl(), captured.url());
    }

    @Test
    void completionSnapshotPreservesExactOaLimitsAndUnsafeTextForSendValidation() {
        enable();
        OaCard original = new OaCard(OaStatus.PENDING, "😀".repeat(32), "a".repeat(128),
                "中".repeat(32), "x".repeat(191) + "\u0001", java.time.Instant.parse("2026-11-02T18:34:56Z"));
        req.setOaCard(original);
        api.sendBpmMessageAfterCompletion(req);
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(event.capture());
        OaCard snapshot = ((DingtalkMessageEvent) event.getValue()).oaCard();
        assertNotSame(original, snapshot);
        assertEquals(original, snapshot);
    }

    @Test
    void rollbackNeverDispatches() {
        enable();
        begin();
        api.sendBpmMessage(req);
        TransactionSynchronizationManager.getSynchronizations().get(0)
                .afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verifyNoInteractions(publisher);
    }

    @Test
    void afterCompletionDispatchesWithoutRegisteringAnotherCallback() {
        enable();
        begin();
        api.sendBpmMessageAfterCompletion(req);
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    void completionWorksWhenSynchronizationAlreadyCleared() {
        enable();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        api.sendBpmMessageAfterCompletion(req);
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    void activeTransactionWithoutSynchronizationDoesNotSendEarly() {
        enable();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        api.sendBpmMessage(req);
        verifyNoInteractions(publisher);
    }

    @Test
    void dispatchRejectionNeverEscapesEitherEntrypointOrCommitCallback() {
        enable();
        doThrow(new TaskRejectedException("敏感原文")).when(publisher).publishEvent(any(Object.class));
        assertDoesNotThrow(() -> api.sendBpmMessage(req));
        assertDoesNotThrow(() -> api.sendBpmMessageAfterCompletion(req));
        begin();
        api.sendBpmMessage(req);
        assertDoesNotThrow(() -> TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit());
    }

    @Test
    void otherTenantDoesNotUseDefaultClient() {
        enable();
        TenantContextHolder.setTenantId(2L);
        api.sendBpmMessage(req);
        verifyNoInteractions(publisher);
    }

    @Test
    void missingCorpOrIgnoredTenantSkips() {
        enable();
        properties.getClientCorpIds().clear();
        api.sendBpmMessage(req);
        properties.getClientCorpIds().put("1:7", "ding-test");
        TenantContextHolder.setIgnore(true);
        api.sendBpmMessage(req);
        TenantContextHolder.clear();
        api.sendBpmMessageAfterCompletion(req);
        verifyNoInteractions(publisher);
    }

    @Test
    void diagnosticIdsOnlyExposeRecognizedBpmIdentifiers() {
        assertEquals("taskId=task-2 processInstanceId=proc-1",
                DingtalkMessageEvent.diagnosticIds("bpm:assigned:proc-1:task-2:10"));
        assertEquals("taskId=task-2 processInstanceId=proc-1",
                DingtalkMessageEvent.diagnosticIds("bpm:timeout:proc-1:task-2:10:123"));
        assertEquals("taskId=null processInstanceId=proc-1",
                DingtalkMessageEvent.diagnosticIds("bpm:approve:proc-1:10"));
        assertEquals("taskId=null processInstanceId=null", DingtalkMessageEvent.diagnosticIds(null));
        assertEquals("taskId=null processInstanceId=null",
                DingtalkMessageEvent.diagnosticIds("bpm:assigned:敏感正文\n:secret:10"));
    }

    @Test
    void skipDiagnosticsAreCorrelatedAndDoNotExposePayloadOrException() {
        Logger logger = (Logger) LoggerFactory.getLogger(DingtalkMessageApiImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            req.setBusinessKey("bpm:assigned:proc-1:task-2:10");
            req.setContent("禁止输出正文");
            api.sendBpmMessage(req);
            enable();
            properties.getClientCorpIds().clear();
            api.sendBpmMessage(req);
            TenantContextHolder.setIgnore(true);
            api.sendBpmMessage(req);
            TenantContextHolder.clear();
            api.sendBpmMessage(req);
            TenantContextHolder.setTenantId(1L);
            properties.getClientCorpIds().put("1:7", "ding-test");
            doThrow(new TaskRejectedException("禁止输出异常原文")).when(publisher).publishEvent(any(Object.class));
            api.sendBpmMessage(req);
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .collect(java.util.stream.Collectors.joining("\n"));
            for (String reason : new String[]{"BPM_CLIENT_UNCONFIGURED", "CORP_CONFIG_FAILED",
                    "TENANT_IGNORED", "TENANT_MISSING", "EVENT_PUBLISH_FAILED"}) {
                assertTrue(logs.contains("reason=" + reason), reason);
            }
            assertTrue(logs.contains("tenantId=1 taskId=task-2 processInstanceId=proc-1 assignee=10 clientId=7"));
            assertFalse(logs.contains("禁止输出"));
            assertFalse(logs.contains("ding-test"));
            assertTrue(appender.list.stream().allMatch(event -> event.getThrowableProxy() == null));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}