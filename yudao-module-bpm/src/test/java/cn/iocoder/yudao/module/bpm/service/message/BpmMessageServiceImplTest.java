package cn.iocoder.yudao.module.bpm.service.message;

import cn.iocoder.yudao.framework.web.config.WebProperties;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenProcessInstanceApproveReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenProcessInstanceRejectReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskCreatedReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskTimeoutReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.DingtalkMessageApi;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.api.sms.SmsSendApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 四类通知及通道故障隔离测试，不依赖数据库和真实钉钉服务。 */
class BpmMessageServiceImplTest {

    private static final String PROCESS_ID = "process-1";
    private static final String TASK_ID = "task-2";
    private static final java.time.Instant DUE = java.time.Instant.parse("2026-11-02T18:34:56Z");
    private static final String DETAIL_URL = "https://admin.example.test/console/bpm/process-instance/detail?id=process-1";

    private final BpmMessageServiceImpl service = new BpmMessageServiceImpl();
    private SmsSendApi smsSendApi;
    private DingtalkMessageApi dingtalkMessageApi;
    private WebProperties webProperties;

    enum Event {
        APPROVE, REJECT, ASSIGNED, TIMEOUT
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void transferAssignmentSnapshotsMetadataAndPreservesReturnedBudget(boolean returned) {
        var dto = new BpmMessageSendWhenTaskCreatedReqDTO();
        dto.setProcessInstanceId(PROCESS_ID); dto.setTaskId(TASK_ID);
        dto.setProcessInstanceName("流程"); dto.setTaskName("任务");
        dto.setAssigneeUserId(22L); dto.setStartUserNickname("提交人");
        dto.setTransferActor("原处理人".repeat(30));
        dto.setTransferTarget("<img src=x onerror=alert(1)>目标人");
        dto.setTransferReason("交接说明".repeat(100));
        dto.setReturned(returned); dto.setReturnCount(Long.MAX_VALUE);
        dto.setReturner("审核人".repeat(50)); dto.setReturnReason("退回原因".repeat(100));
        service.sendMessageWhenTaskAssigned(dto);
        var message = captureMessage(Event.ASSIGNED);
        assertTrue(message.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512);
        assertTrue(message.getContent().contains("转办："));
        assertFalse(message.getContent().contains("onerror"));
        assertEquals(returned ? DingtalkMessageSendReqDTO.OaStatus.RETURNED : DingtalkMessageSendReqDTO.OaStatus.PENDING,
                message.getOaCard().status());
        assertTrue(message.getOaCard().transferText().contains("交接说明"));
    }

