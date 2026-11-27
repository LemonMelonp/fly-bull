package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaCard;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaStatus;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkMessageLogDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkUserBindDO;
import cn.iocoder.yudao.module.system.dal.dataobject.social.SocialClientDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.DingtalkMessageLogMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.DingtalkUserBindMapper;
import cn.iocoder.yudao.module.system.dal.mysql.social.SocialClientMapper;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 无真实凭据、无网络调用的单人通知安全测试。 */
class DingtalkMessageServiceTest {
    private SocialClientMapper clients;
    private DingtalkUserBindMapper binds;
    private AdminUserService users;
    private DingtalkApiClient api;
    private DingtalkApiClient.Session session;
    private DingtalkMessageLogMapper logs;
    private DingtalkMessageService service;
    private DingtalkProperties properties;
    private SocialClientDO client;
    private AdminUserDO user;
    private DingtalkUserBindDO bind;
    private DingtalkMessageSendReqDTO req;

    @BeforeEach
    void setup() {
        TenantContextHolder.setTenantId(1L);
        clients = mock(SocialClientMapper.class);
        binds = mock(DingtalkUserBindMapper.class);
        users = mock(AdminUserService.class);
        api = mock(DingtalkApiClient.class);
        session = mock(DingtalkApiClient.Session.class);
        logs = mock(DingtalkMessageLogMapper.class);
        properties = new DingtalkProperties();
        properties.getClientCorpIds().put("1:7", "ding-test");
        properties.getDefaultClients().put(1L, 7L);
        DingtalkProperties.Client configured = new DingtalkProperties.Client();
        configured.setAppKey("配置测试应用");
        configured.setAppSecret("配置测试密钥");
        configured.setAgentId("123");
        properties.getClients().put("1:7", configured);
        service = new DingtalkMessageService(clients, binds, users, api, properties, logs);
        client = new SocialClientDO();
        client.setId(7L);
        client.setTenantId(1L);
        client.setSocialType(20);
        client.setUserType(2);
        client.setStatus(0);
        client.setClientId("测试应用");
        client.setClientSecret("测试凭据");
        client.setAgentId("123");
        when(clients.selectById(7L)).thenReturn(client);
        user = new AdminUserDO();
        user.setId(10L);
        user.setTenantId(1L);
        user.setStatus(0);
        when(users.getUser(10L)).thenReturn(user);
        bind = new DingtalkUserBindDO();
        bind.setTenantId(1L);
        bind.setCorpId("ding-test");
        bind.setUserId(10L);
        bind.setDingtalkUserid("single-user");
        when(binds.findLocal("ding-test", 10L)).thenReturn(bind);
        when(api.open(any(SocialClientDO.class), eq("ding-test"))).thenReturn(session);
        when(session.call(anyString(), any())).thenReturn(JSONUtil.createObj().set("task_id", 99L));
        doAnswer(invocation -> {
            ((DingtalkMessageLogDO) invocation.getArgument(0)).setId(88L);
            return 1;
        }).when(logs).insert(any(DingtalkMessageLogDO.class));
        req = new DingtalkMessageSendReqDTO(10L, "审批通知", "请处理审批", "https://example.test/task", "task:1");
    }

    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
        TransactionSynchronizationManager.clear();
    }

    private DingtalkMessageLogDO send() {
        return service.send(7L, "ding-test", req);
    }

    @ParameterizedTest
    @EnumSource(value = OaStatus.class, names = {"PENDING", "RETURNED"})
    void transferCardKeepsReturnPriorityRichActionCardAndSafeImmutableMetadata(OaStatus status) {
        var card = new OaCard(status, "流程", "任务", "提交人", "退回原因", null, "审核人", 3L,
                "原处理人", "<img src=x onerror=alert(1)>目标人", "<b>交接说明</b><script>隐藏</script>");
        req.setOaCard(card);
        assertEquals(1, send().getStatus());
        var capture = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(anyString(), capture.capture());
        var msg = capture.getValue().getJSONObject("msg");
        assertTrue(msg.toString().getBytes(StandardCharsets.UTF_8).length <= 2048);
        assertEquals("action_card", msg.getStr("msgtype"));
        var actionCard = msg.getJSONObject("action_card");
        assertEquals("立即处理", actionCard.getStr("single_title"));
        String md = actionCard.getStr("markdown");
        assertTrue(md.startsWith("### <font color=\"#" + (status == OaStatus.RETURNED ? "FA8C16" : "1677FF") + "\">"));
        assertTrue(md.contains(status == OaStatus.RETURNED ? "第3次退回" : "转办待处理"));
        assertTrue(md.contains("转办信息　<font color=\"#1677FF\">原处理人 → 目标人；说明：交接说明</font>"));
        assertTrue(md.contains("\n\n---\n\n"));
        assertFalse(msg.toString().contains("onerror"));
        assertFalse(msg.toString().contains("隐藏"));
    }

    @ParameterizedTest
    @EnumSource(value = OaStatus.class, names = {"PENDING", "RETURNED"})
    void bpmSnapshotThroughWorkerSendsStyledActionCardWithPcWrapper(OaStatus status) {
        properties.getBpmClients().put(1L, 7L);
        var publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        var messageApi = new cn.iocoder.yudao.module.system.api.dingtalk.DingtalkMessageApiImpl(properties, publisher);
        var due = Instant.parse("2026-11-02T18:34:56Z");
        req.setBusinessKey("bpm:assigned:process-1:task-2:10");
        req.setTitle("您有新的待办任务");
        req.setOaCard(new OaCard(status, "上新", "修图", "提交人",
                status == OaStatus.RETURNED ? "<p>请修改</p><script>隐藏</script>" : null,
                due, status == OaStatus.RETURNED ? "审核人" : null,
                status == OaStatus.RETURNED ? 3L : null));
        messageApi.sendBpmMessageAfterCompletion(req);
        var eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(eventCaptor.capture());
        var event = (DingtalkMessageEvent) eventCaptor.getValue();
        // 发布后修改原 DTO，异步处理仍必须使用不可变快照。
        req.setOaCard(null);
        TenantContextHolder.setTenantId(2L);
        new DingtalkMessageWorker(service).onMessage(event);
        assertEquals(2L, TenantContextHolder.getTenantId());
        var payload = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(eq("/topapi/message/corpconversation/asyncsend_v2"), payload.capture());
        var message = payload.getValue().getJSONObject("msg");
        assertEquals("action_card", message.getStr("msgtype"));
        var actionCard = message.getJSONObject("action_card");
        assertEquals("您有新的待办任务", actionCard.getStr("title"));
        assertEquals("立即处理", actionCard.getStr("single_title"));
        assertEquals("dingtalk://dingtalkclient/page/link?url=https%3A%2F%2Fexample.test%2Ftask&pc_slide=false",
                actionCard.getStr("single_url"));
        String md = actionCard.getStr("markdown");
        assertTrue(md.startsWith("### <font color=\"#" + status.getColor() + "\">" + status.getMarker()));
        assertTrue(md.contains("<font color=\"#8C8C8C\">所属流程：上新</font>"));
        assertTrue(md.contains("当前任务　<font color=\"#FF5000\">修图</font>"));
        assertTrue(md.contains("到期时间　<font color=\"#FF5000\">2026-11-03 02:34:56 "));
        if (status == OaStatus.RETURNED) {
            assertTrue(md.contains("第3次退回"));
            assertTrue(md.contains("退回人员　审核人"));
            assertTrue(md.contains("退回原因　<font color=\"#FF5000\">请修改</font>"));
            assertFalse(md.contains("隐藏"));
            assertEquals(3L, event.oaCard().returnCount());
        }
        var record = ArgumentCaptor.forClass(DingtalkMessageLogDO.class);
        verify(logs).insert(record.capture());
        assertEquals(1, record.getValue().getStatus());
    }

    @Test
    void manualWithoutApplicationParametersUsesConfigurationOnly() throws Exception {
        client.setClientId(null);
        client.setClientSecret(null);
        client.setAgentId("999");
        DingtalkMessageLogDO result = service.sendManual(null, null, req);
        assertEquals(1, result.getStatus());
        ArgumentCaptor<SocialClientDO> memory = ArgumentCaptor.forClass(SocialClientDO.class);
        verify(api).open(memory.capture(), eq("ding-test"));
        assertNotSame(client, memory.getValue());
        assertEquals("配置测试应用", memory.getValue().getClientId());
        assertEquals("配置测试密钥", memory.getValue().getClientSecret());
        assertEquals("123", memory.getValue().getAgentId());
        String json = new ObjectMapper().writeValueAsString(result);
        assertFalse(json.contains("配置测试密钥"));
        assertFalse(properties.toString().contains("配置测试密钥"));
        assertNull(client.getClientSecret());
    }

    @Test
    void missingConfigurationNeverFallsBackToDatabase() {
        properties.getClients().clear();
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void manualRejectsMismatchedLegacyParametersAndMissingDefault() {
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.sendManual(8L, null, req));
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.sendManual(null, "other", req));
        properties.getDefaultClients().clear();
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.sendManual(7L, "ding-test", req));
        verifyNoInteractions(api, logs);
    }

    @Test
    void successOnlySpecifiesOneUserAndRecordsAcceptance() {
        DingtalkMessageLogDO result = send();
        assertEquals(1, result.getStatus());
        assertEquals(99L, result.getTaskId());
        assertEquals(88L, result.getId());
        assertEquals(1L, result.getTenantId());
        ArgumentCaptor<JSONObject> body = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(eq("/topapi/message/corpconversation/asyncsend_v2"), body.capture());
        assertEquals(3, body.getValue().size());
        assertEquals(123L, body.getValue().getLong("agent_id"));
        assertEquals("single-user", body.getValue().getStr("userid_list"));
        assertFalse(body.getValue().containsKey("to_all_user"));
        assertFalse(body.getValue().containsKey("dept_id_list"));
        JSONObject msg = body.getValue().getJSONObject("msg");
        assertEquals("markdown", msg.getStr("msgtype"));
        assertEquals("审批通知", msg.getJSONObject("markdown").getStr("title"));
        assertTrue(msg.getJSONObject("markdown").getStr("text")
            .contains("[查看审批详情](https://example.test/task)"));
        assertFalse(msg.containsKey("link"));
        verify(logs).updateById(result);
    }

    @Test
    void emptyUrlUsesText() {
        req.setUrl(null);
        assertEquals(1, send().getStatus());
        ArgumentCaptor<JSONObject> body = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(anyString(), body.capture());
        assertEquals("text", body.getValue().getJSONObject("msg").getStr("msgtype"));
        assertEquals("审批通知\n请处理审批", body.getValue().getJSONObject("msg")
            .getJSONObject("text").getStr("content"));
    }

    @Test
    void todoUsesEnterpriseSingleActionCardWithoutChangingRecipient() {
        req.setBusinessKey("bpm:assigned:p1:t1:10");
        req.setContent("流程：上新\n任务：审核\n提交人：[伪链接](https://evil.test)");
        assertEquals(1, send().getStatus());
        ArgumentCaptor<JSONObject> body = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(eq("/topapi/message/corpconversation/asyncsend_v2"), body.capture());
        assertEquals("single-user", body.getValue().getStr("userid_list"));
        assertEquals(3, body.getValue().size());
        JSONObject message = body.getValue().getJSONObject("msg");
        assertEquals("action_card", message.getStr("msgtype"));
        JSONObject card = message.getJSONObject("action_card");
        assertEquals(4, card.size());
        assertEquals("查看待办", card.getStr("single_title"));
        assertEquals(req.getUrl(), card.getStr("single_url"));
        assertTrue(card.getStr("markdown").startsWith("### 审批通知\n\n"));
        assertTrue(card.getStr("markdown").contains("任务：审核\n\n提交人：\\[伪链接\\]"));
    }

    @Test
    void legacyTimeoutAndResultMessagesKeepOriginalFormats() {
        for (String key : new String[]{"bpm:timeout:p1:t1:10:123", "bpm:approve:p1:10", "bpm:reject:p1:10"}) {
            clearInvocations(session);
            req.setBusinessKey(key);
            assertEquals(1, send().getStatus());
                JSONObject message = sentMessage();
                String type = key.contains("timeout") ? "action_card" : "markdown";
                assertEquals(type, message.getStr("msgtype"));
                assertEquals("审批通知", message.getJSONObject(type).getStr("title"));
                assertTrue(message.getJSONObject(type).getStr(type.equals("action_card") ? "markdown" : "text")
                    .startsWith("### 审批通知\n\n"));
        }
    }

    private JSONObject sentMessage() {
        ArgumentCaptor<JSONObject> body = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(eq("/topapi/message/corpconversation/asyncsend_v2"), body.capture());
        assertEquals(3, body.getValue().size());
        assertEquals("single-user", body.getValue().getStr("userid_list"));
        JSONObject message = body.getValue().getJSONObject("msg");
        assertTrue(message.toString().getBytes(StandardCharsets.UTF_8).length <= 2048);
        return message;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://example.test/a(b)?q=+&x=%20%25%2F&next=a=b#part?x=1&y=2",
            "https://example.test/路径?q=中文+测试&encoded=%E4%B8%AD%20#片段/详情?x=一&y=二",
            "https://example.test/task?q=[a],!$'()*;:@/?&encoded=%23&pc_slide=true#hash+%23"
    })
    void oaPcUrlRoundTripsOriginalAsciiWithoutChangingDtoOrLog(String url) {
        req.setUrl(url);
        req.setOaCard(new OaCard(OaStatus.APPROVED, "流程", null, null, null));
        DingtalkMessageLogDO log = send();
        assertEquals(1, log.getStatus());
        assertEquals(url, req.getUrl());
        assertEquals(url, log.getUrl());
        JSONObject message = sentMessage();
        assertEquals("action_card", message.getStr("msgtype"));
        JSONObject actionCard = message.getJSONObject("action_card");
        assertEquals("查看详情", actionCard.getStr("single_title"));
        String ascii = URI.create(url).toASCIIString();
        String singleUrl = actionCard.getStr("single_url");
        assertTrue(singleUrl.length() <= 500);
        URI wrapper = URI.create(singleUrl);
        assertEquals("dingtalk", wrapper.getScheme());
        assertEquals("dingtalkclient", wrapper.getHost());
        assertEquals("/page/link", wrapper.getPath());
        assertNull(wrapper.getRawFragment());
        String[] params = wrapper.getRawQuery().split("&");
        assertEquals(2, params.length);
        assertEquals("pc_slide=false", params[1]);
        assertTrue(params[0].startsWith("url="));
        String encoded = params[0].substring(4);
        assertFalse(encoded.contains("+"));
        assertTrue(encoded.contains("%25"));
        assertEquals(ascii, URLDecoder.decode(encoded, StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "dingtalk://dingtalkclient/page/link?url=https%3A%2F%2Fexample.test&pc_slide=false",
            "javascript:alert(1)", "data:text/html,test", "file:///tmp/task",
            "https://user:pass@example.test/task", "//example.test/task"
    })
    void oaRejectsUnsafeInputBeforePcWrapping(String url) {
        req.setUrl(url);
        req.setOaCard(new OaCard(OaStatus.APPROVED, "流程", null, null, null));
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api, session);
    }

    @Test
    void oaPcWrappingOverSingleUrlOrByteBudgetFallsBackWithoutChangingOriginalUrl() {
        String url = "https://example.test/task?q=" + "%20".repeat(130) + "#original";
        req.setUrl(url);
        req.setOaCard(new OaCard(OaStatus.APPROVED, "流程", null, null, null));
        JSONObject wrapped = DingtalkMessageService.oaMessage(req);
        assertTrue(wrapped.getByPath("action_card.single_url", String.class).length() > 500);
        DingtalkMessageLogDO log = send();
        assertEquals(1, log.getStatus());
        assertEquals(url, req.getUrl());
        assertEquals(url, log.getUrl());
        JSONObject message = sentMessage();
        assertEquals("markdown", message.getStr("msgtype"));
        assertTrue(message.getJSONObject("markdown").getStr("text")
                .endsWith("[查看审批详情](" + url + ")"));
        assertFalse(message.toString().contains("dingtalk://"));

        // 当 single_url 未超 500 字符但大量转义字段令整包超过 2048 字节时，同样安全回退 Markdown。
        clearInvocations(session);
        String mediumUrl = "https://example.test/task?q=" + "a".repeat(380);
        req.setUrl(mediumUrl);
        req.setOaCard(new OaCard(OaStatus.RETURNED, "&".repeat(128), "&".repeat(128), "&".repeat(96),
                "&".repeat(192), Instant.parse("2026-11-02T18:34:56Z"), "&".repeat(96), 9L,
                "原处理人", "目标处理人", "转办说明"));
        JSONObject heavy = DingtalkMessageService.oaMessage(req, Instant.parse("2026-11-01T18:34:56Z"));
        assertTrue(heavy.getByPath("action_card.single_url", String.class).length() <= 500);
        assertTrue(heavy.toString().getBytes(StandardCharsets.UTF_8).length > 2048);
        assertEquals(1, send().getStatus());
        JSONObject fallbackMsg = sentMessage();
        assertEquals("markdown", fallbackMsg.getStr("msgtype"));
        assertTrue(fallbackMsg.getJSONObject("markdown").getStr("text")
                .endsWith("[查看待办](" + mediumUrl + ")"));
    }

    @ParameterizedTest
    @EnumSource(OaStatus.class)
    void explicitOaStatusControlsColorTitleAndStructureNotBusinessKey(OaStatus status) {
        req.setBusinessKey("bpm:reject:p1:10");
        req.setOaCard(new OaCard(status, "服装上新", "AI搭配方案输出", "张三", "预算不足", null, "李四"));
        DingtalkMessageLogDO log = send();
        assertEquals(1, log.getStatus());
        assertEquals(req.getTitle(), log.getTitle());
        assertEquals(req.getContent(), log.getContent());
        assertEquals(req.getUrl(), log.getUrl());
        JSONObject message = sentMessage();
        assertEquals("action_card", message.getStr("msgtype"));
        JSONObject actionCard = message.getJSONObject("action_card");
        assertEquals(req.getTitle(), actionCard.getStr("title"));
        assertEquals("dingtalk://dingtalkclient/page/link?url=https%3A%2F%2Fexample.test%2Ftask&pc_slide=false",
                actionCard.getStr("single_url"));
        String color = switch (status) {
            case PENDING -> "1677FF";
            case TIMEOUT -> "FAAD14";
            case RETURNED -> "FA8C16";
            case APPROVED -> "52C41A";
            case REJECTED -> "F5222D";
        };
        String text = switch (status) {
            case PENDING -> "待处理";
            case TIMEOUT -> "已超时";
            case RETURNED -> "退回待修改";
            case APPROVED -> "已通过";
            case REJECTED -> "已拒绝";
        };
        String marker = switch (status) {
            case PENDING -> "🔵";
            case TIMEOUT -> "🟡";
            case RETURNED -> "🟠";
            case APPROVED -> "🟢";
            case REJECTED -> "🔴";
        };
        assertEquals(text, status.getText());
        assertEquals(marker, status.getMarker());
        assertEquals(marker + " " + text, status.getDisplayText());

        boolean todo = status == OaStatus.PENDING || status == OaStatus.TIMEOUT || status == OaStatus.RETURNED;
        assertEquals(todo ? "立即处理" : "查看详情", actionCard.getStr("single_title"));
        String md = actionCard.getStr("markdown");
        String expectedHeader = status == OaStatus.RETURNED
                ? "### <font color=\"#FA8C16\">🟠【退回·待修改】AI搭配方案输出</font>"
                : "### <font color=\"#" + color + "\">" + marker + "【" + text + "】AI搭配方案输出</font>";
        assertTrue(md.startsWith(expectedHeader + "\n\n<font color=\"#8C8C8C\">所属流程：服装上新</font>"));
        assertTrue(md.contains("当前状态　<font color=\"#" + color + "\">" + marker + " " + text + "</font>"));
        assertTrue(md.contains("\n\n---\n\n"));
        if (todo) {
            assertTrue(md.contains("当前任务　<font color=\"#FF5000\">AI搭配方案输出</font>"));
            assertTrue(md.contains(status == OaStatus.RETURNED ? "退回人员　李四" : "提交人员　张三"));
            assertTrue(md.contains("到期时间　<font color=\"#8C8C8C\">未设置</font>"));
        } else {
            assertFalse(md.contains("当前任务"));
            assertFalse(md.contains("到期时间"));
        }
        if (status == OaStatus.REJECTED) {
            assertTrue(md.contains("拒绝原因　<font color=\"#FF5000\">预算不足</font>"));
        } else if (status == OaStatus.RETURNED) {
            assertTrue(md.contains("退回原因　<font color=\"#FF5000\">预算不足</font>"));
            assertTrue(md.endsWith("累计退回次数：未记录。" + status.getHint()));
        } else {
            assertFalse(md.contains("原因　"));
            assertTrue(md.endsWith(status.getHint()));
        }
    }

    @Test
    void countedReturnKeepsExactTitleAndCountInActionCard() {
        req.setOaCard(new OaCard(OaStatus.RETURNED, "流程", "制作", "提交人", "修改", null, "审核人", 3L));
        assertEquals(1, send().getStatus());
        String md = sentMessage().getJSONObject("action_card").getStr("markdown");
        assertTrue(md.startsWith("### <font color=\"#FA8C16\">🟠【第3次退回·待修改】制作</font>"));
        assertTrue(md.contains("退回人员　审核人"));
        assertTrue(md.contains("退回原因　<font color=\"#FF5000\">修改</font>"));
        assertTrue(md.contains("累计退回 3 次。"));
    }

    @Test
    void countedReturnTextFallbackKeepsCountWithoutCallerBodyMetadata() {
        req.setUrl(null);
        req.setOaCard(new OaCard(OaStatus.RETURNED, "流程", "制作", null, null, null, null, 2L));
        assertEquals(1, send().getStatus());
        String text = sentMessage().getJSONObject("text").getStr("content");
        assertTrue(text.contains("🟠【第2次退回·待修改】制作"));
        assertTrue(text.contains("累计退回 2 次"));
        assertNull(new OaCard(OaStatus.PENDING, "流程", "任务", null, null).returnCount());
        assertNull(new OaCard(OaStatus.PENDING, "流程", "任务", null, null, null).returnCount());
    }

    @ParameterizedTest
    @EnumSource(OaStatus.class)
    void dueTimeUsesBeijingTimeCountdownAndIsHiddenForResultCards(OaStatus status) {
        Instant due = Instant.parse("2026-11-05T10:34:56Z");
        Instant nowThreeDaysBefore = Instant.parse("2026-11-02T10:34:56Z");
        req.setOaCard(new OaCard(status, "流程", "任务", "张三", "原因", due));
        assertEquals(1, send().getStatus());
        String sentMd = sentMessage().getJSONObject("action_card").getStr("markdown");
        String fixedMd = DingtalkMessageService.oaActionCardMarkdown(req.getOaCard(), nowThreeDaysBefore);
        if (status == OaStatus.PENDING || status == OaStatus.TIMEOUT || status == OaStatus.RETURNED) {
            assertTrue(sentMd.contains("到期时间　<font color=\"#FF5000\">2026-11-05 18:34:56 "));
            assertTrue(fixedMd.contains("到期时间　<font color=\"#FF5000\">2026-11-05 18:34:56 仅剩3天</font>"));
        } else {
            assertFalse(sentMd.contains("到期时间"));
            assertFalse(sentMd.contains("2026-11-05"));
            assertFalse(fixedMd.contains("到期时间"));
        }
    }

    @Test
    void dueTimeCountdownCoversDaysHoursMinutesAndOverdueUnits() {
        Instant due = Instant.parse("2026-11-05T10:00:00Z"); // 北京时间 2026-11-05 18:00:00
        OaCard card = new OaCard(OaStatus.PENDING, "流程", "任务", "张三", null, due);
        assertEquals("2026-11-05 18:00:00 仅剩3天",
                card.dueTimeHighlightText(Instant.parse("2026-11-02T10:00:00Z")));
        assertEquals("2026-11-05 18:00:00 仅剩5小时",
                card.dueTimeHighlightText(Instant.parse("2026-11-05T04:30:00Z")));
        assertEquals("2026-11-05 18:00:00 仅剩15分钟",
                card.dueTimeHighlightText(Instant.parse("2026-11-05T09:45:00Z")));
        assertEquals("2026-11-05 18:00:00 仅剩1分钟",
                card.dueTimeHighlightText(Instant.parse("2026-11-05T09:59:40Z")));
        assertEquals("2026-11-05 18:00:00 已超时1分钟",
                card.dueTimeHighlightText(Instant.parse("2026-11-05T10:00:00Z")));
        assertEquals("2026-11-05 18:00:00 已超时2小时",
                card.dueTimeHighlightText(Instant.parse("2026-11-05T12:20:00Z")));
        assertEquals("2026-11-05 18:00:00 已超时4天",
                card.dueTimeHighlightText(Instant.parse("2026-11-09T11:00:00Z")));
        assertEquals("未设置", new OaCard(OaStatus.PENDING, "流程", "任务", null, null).dueTimeHighlightText(due));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AI搭配方案输出", "页面制作", "修图审核"})
    void oaTitleDistinguishesTasksInSameProcess(String taskName) {
        req.setOaCard(new OaCard(OaStatus.PENDING, "服装上新", taskName, null, null));
        assertEquals(1, send().getStatus());
        String md = sentMessage().getJSONObject("action_card").getStr("markdown");
        assertTrue(md.startsWith("### <font color=\"#1677FF\">🔵【待处理】" + taskName + "</font>"));
        assertTrue(md.contains("提交人员　未提供"));
    }

    @Test
    void oaInlineMarkdownEscapesHtmlAndLinksAndFoldsLines() {
        req.setOaCard(new OaCard(OaStatus.REJECTED, "流程", null, null,
                "<img src=x onerror=\"alert(1)\">\n[链接](https://evil.test)\r\n&拒绝\t原因"));
        assertEquals(1, send().getStatus());
        JSONObject actionCard = sentMessage().getJSONObject("action_card");
        assertEquals("查看详情", actionCard.getStr("single_title"));
        String md = actionCard.getStr("markdown");
        assertTrue(md.startsWith("### <font color=\"#F5222D\">🔴【已拒绝】流程</font>"));
        assertTrue(md.contains("拒绝原因　<font color=\"#FF5000\">&lt;img src=x onerror=&quot;alert\\(1\\)&quot;&gt; "
                + "\\[链接\\]\\(https://evil.test\\) &amp;拒绝 原因</font>"));
        assertFalse(md.contains("<img"));
    }

    @Test
    void oaRejectsInvalidStateOversizedFieldsAndUnsafeControlsBeforeNetwork() {
        OaCard[] invalid = {
                new OaCard(null, "流程", "任务", "提交人", null),
                new OaCard(OaStatus.PENDING, "中".repeat(43), "任务", null, null),
                new OaCard(OaStatus.PENDING, "流程", "😀".repeat(33), null, null),
                new OaCard(OaStatus.PENDING, "流程", "任务", "中".repeat(33), null),
                new OaCard(OaStatus.REJECTED, "流程", null, null, "中".repeat(65)),
                new OaCard(OaStatus.PENDING, "流程\u0001", "任务", null, null),
                new OaCard(OaStatus.PENDING, "流程", "任务\u202E", null, null),
                new OaCard(OaStatus.PENDING, "流程", "任务", "提交人\u0000", null),
                new OaCard(OaStatus.REJECTED, "流程", null, null, "原因\u2066")
        };
        for (OaCard card : invalid) {
            req.setOaCard(card);
            assertEquals(2, send().getStatus());
        }
        verifyNoInteractions(api);
    }

    @Test
    void oaLongDoubleUrlFallsBackToSafeMarkdownWithOriginalLimit() {
        req.setOaCard(new OaCard(OaStatus.PENDING, "流程", "任务", "张三", null,
            Instant.parse("2026-11-02T18:34:56Z")));
        req.setBusinessKey("bpm:assigned:p1:t1:10");
        req.setContent("到期时间：" + req.getOaCard().dueTimeText() + "\n[伪链接](https://evil.test) <img>");
        req.setUrl("https://example.test/" + "a".repeat(1000));
        assertEquals(1, send().getStatus());
        JSONObject message = sentMessage();
        assertEquals("markdown", message.getStr("msgtype"));
        String text = message.getJSONObject("markdown").getStr("text");
        assertTrue(text.startsWith("### 🔵 审批通知\n\n"));
        assertTrue(text.contains("\\[伪链接\\]"));
        assertTrue(text.contains("到期时间：2026\\-11\\-03 02:34:56"));
        assertTrue(text.endsWith("[查看待办](" + req.getUrl() + ")"));
        clearInvocations(api, session);
        req.setUrl("https://example.test/" + "a".repeat(2048));
        assertEquals(2, send().getStatus());
        req.setUrl("javascript:alert(1)");
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api, session);
    }

    @ParameterizedTest
    @EnumSource(OaStatus.class)
    void oaFallbackKeepsMarkerAndOriginal64ByteTitle(OaStatus status) {
        req.setOaCard(new OaCard(status, "流程", "任务", null, null));
        req.setBusinessKey("bpm:assigned:p1:t1:10");
        req.setTitle("a".repeat(64));
        req.setUrl("https://example.test/" + "a".repeat(1000));
        assertEquals(1, send().getStatus());
        JSONObject markdown = sentMessage().getJSONObject("markdown");
        assertNotNull(markdown);
        assertEquals(req.getTitle(), markdown.getStr("title"));
        assertTrue(markdown.getStr("text").startsWith("### " + (status == OaStatus.RETURNED
            ? "🟠【退回·待修改】任务" : status.getMarker() + " " + req.getTitle()) + "\n\n"));
        String label = status == OaStatus.PENDING || status == OaStatus.TIMEOUT || status == OaStatus.RETURNED
            ? "查看待办" : "查看审批详情";
        assertTrue(markdown.getStr("text").endsWith("[" + label + "](" + req.getUrl() + ")"));

        clearInvocations(session);
        req.setUrl(null);
        assertEquals(1, send().getStatus());
        assertEquals((status == OaStatus.RETURNED ? "🟠【退回·待修改】任务\n累计退回次数：未记录"
            : status.getMarker() + " " + req.getTitle()) + "\n" + req.getContent(),
                sentMessage().getJSONObject("text").getStr("content"));
    }

    @Test
    void countedReturnMarkdownFallbackKeepsCount() {
        req.setOaCard(new OaCard(OaStatus.RETURNED, "流程", "制作", null, null, null, null, 4L));
        req.setUrl("https://example.test/" + "a".repeat(1000));
        assertEquals(1, send().getStatus());
        String text = sentMessage().getJSONObject("markdown").getStr("text");
        assertTrue(text.contains("🟠【第4次退回·待修改】制作"));
        assertTrue(text.contains("累计退回 4 次"));
        assertFalse(text.contains("旧历史未计入"));
    }

    @Test
    void oaTextByteValidationIncludesMarkerBeforeNetwork() {
        req.setOaCard(new OaCard(OaStatus.PENDING, "流程", "任务", null, null));
        req.setUrl(null);
        req.setTitle("a");
        // 原标题、换行及正文合计 2048 字节，新增标识和空格后必须在发送前拒绝。
        req.setContent("a".repeat(2046));
        assertEquals("文本消息超过字节上限", send().getErrorMessage());
        verifyNoInteractions(api, session);
    }

    @Test
    void oaWorkerPassesMetadataThroughWithoutChangingLegacyFields() {
        DingtalkMessageService target = mock(DingtalkMessageService.class);
        OaCard card = new OaCard(OaStatus.TIMEOUT, "流程", "任务", null, null);
        new DingtalkMessageWorker(target).onMessage(new DingtalkMessageEvent(1L, 7L, "ding-test", 10L,
                "旧标题", "旧正文", "https://example.test/task", "业务", card));
        ArgumentCaptor<DingtalkMessageSendReqDTO> captured = ArgumentCaptor.forClass(DingtalkMessageSendReqDTO.class);
        verify(target).send(eq(7L), eq("ding-test"), captured.capture());
        assertEquals(card, captured.getValue().getOaCard());
        assertEquals("旧标题", captured.getValue().getTitle());
        assertEquals("旧正文", captured.getValue().getContent());
        assertEquals("https://example.test/task", captured.getValue().getUrl());
    }

    @Test
    void otherTenantClientCannotSend() {
        client.setTenantId(2L);
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void otherTenantUserCannotSend() {
        user.setTenantId(2L);
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void otherTenantMappingCannotSend() {
        bind.setTenantId(2L);
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void disabledUserCannotSend() {
        user.setStatus(1);
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void missingMappingCannotSend() {
        when(binds.findLocal("ding-test", 10L)).thenReturn(null);
        assertEquals("员工钉钉映射不存在或无效", send().getErrorMessage());
        verifyNoInteractions(api);
    }

    @Test
    void mappingCannotContainMultipleRecipients() {
        bind.setDingtalkUserid("one,two");
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void invalidAgentIdsCannotSend() {
        for (String agent : new String[]{null, "", "0", "-1", "1.5", "abc", "9999999999999999999"}) {
            properties.getClients().get("1:7").setAgentId(agent);
            assertEquals("应用 AgentId 无效", send().getErrorMessage());
        }
        verifyNoInteractions(api);
    }

    @Test
    void invalidClientTypesCannotSend() {
        client.setSocialType(30);
        assertEquals(2, send().getStatus());
        client.setSocialType(20);
        client.setUserType(1);
        assertEquals(2, send().getStatus());
        client.setUserType(2);
        client.setStatus(1);
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void missingOrMismatchedCorpCannotSend() {
        properties.getClientCorpIds().clear();
        assertEquals(2, send().getStatus());
        properties.getClientCorpIds().put("1:7", "other-corp");
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void httpFailureDoesNotExposeRemoteErrorOrCredentials() {
        when(session.call(anyString(), any())).thenThrow(new RuntimeException("secret=敏感凭据 errmsg=远端原文"));
        DingtalkMessageLogDO result = assertDoesNotThrow(this::send);
        assertEquals(2, result.getStatus());
        assertEquals("通知校验或发送失败，请检查配置与钉钉接口状态", result.getErrorMessage());
        assertNull(result.getTaskId());
        verify(logs).updateById(result);
    }

    @Test
    void missingTaskIdIsNotAccepted() {
        when(session.call(anyString(), any())).thenReturn(JSONUtil.createObj());
        assertEquals(2, send().getStatus());
    }

    @Test
    void arbitrarySafeFailureMessageIsNeverTrusted() {
        when(session.call(anyString(), any())).thenThrow(
                new DingtalkApiClient.SafeFailure("secret=敏感凭据 errmsg=远端原文"));
        assertEquals("通知校验或发送失败，请检查配置与钉钉接口状态", send().getErrorMessage());
    }

    @Test
    void remoteErrorOnlyExposesNumericCodeNotMessageOrStage() {
        DingtalkApiClient.ApiFailure failure = assertThrows(DingtalkApiClient.ApiFailure.class,
                () -> DingtalkApiClient.validateResponse(JSONUtil.createObj().set("errcode", 60011)
                        .set("errmsg", "敏感凭据"), "含凭据的任意路径"));
        when(session.call(anyString(), any())).thenThrow(failure);
        assertEquals("钉钉接口拒绝请求，errcode=60011", send().getErrorMessage());
        assertEquals(failure.getSafePublicMessage(), failure.getMessage());
    }

    @Test
    void fixedHttpAndCorpDiagnosticsArePreserved() {
        when(api.open(any(SocialClientDO.class), eq("ding-test"))).thenThrow(new DingtalkApiClient.ApiFailure(
                DingtalkApiClient.ApiFailure.Code.HTTP_STATUS, 503));
        assertEquals("钉钉接口请求失败，HTTP状态码=503", send().getErrorMessage());
        doThrow(new DingtalkApiClient.CorpMismatchFailure()).when(api).open(any(SocialClientDO.class), eq("ding-test"));
        assertEquals("钉钉返回的企业编号与 Corp 配置不匹配", send().getErrorMessage());
    }

    @Test
    void missingRemoteCodeOnlyExposesFixedDiagnostic() {
        DingtalkApiClient.ApiFailure failure = assertThrows(DingtalkApiClient.ApiFailure.class,
                () -> DingtalkApiClient.validateResponse(JSONUtil.createObj().set("errmsg", "敏感原文"), "敏感路径"));
        when(session.call(anyString(), any())).thenThrow(failure);
        assertEquals("钉钉响应缺少数值 errcode", send().getErrorMessage());
        assertNull(failure.getCause());
    }

    @Test
    void markdownEscapesBodyAndUrlDelimiters() {
        req.setContent("[伪链接](https://evil.test) <img> & !");
        req.setUrl("https://example.test/a(b)?q=[c]");
        assertEquals(1, send().getStatus());
        ArgumentCaptor<JSONObject> body = ArgumentCaptor.forClass(JSONObject.class);
        verify(session).call(anyString(), body.capture());
        String text = body.getValue().getJSONObject("msg").getJSONObject("markdown").getStr("text");
        assertTrue(text.contains("\\[伪链接\\]\\(https://evil\\.test\\) &lt;img\\> &amp; \\!"));
        assertTrue(text.endsWith("[查看审批详情](https://example.test/a%28b%29?q=%5Bc%5D)"));
    }

    @Test
    void markdownFinalByteLimitAndUrlLengthAreStrictlyChecked() {
        req.setUrl("https://example.test/" + "a".repeat(2000));
        assertEquals("Markdown 消息超过字节上限", send().getErrorMessage());
        req.setUrl("https://example.test/" + "a".repeat(2048));
        assertEquals("链接超过字节上限", send().getErrorMessage());
        verifyNoInteractions(api);
    }

    @Test
    void taskIdSerializesAsStringWithoutLosingPrecision() throws Exception {
        DingtalkMessageLogDO record = new DingtalkMessageLogDO();
        record.setTaskId(9007199254740993L);
        ObjectMapper mapper = new ObjectMapper();
        assertEquals("9007199254740993", mapper.readTree(mapper.writeValueAsString(record)).get("taskId").textValue());
    }

    @Test
    void byteLimitsAndUnsafeUrlsAreRejected() {
        req.setTitle("中".repeat(86));
        assertEquals(2, send().getStatus());
        req.setTitle("审批");
        req.setContent("中".repeat(683));
        assertEquals(2, send().getStatus());
        req.setContent("中".repeat(171));
        assertEquals(2, send().getStatus());
        req.setContent("正文");
        for (String url : new String[]{"javascript:alert(1)", "file:///tmp/task", "https://user:pass@example.test", "/task"}) {
            req.setUrl(url);
            assertEquals(2, send().getStatus());
        }
        verifyNoInteractions(api);
    }

    @Test
    void textCombinedByteLimitIsChecked() {
        req.setUrl(null);
        req.setContent("a".repeat(2048));
        assertEquals(2, send().getStatus());
        verifyNoInteractions(api);
    }

    @Test
    void logFailuresDoNotAffectSend() {
        doThrow(new RuntimeException("数据库敏感内容")).when(logs).insert(any(DingtalkMessageLogDO.class));
        assertEquals(1, assertDoesNotThrow(this::send).getStatus());
        verify(logs, never()).updateById(any(DingtalkMessageLogDO.class));
    }

    @Test
    void updateLogFailureDoesNotAffectSend() {
        doThrow(new RuntimeException("数据库敏感内容")).when(logs).updateById(any(DingtalkMessageLogDO.class));
        assertEquals(1, assertDoesNotThrow(this::send).getStatus());
    }

    @Test
    void activeBusinessTransactionForbidsNetwork() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(DingtalkApiClient.SafeFailure.class, this::send);
        verifyNoInteractions(api, logs);
    }

    @Test
    void missingOrIgnoredTenantForbidsNetwork() {
        TenantContextHolder.clear();
        assertThrows(DingtalkApiClient.SafeFailure.class, this::send);
        TenantContextHolder.setTenantId(1L);
        TenantContextHolder.setIgnore(true);
        assertThrows(DingtalkApiClient.SafeFailure.class, this::send);
        verifyNoInteractions(api, logs);
    }

    @Test
    void workerRestoresExplicitTenantAndCallerContext() {
        DingtalkMessageService target = mock(DingtalkMessageService.class);
        when(target.send(eq(7L), eq("ding-test"), any())).thenAnswer(invocation -> {
            assertEquals(1L, TenantContextHolder.getTenantId());
            assertFalse(TenantContextHolder.isIgnore());
            return null;
        });
        TenantContextHolder.setTenantId(2L);
        TenantContextHolder.setIgnore(true);
        new DingtalkMessageWorker(target).onMessage(new DingtalkMessageEvent(1L, 7L, "ding-test", 10L,
                "标题", "正文", null, "业务"));
        verify(target).send(eq(7L), eq("ding-test"), any());
        assertEquals(2L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }
}
