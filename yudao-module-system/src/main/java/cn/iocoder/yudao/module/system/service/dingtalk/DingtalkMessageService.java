package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;

import static cn.iocoder.yudao.module.system.service.dingtalk.DingtalkApiClient.SafeFailure;

/** 网络发送不参与业务事务；日志使用普通独立数据库语句，失败仅作安全提示。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DingtalkMessageService {
    private final SocialClientMapper clients;
    private final DingtalkUserBindMapper binds;
    private final AdminUserService users;
    private final DingtalkApiClient api;
    private final DingtalkProperties properties;
    private final DingtalkMessageLogMapper logs;

    public DingtalkMessageLogDO sendManual(Long requestedClient, String requestedCorp, DingtalkMessageSendReqDTO req) {
        Long id = DingtalkClientResolver.defaultClient(properties, requestedClient);
        String corp = DingtalkClientResolver.corp(properties, id, requestedCorp);
        return send(id, corp, req);
    }

    public DingtalkMessageLogDO send(Long clientId, String corpId, DingtalkMessageSendReqDTO req) {
        Long tenantId = TenantContextHolder.getTenantId();
        // 即使被误用，也不能在当前业务事务内发起网络调用。
        require(tenantId != null && !TenantContextHolder.isIgnore(), "当前租户无效");
        require(!TransactionSynchronizationManager.isActualTransactionActive(), "不能在业务事务内发送通知");
        DingtalkMessageLogDO record = new DingtalkMessageLogDO();
        record.setTenantId(tenantId);
        record.setClientId(clientId);
        record.setCorpId(null); // 未验证的旧请求参数不得进入通知记录。
        if (req != null) {
            record.setUserId(req.getUserId());
            record.setBusinessKey(limited(req.getBusinessKey(), 256));
            record.setTitle(limited(req.getTitle(), 256));
            record.setContent(limited(req.getContent(), 2048));
            record.setUrl(limited(req.getUrl(), 2048));
        }
        record.setStatus(0);
        insertSafely(record);
        String failure = "通知校验或发送失败，请检查配置与钉钉接口状态";
        JSONObject cardPayload = null;
        try {
            validate(req);
            corpId = DingtalkClientResolver.corp(properties, clientId, corpId);
            record.setCorpId(corpId);
            SocialClientDO client = DingtalkClientResolver.client(properties, clients, clientId);
            require(client.getAgentId() != null && client.getAgentId().matches("[1-9][0-9]{0,18}"), "应用 AgentId 无效");
            long agentId;
            try {
                agentId = Long.parseLong(client.getAgentId());
            } catch (NumberFormatException ignored) {
                throw new ValidationFailure("应用 AgentId 无效");
            }
            AdminUserDO user = users.getUser(req.getUserId());
            require(user != null && tenantId.equals(user.getTenantId())
                    && Objects.equals(user.getId(), req.getUserId())
                    && Integer.valueOf(0).equals(user.getStatus()), "员工不存在或未启用");
            DingtalkUserBindDO bind = binds.findLocal(corpId, req.getUserId());
            require(bind != null && tenantId.equals(bind.getTenantId()) && corpId.equals(bind.getCorpId())
                    && req.getUserId().equals(bind.getUserId()) && bind.getDingtalkUserid() != null
                    && bind.getDingtalkUserid().matches("[A-Za-z0-9_@.\\-]{1,128}"), "员工钉钉映射不存在或无效");
                    var cardConfig = properties.getInteractiveCards().get(clientId);
                    if (req.getOaCard() != null && req.getUrl() != null && !req.getUrl().isBlank()
                        && cardConfig != null && cardConfig.isEnabled()) {
                    require(tenantId.equals(cardConfig.getTenantId()), "互动卡片租户绑定不匹配");
                    if (cardConfig.isAllUsers() || (cardConfig.getUserIds() != null
                        && cardConfig.getUserIds().contains(req.getUserId()))) {
                        JSONObject payload = DingtalkApprovalCard.request(cardConfig, client.getClientId(),
                            tenantId, clientId, record.getId(), bind.getDingtalkUserid(), req);
                        cardPayload = payload;
                        traceCard("SEND", record, req, payload);
                        api.open(client, corpId).createAndDeliverCard(payload);
                        // 新接口没有旧 task_id，不挪用字段；UUID 与本地日志编号通过安全日志关联。
                        record.setStatus(1);
                        traceCard("ACCEPTED", record, req, payload);
                        updateSafely(record);
                        return record;
                    }
                    }
            JSONObject msg;
            if (req.getUrl() == null || req.getUrl().isBlank()) {
                msg = JSONUtil.createObj().set("msgtype", "text").set("text",
                        JSONUtil.createObj().set("content", displayTitle(req) + "\n" + displayContent(req)));
            } else if (req.getOaCard() != null) {
                msg = oaMessage(req);
                String singleUrl = msg.getByPath("action_card.single_url", String.class);
                // 包装链接超出 action_card.single_url 500 字符上限或整包超过 2048 字节预算时，回退安全 Markdown，绝不截断导航参数。
                if (singleUrl == null || singleUrl.length() > 500 || !fits(msg.toString(), 2048)) {
                    msg = JSONUtil.createObj().set("msgtype", "markdown").set("markdown", JSONUtil.createObj()
                            .set("title", req.getTitle()).set("text", markdown(req)));
                }
            } else if (isTodo(req) && URI.create(req.getUrl()).toASCIIString().length() <= 500) {
                // 企业应用工作通知字段（不是机器人的 singleTitle / singleURL）。
                msg = JSONUtil.createObj().set("msgtype", "action_card").set("action_card", JSONUtil.createObj()
                    .set("title", req.getTitle())
                    .set("markdown", "### " + escapeMarkdown(req.getTitle()) + "\n\n"
                        + escapeMarkdown(req.getContent()).replace("\n", "\n\n"))
                    .set("single_title", "查看待办")
                    .set("single_url", URI.create(req.getUrl()).toASCIIString()));
            } else {
                msg = JSONUtil.createObj().set("msgtype", "markdown").set("markdown", JSONUtil.createObj()
                    .set("title", req.getTitle()).set("text", markdown(req)));
            }
            require(fits(msg.toString(), 2048), "消息超过字节上限");
            // 仅设置一个企业成员，不接受部门、多人列表或 to_all_user 参数。
            JSONObject response = api.open(client, corpId).call("/topapi/message/corpconversation/asyncsend_v2",
                    JSONUtil.createObj().set("agent_id", agentId).set("userid_list", bind.getDingtalkUserid()).set("msg", msg));
            Long taskId = response.getLong("task_id");
            require(taskId != null && taskId > 0, "钉钉未返回有效任务编号");
            record.setTaskId(taskId);
            record.setStatus(1);
        } catch (ValidationFailure ex) {
            record.setStatus(2);
            record.setErrorMessage(ex.getMessage());
        } catch (DingtalkApiClient.ApiFailure ex) {
            record.setStatus(2);
            record.setErrorMessage(ex.getSafePublicMessage());
        } catch (DingtalkApiClient.CorpMismatchFailure ignored) {
            record.setStatus(2);
            record.setErrorMessage("钉钉返回的企业编号与 Corp 配置不匹配");
        } catch (Exception ignored) {
            // 普通 SafeFailure 也可能携带任意文本，不信任其原文。
            record.setStatus(2);
            record.setErrorMessage(failure);
        }
        if (cardPayload != null) traceCard("FAILED", record, req, cardPayload);
        updateSafely(record);
        return record;
    }

    /** 不记录正文、姓名、链接、应用凭据或钉钉绑定；ACCEPTED 仅代表接口受理。 */
    private static void traceCard(String phase, DingtalkMessageLogDO record,
                                  DingtalkMessageSendReqDTO req, JSONObject payload) {
        log.info("[DINGTALK_CARD_TRACE] phase={} tenantId={} clientId={} logId={} outTrackId={} templateId={} status={} oaStatus={} {}",
                phase, record.getTenantId(), record.getClientId(), record.getId(),
                payload.getStr("outTrackId"), payload.getStr("cardTemplateId"), record.getStatus(),
                req.getOaCard().status(), DingtalkMessageEvent.diagnosticIds(req.getBusinessKey()));
    }

    private static void validate(DingtalkMessageSendReqDTO req) {
        require(req != null && req.getUserId() != null && req.getUserId() > 0, "员工编号无效");
        // 使用保守字节上限：标题 64，链接正文 512，纯文本合计 2048。
        require(fits(req.getTitle(), 64) && !req.getTitle().isBlank(), "标题不能为空或超过字节上限");
        require(fits(req.getContent(), 2048) && !req.getContent().isBlank(), "正文不能为空或超过字节上限");
        require(req.getBusinessKey() == null || fits(req.getBusinessKey(), 256), "业务编号超过字节上限");
        if (req.getOaCard() != null) {
            OaCard card = req.getOaCard();
            require(card.status() != null, "OA 状态不能为空");
            validateOaText(card.processName(), 128);
            validateOaText(card.taskName(), 128);
            validateOaText(card.submitter(), 96);
            validateOaText(card.reason(), 192);
            validateOaText(card.returner(), 96);
        }
        if (req.getUrl() == null || req.getUrl().isBlank()) {
            require(fits(displayTitle(req) + "\n" + displayContent(req), 2048), "文本消息超过字节上限");
            return;
        }
        require(fits(req.getContent(), 512), "链接正文超过字节上限");
        require(fits(req.getUrl(), 2048), "链接超过字节上限");
        try {
            URI uri = URI.create(req.getUrl());
            require(("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null, "链接仅允许 HTTP 或 HTTPS");
        } catch (IllegalArgumentException ignored) {
            throw new ValidationFailure("链接格式无效");
        }
        require(fits(markdown(req), 2048), "Markdown 消息超过字节上限");
    }

    private static void validateOaText(String value, int bytes) {
        require(value == null || fits(value, bytes), "OA 字段超过字节上限");
        // 换行统一折叠为单行；拒绝不可见控制字符和双向文本覆盖，避免伪造状态。
        require(value == null || value.codePoints().noneMatch(c ->
                (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')
                        || Character.getType(c) == Character.FORMAT), "OA 字段包含不安全字符");
    }

    /** 单行安全 Markdown 转义：折叠换行并转义 HTML 实体与行内链接/格式符，防止在受控 <font> 标签内注入。 */
    static String oaInlineMarkdown(String value) {
        if (value == null || value.isBlank()) {
            return "未提供";
        }
        String collapsed = value.replaceAll("[\\r\\n\\t\\u2028\\u2029]+", " ");
        StringBuilder out = new StringBuilder(collapsed.length() + 16);
        for (int i = 0; i < collapsed.length(); i++) {
            char c = collapsed.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> {
                    if ("\\`*_[]()!~|".indexOf(c) >= 0) {
                        out.append('\\');
                    }
                    out.append(c);
                }
            }
        }
        return out.toString();
    }

    static JSONObject oaMessage(DingtalkMessageSendReqDTO req) {
        return oaMessage(req, Instant.now());
    }

    static JSONObject oaMessage(DingtalkMessageSendReqDTO req, Instant now) {
        OaCard card = req.getOaCard();
        OaStatus status = card.status();
        boolean todo = status == OaStatus.PENDING || status == OaStatus.TIMEOUT || status == OaStatus.RETURNED;
        String url = URI.create(req.getUrl()).toASCIIString();
        // 使用钉钉通用链接跳转协议并指定 pc_slide=false，PC 端唤起外部默认浏览器打开，移动端应用内正常打开。
        // 原 HTTP(S) ASCII 地址整体编码，包装参数解码一次即还原，保留 query、hash 和已有百分号编码。
        String singleUrl = "dingtalk://dingtalkclient/page/link?url="
                + URLEncoder.encode(url, StandardCharsets.UTF_8).replace("+", "%20") + "&pc_slide=false";
        return JSONUtil.createObj().set("msgtype", "action_card").set("action_card", JSONUtil.createObj()
                .set("title", req.getTitle())
                .set("markdown", oaActionCardMarkdown(card, now))
                .set("single_title", todo ? "立即处理" : "查看详情")
                .set("single_url", singleUrl));
    }

    static String oaActionCardMarkdown(OaCard card, Instant now) {
        OaStatus status = card.status();
        boolean todo = status == OaStatus.PENDING || status == OaStatus.TIMEOUT || status == OaStatus.RETURNED;
        String targetName = card.taskName() == null || card.taskName().isBlank() ? card.processName() : card.taskName();
        String headerTitle = status == OaStatus.RETURNED
                ? oaInlineMarkdown(card.returnedTitle())
                : status.getMarker() + "【" + card.statusText() + "】" + oaInlineMarkdown(targetName);

        StringBuilder md = new StringBuilder();
        md.append("### <font color=\"#").append(status.getColor()).append("\">")
                .append(headerTitle).append("</font>\n\n");
        md.append("所属流程：").append(oaInlineMarkdown(card.processName()));
        // 使用非空白段落撑开字段间距，避免客户端折叠连续换行；实际行距由钉钉渲染。
        String fieldGap = "\n\n&nbsp;\n\n";

        if (todo) {
            md.append(fieldGap).append("当前任务　").append(oaInlineMarkdown(card.taskName()));
            if (status == OaStatus.RETURNED) {
                md.append(fieldGap).append("退回人员　").append(oaInlineMarkdown(card.returner()));
            } else {
                md.append(fieldGap).append("提交人员　").append(oaInlineMarkdown(card.submitter()));
            }
            if (card.dueTime() == null) {
                md.append(fieldGap).append("到期时间　未设置");
            } else {
                md.append(fieldGap).append("到期时间　<font color=\"#FF5000\">")
                        .append(card.dueTimeHighlightText(now)).append("</font>");
            }
        }
        if (status == OaStatus.RETURNED) {
            md.append(fieldGap).append("退回原因　<font color=\"#FF5000\">")
                    .append(oaInlineMarkdown(card.reason())).append("</font>");
        } else if (status == OaStatus.REJECTED) {
            md.append(fieldGap).append("拒绝原因　<font color=\"#FF5000\">")
                    .append(oaInlineMarkdown(card.reason())).append("</font>");
        }
        if (card.transferred()) {
            md.append(fieldGap).append("转办信息　<font color=\"#1677FF\">")
                    .append(oaInlineMarkdown(card.transferSummary())).append("</font>");
        }
        md.append("\n\n---\n\n");
        if (status == OaStatus.RETURNED) {
            md.append(card.returnCountText()).append("。");
        }
        md.append(status.getHint());
        return md.toString();
    }

    private static String displayTitle(DingtalkMessageSendReqDTO req) {
        if (req.getOaCard() != null && req.getOaCard().status() == OaStatus.RETURNED) {
            return req.getOaCard().returnedTitle();
        }
        if (req.getOaCard() != null && req.getOaCard().transferred()
                && req.getOaCard().status() == OaStatus.PENDING) {
            return "🔵【转办待处理】" + DingtalkMessageSendReqDTO.plainText(req.getOaCard().taskName(), 128);
        }
        // 仅装饰兼容正文中的标题，不改变受 64 字节限制的原始标题，也不推断业务编号。
        return req.getOaCard() == null ? req.getTitle()
                : req.getOaCard().status().getMarker() + " " + req.getTitle();
    }

    private static String displayContent(DingtalkMessageSendReqDTO req) {
        OaCard card = req.getOaCard();
        String content = req.getContent();
        if (card != null && card.transferred() && !content.contains("转办：")) {
            content = card.transferText() + "\n" + content;
        }
        if (card != null && card.status() == OaStatus.RETURNED
                && !content.startsWith(card.returnCountText())) {
            return card.returnCountText() + "\n" + content;
        }
        return content;
    }

    private static String markdown(DingtalkMessageSendReqDTO req) {
        String label = isTodo(req) ? "查看待办" : "查看审批详情";
        String url = URI.create(req.getUrl()).toASCIIString().replace("(", "%28").replace(")", "%29")
            .replace("[", "%5B").replace("]", "%5D");
        return "### " + escapeMarkdown(displayTitle(req)) + "\n\n"
            + escapeMarkdown(displayContent(req)).replace("\n", "\n\n")
            + "\n\n[" + label + "](" + url + ")";
    }

    private static String escapeMarkdown(String value) {
        // 正文作为纯文本展示，不能注入图片、链接或 HTML。
        StringBuilder text = new StringBuilder();
        for (char c : value.replace('\r', ' ').toCharArray()) {
            if ("\\`*_{}[]()#+-.!|>".indexOf(c) >= 0) {
                text.append('\\');
            }
            text.append(c == '<' ? "&lt;" : c == '&' ? "&amp;" : String.valueOf(c));
        }
        return text.toString();
    }

    private static boolean isTodo(DingtalkMessageSendReqDTO req) {
        if (req.getOaCard() != null) {
                return req.getOaCard().status() == OaStatus.PENDING || req.getOaCard().status() == OaStatus.TIMEOUT
                    || req.getOaCard().status() == OaStatus.RETURNED;
        }
        return req.getBusinessKey() != null && (req.getBusinessKey().startsWith("bpm:assigned:")
                || req.getBusinessKey().startsWith("bpm:timeout:"));
    }

    private static boolean fits(String value, int bytes) {
        return value != null && value.getBytes(StandardCharsets.UTF_8).length <= bytes;
    }

    private static String limited(String value, int chars) {
        return value == null ? null : value.substring(0, Math.min(value.length(), chars));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ValidationFailure(message);
        }
    }

    /** 仅由本类使用本地常量构造；继承 SafeFailure 保持控制器异常契约。 */
    private static final class ValidationFailure extends SafeFailure {
        private ValidationFailure(String message) {
            super(message);
        }
    }

    private void insertSafely(DingtalkMessageLogDO record) {
        try {
            if (logs.insert(record) != 1) record.setId(null);
        } catch (Exception ignored) {
            record.setId(null);
            log.warn("钉钉通知日志写入失败");
        }
    }

    private void updateSafely(DingtalkMessageLogDO record) {
        if (record.getId() == null) {
            return;
        }
        try {
            logs.updateById(record);
        } catch (Exception ignored) {
            log.warn("钉钉通知日志更新失败");
        }
    }
}