    @BeforeEach
    void setUp() {
        smsSendApi = mock(SmsSendApi.class);
        dingtalkMessageApi = mock(DingtalkMessageApi.class);
        webProperties = new WebProperties();
        WebProperties.Ui ui = new WebProperties.Ui();
        ui.setUrl("https://admin.example.test/console");
        webProperties.setAdminUi(ui);
        ReflectionTestUtils.setField(service, "smsSendApi", smsSendApi);
        ReflectionTestUtils.setField(service, "dingtalkMessageApi", dingtalkMessageApi);
        ReflectionTestUtils.setField(service, "webProperties", webProperties);
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void shouldSendFourEventsToCorrectRecipientWithContentAndDedicatedEntry(Event event) {
        send(event);

        DingtalkMessageSendReqDTO message = captureMessage(event);
        assertEquals(detailUrl(event), message.getUrl());
        assertTrue(message.getContent().contains("采购申请"));
        assertTrue(message.getBusinessKey().contains(PROCESS_ID));
        if (event == Event.ASSIGNED || event == Event.TIMEOUT) {
            assertTrue(message.getContent().startsWith("到期时间：2026-11-03 02:34:56\n"));
        } else {
            assertFalse(message.getContent().contains("到期时间"));
        }
        verify(smsSendApi).sendSingleSmsToAdmin(any());
        switch (event) {
            case APPROVE -> {
                assertEquals(11L, message.getUserId());
                assertEquals("流程审批通过", message.getTitle());
                assertTrue(message.getContent().contains("您发起的流程"));
                assertTrue(message.getContent().contains("已审批通过"));
                assertEquals("bpm:approve:process-1:11", message.getBusinessKey());
            }
            case REJECT -> {
                assertEquals(11L, message.getUserId());
                assertEquals("流程审批拒绝", message.getTitle());
                assertTrue(message.getContent().contains("您发起的流程"));
                assertTrue(message.getContent().contains("拒绝原因：预算不足"));
                assertEquals("bpm:reject:process-1:11", message.getBusinessKey());
            }
            case ASSIGNED -> {
                assertEquals(22L, message.getUserId());
                assertEquals("您有新的待办任务", message.getTitle());
                assertTrue(message.getContent().contains("部门审批"));
                assertTrue(message.getContent().contains("提交人：张三"));
                assertEquals("bpm:assigned:process-1:task-2:22", message.getBusinessKey());
            }
            case TIMEOUT -> {
                assertEquals(22L, message.getUserId());
                assertEquals("任务审批超时提醒", message.getTitle());
                assertTrue(message.getContent().contains("部门审批"));
                assertTrue(message.getContent().contains("审批已超时"));
                assertTrue(message.getBusinessKey().matches("bpm:timeout:process-1:task-2:22:[0-9]+"));
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void shouldProvideExplicitOaMetadataWithoutParsingContent(Event event) {
        send(event);
        var card = captureMessage(event).getOaCard();
        assertNotNull(card);
        assertEquals("采购申请", card.processName());
        boolean todo = event == Event.ASSIGNED || event == Event.TIMEOUT;
        assertEquals(todo ? DUE : null, card.dueTime());
        switch (event) {
            case ASSIGNED -> {
                assertEquals("PENDING", card.status().name());
                assertEquals("1677FF", card.status().getColor());
                assertEquals("部门审批", card.taskName());
                assertEquals("张三", card.submitter());
            }
            case TIMEOUT -> {
                assertEquals("TIMEOUT", card.status().name());
                assertEquals("FAAD14", card.status().getColor());
                assertEquals("部门审批", card.taskName());
                assertNull(card.submitter());
            }
            case APPROVE -> {
                assertEquals("APPROVED", card.status().name());
                assertEquals("52C41A", card.status().getColor());
                assertNull(card.taskName());
            }
            case REJECT -> {
                assertEquals("REJECTED", card.status().name());
                assertEquals("F5222D", card.status().getColor());
                assertEquals("预算不足", card.reason());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"AI搭配方案输出", "页面制作", "修图成果审核"})
    void shouldKeepSpecificTaskNameInOaMetadata(String taskName) {
        var request = new BpmMessageSendWhenTaskCreatedReqDTO();
        request.setProcessInstanceId(PROCESS_ID);
        request.setProcessInstanceName("服装上新");
        request.setTaskId(TASK_ID);
        request.setTaskName(taskName);
        request.setAssigneeUserId(22L);
        request.setStartUserNickname("李四");
        service.sendMessageWhenTaskAssigned(request);
        var message = captureMessage(Event.ASSIGNED);
        assertEquals(taskName, message.getOaCard().taskName());
        assertEquals("您有新的待办任务", message.getTitle());
        assertNull(message.getOaCard().dueTime());
        assertTrue(message.getContent().startsWith("到期时间：未设置\n"));
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void shouldStillSendDingtalkWhenSmsFailsOrIsNotConfigured(Event event) {
        doThrow(new IllegalStateException("短信模板未配置"))
                .when(smsSendApi).sendSingleSmsToAdmin(any());

        assertDoesNotThrow(() -> send(event));

        assertEquals(detailUrl(event), captureMessage(event).getUrl());
    }

    @org.junit.jupiter.api.Test
    void timeoutWithoutDueDateKeepsUnsetInCompatibilityContent() {
        var request = new BpmMessageSendWhenTaskTimeoutReqDTO()
                .setProcessInstanceId(PROCESS_ID).setTaskId(TASK_ID).setAssigneeUserId(22L);
        service.sendMessageWhenTaskTimeout(request);
        var message = captureMessage(Event.TIMEOUT);
        assertNull(message.getOaCard().dueTime());
        assertTrue(message.getContent().startsWith("到期时间：未设置\n"));
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void shouldNotPropagateDingtalkFailure(Event event) {
        // 下游异常及其原因不得影响审批，也不得被服务输出到日志。
        RuntimeException failure = new IllegalStateException("敏感异常消息", new RuntimeException("敏感原因"));
        if (event == Event.ASSIGNED) {
            doThrow(failure).when(dingtalkMessageApi).sendBpmMessageAfterCompletion(any());
        } else {
            doThrow(failure).when(dingtalkMessageApi).sendBpmMessage(any());
        }

        assertDoesNotThrow(() -> send(event));

        verify(smsSendApi).sendSingleSmsToAdmin(any());
        captureMessage(event);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://admin.example.test/console", "https://admin.example.test/console/",
            "https://admin.example.test/console///"})
    void shouldJoinConfiguredAdminUiUrlWithoutDuplicateSlashes(String baseUrl) {
        webProperties.getAdminUi().setUrl(baseUrl);

        send(Event.APPROVE);

        assertEquals(DETAIL_URL, captureMessage(Event.APPROVE).getUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"流程 1&other=2", "process#1"})
    void shouldEncodeProcessInstanceIdAsSingleQueryParameter(String processInstanceId) {
        BpmMessageSendWhenProcessInstanceApproveReqDTO request = new BpmMessageSendWhenProcessInstanceApproveReqDTO();
        request.setProcessInstanceId(processInstanceId);
        request.setProcessInstanceName("采购申请");
        request.setStartUserId(11L);

        service.sendMessageWhenProcessInstanceApprove(request);

        String url = captureMessage(Event.APPROVE).getUrl();
        assertFalse(url.contains("&other="));
        assertFalse(url.contains("#"));
        assertFalse(url.contains(" "));
        assertTrue(url.endsWith(processInstanceId.contains("&")
                ? "%E6%B5%81%E7%A8%8B%201%26other%3D2" : "process%231"));
    }

    private String detailUrl(Event event) {
        return event == Event.ASSIGNED || event == Event.TIMEOUT
            ? "https://admin.example.test/console/bpm/task/todo?processInstanceId=process-1&taskId=task-2"
            : DETAIL_URL;
    }

    @ParameterizedTest
    @ValueSource(strings = {"task&other=2", "task#1"})
    void shouldEncodeTaskId(String taskId) {
        var request = new BpmMessageSendWhenTaskCreatedReqDTO();
        request.setProcessInstanceId(PROCESS_ID);
        request.setTaskId(taskId);
        request.setAssigneeUserId(22L);
        service.sendMessageWhenTaskAssigned(request);
        String url = captureMessage(Event.ASSIGNED).getUrl();
        assertTrue(url.contains("&taskId="));
        assertFalse(url.contains("&other="));
        assertFalse(url.contains("#"));
    }

    private DingtalkMessageSendReqDTO captureMessage(Event event) {
        ArgumentCaptor<DingtalkMessageSendReqDTO> captor = ArgumentCaptor.forClass(DingtalkMessageSendReqDTO.class);
        if (event == Event.ASSIGNED) {
            verify(dingtalkMessageApi).sendBpmMessageAfterCompletion(captor.capture());
            verify(dingtalkMessageApi, never()).sendBpmMessage(any());
        } else {
            verify(dingtalkMessageApi).sendBpmMessage(captor.capture());
            verify(dingtalkMessageApi, never()).sendBpmMessageAfterCompletion(any());
        }
        return captor.getValue();
    }

    @Test void returnedTaskUsesExplicitMetadataAndSafeFallbackWithoutChangingRecipientOrNavigation() {
        var request = new BpmMessageSendWhenTaskCreatedReqDTO();
        request.setProcessInstanceId(PROCESS_ID);
        request.setProcessInstanceName("采购申请");
        request.setTaskId(TASK_ID);
        request.setTaskName("部门审批");
        request.setStartUserId(11L);
        request.setStartUserNickname("张三");
        request.setAssigneeUserId(22L);
        request.setDueTime(DUE);
        request.setReturned(true);
        request.setReturnCount(3L);
        request.setReturner("<b>李四</b>");
        request.setReturnReason("<script>隐藏</script><p>修改图片😀</p>".repeat(100));
        service.sendMessageWhenTaskAssigned(request);
        var message = captureMessage(Event.ASSIGNED);
        assertEquals("RETURNED", message.getOaCard().status().name());
        assertEquals(3L, message.getOaCard().returnCount());
        assertTrue(message.getContent().startsWith("累计退回 3 次"));
        assertEquals("李四", message.getOaCard().returner());
        assertEquals(DUE, message.getOaCard().dueTime());
        assertEquals(22L, message.getUserId());
        assertEquals(detailUrl(Event.ASSIGNED), message.getUrl());
        assertTrue(message.getContent().contains("修改后重新提交"));
        assertTrue(message.getContent().contains("到期时间："));
        assertFalse(message.getContent().contains("<script>"));
        assertFalse(message.getOaCard().reason().contains("隐藏"));
        assertTrue(message.getOaCard().reason().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 192);
        assertTrue(message.getContent().contains("退回原因：" + message.getOaCard().reason() + "\n退回人：李四"));
        assertTrue(message.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @ValueSource(longs = {0L, 3L, Long.MAX_VALUE})
    void returnedContentReservesCriticalFieldsWithinUtf8Budget(Long count) {
        var request = new BpmMessageSendWhenTaskCreatedReqDTO();
        request.setProcessInstanceId(PROCESS_ID);
        request.setTaskId(TASK_ID);
        request.setAssigneeUserId(22L);
        request.setReturned(true);
        request.setReturnCount(count);
        request.setDueTime(DUE);
        request.setReturner("<b>退回人😀</b>".repeat(100));
        request.setReturnReason("<script>隐藏</script><p>修改图片😀</p>".repeat(100));
        request.setProcessInstanceName("超长流程😀".repeat(100));
        request.setTaskName("超长任务😀".repeat(100));

        service.sendMessageWhenTaskAssigned(request);

        var message = captureMessage(Event.ASSIGNED);
        var card = message.getOaCard();
        String content = message.getContent();
        String expectedCount = count == null || count <= 0 ? "累计退回次数：未记录"
            : "累计退回 " + count + " 次";
        assertTrue(content.startsWith(expectedCount + "\n到期时间：" + card.dueTimeText() + "\n"));
        assertEquals(content.indexOf(expectedCount), content.lastIndexOf(expectedCount));
        assertTrue(content.contains("任务已退回，请修改后重新提交。"));
        assertTrue(content.contains("退回原因：" + card.reason() + "\n退回人：退回人😀"));
        assertFalse(content.contains("隐藏"));
        assertFalse(content.contains("<"));
        assertFalse(content.contains("\uFFFD"));
        assertTrue(content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 512);
        assertEquals(content, new String(content.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(count, card.returnCount());
        assertEquals(22L, message.getUserId());
        assertEquals(detailUrl(Event.ASSIGNED), message.getUrl());
    }

    private void send(Event event) {
        switch (event) {
            case APPROVE -> {
                BpmMessageSendWhenProcessInstanceApproveReqDTO request = new BpmMessageSendWhenProcessInstanceApproveReqDTO();
                request.setProcessInstanceId(PROCESS_ID);
                request.setProcessInstanceName("采购申请");
                request.setStartUserId(11L);
                service.sendMessageWhenProcessInstanceApprove(request);
            }
            case REJECT -> {
                BpmMessageSendWhenProcessInstanceRejectReqDTO request = new BpmMessageSendWhenProcessInstanceRejectReqDTO();
                request.setProcessInstanceId(PROCESS_ID);
                request.setProcessInstanceName("采购申请");
                request.setStartUserId(11L);
                request.setReason("预算不足");
                service.sendMessageWhenProcessInstanceReject(request);
            }
            case ASSIGNED -> {
                BpmMessageSendWhenTaskCreatedReqDTO request = new BpmMessageSendWhenTaskCreatedReqDTO();
                request.setProcessInstanceId(PROCESS_ID);
                request.setProcessInstanceName("采购申请");
                request.setTaskId(TASK_ID);
                request.setTaskName("部门审批");
                request.setStartUserId(11L);
                request.setStartUserNickname("张三");
                request.setAssigneeUserId(22L);
                request.setDueTime(DUE);
                service.sendMessageWhenTaskAssigned(request);
            }
            case TIMEOUT -> {
                BpmMessageSendWhenTaskTimeoutReqDTO request = new BpmMessageSendWhenTaskTimeoutReqDTO();
                request.setProcessInstanceId(PROCESS_ID);
                request.setProcessInstanceName("采购申请");
                request.setTaskId(TASK_ID);
                request.setTaskName("部门审批");
                request.setAssigneeUserId(22L);
                request.setDueTime(DUE);
                service.sendMessageWhenTaskTimeout(request);
            }
        }
    }
}