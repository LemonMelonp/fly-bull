package cn.iocoder.yudao.module.system.api.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkMessageEvent;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkProperties;
import cn.iocoder.yudao.module.system.service.dingtalk.DingtalkClientResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;

@Service
@Slf4j
@RequiredArgsConstructor
public class DingtalkMessageApiImpl implements DingtalkMessageApi {
    private final DingtalkProperties properties;
    private final ApplicationEventPublisher publisher;

    @Override
    public void sendBpmMessage(DingtalkMessageSendReqDTO message) {
        schedule(message, false);
    }

    @Override
    public void sendBpmMessageAfterCompletion(DingtalkMessageSendReqDTO message) {
        schedule(message, true);
    }

    private void schedule(DingtalkMessageSendReqDTO message, boolean completed) {
        Long tenantId = TenantContextHolder.getTenantId();
        Long clientId = null;
        String ids = DingtalkMessageEvent.diagnosticIds(message == null ? null : message.getBusinessKey());
        Long assignee = message == null ? null : message.getUserId();
        String failureReason = "SCHEDULE_FAILED";
        try {
            if (tenantId == null || TenantContextHolder.isIgnore() || message == null) {
                log.info("[DINGTALK_SCHEDULE] reason={} tenantId={} {} assignee={} clientId={}",
                        tenantId == null ? "TENANT_MISSING" : TenantContextHolder.isIgnore() ? "TENANT_IGNORED" : "MESSAGE_NULL",
                        tenantId, ids, assignee, clientId);
                return;
            }
            clientId = properties.getBpmClients().get(tenantId);
            if (clientId == null || clientId <= 0) {
                log.info("[DINGTALK_SCHEDULE] reason=BPM_CLIENT_UNCONFIGURED tenantId={} {} assignee={} clientId={}",
                        tenantId, ids, assignee, clientId);
                return;
            }
            failureReason = "CORP_CONFIG_FAILED";
            String corpId = DingtalkClientResolver.corp(properties, clientId, null);
            failureReason = "SCHEDULE_FAILED";
            // 显式快照，防止业务方提交前修改 DTO；事件不携带凭据。
            DingtalkMessageEvent event = new DingtalkMessageEvent(tenantId, clientId, corpId,
                    message.getUserId(), truncateUtf8(message.getTitle(), 64), truncateUtf8(message.getContent(), 512),
                    message.getUrl(), truncateUtf8(message.getBusinessKey(), 256), snapshot(message.getOaCard()));
            if (!completed && TransactionSynchronizationManager.isActualTransactionActive()) {
                // 无法登记回调时宁可跳过，也不能在事务提交前发送。
                if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                    log.info("[DINGTALK_SCHEDULE] reason=TX_SYNCHRONIZATION_INACTIVE tenantId={} {} assignee={} clientId={}",
                            tenantId, ids, assignee, clientId);
                    return;
                }
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        dispatch(event);
                    }
                });
                log.info("[DINGTALK_SCHEDULE] reason=AFTER_COMMIT_REGISTERED tenantId={} {} assignee={} clientId={}",
                        tenantId, ids, assignee, clientId);
            } else {
                dispatch(event);
            }
        } catch (Exception ignored) {
            log.warn("[DINGTALK_SCHEDULE] reason={} tenantId={} {} assignee={} clientId={}",
                    failureReason, tenantId, ids, assignee, clientId);
        }
    }

    /** 逐字段复制不可变值，新增元数据同样必须遵守异步快照与 UTF-8 预算。 */
    private static DingtalkMessageSendReqDTO.OaCard snapshot(DingtalkMessageSendReqDTO.OaCard card) {
        return card == null ? null : new DingtalkMessageSendReqDTO.OaCard(card.status(),
                truncateUtf8(card.processName(), 128), truncateUtf8(card.taskName(), 128),
                truncateUtf8(card.submitter(), 96), card.status() == DingtalkMessageSendReqDTO.OaStatus.RETURNED
                    ? DingtalkMessageSendReqDTO.plainText(card.reason(), 192) : truncateUtf8(card.reason(), 192),
                card.dueTime(), card.returner() == null ? null : DingtalkMessageSendReqDTO.plainText(card.returner(), 96),
                card.returnCount(), card.transferActor() == null ? null : DingtalkMessageSendReqDTO.plainText(card.transferActor(), 48),
                card.transferTarget() == null ? null : DingtalkMessageSendReqDTO.plainText(card.transferTarget(), 48),
                card.transferReason() == null ? null : DingtalkMessageSendReqDTO.plainText(card.transferReason(), 96));
    }

    /** 按码点截断，省略号计入 UTF-8 字节预算，不改变调用方 DTO。 */
    private static String truncateUtf8(String value, int maxBytes) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return value;
        }
        int end = 0;
        int bytes = 0;
        int budget = maxBytes - "…".getBytes(StandardCharsets.UTF_8).length;
        while (end < value.length()) {
            int codePoint = value.codePointAt(end);
            int length = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + length > budget) {
                break;
            }
            bytes += length;
            end += Character.charCount(codePoint);
        }
        return value.substring(0, end) + "…";
    }

    private void dispatch(DingtalkMessageEvent event) {
        try {
            publisher.publishEvent(event);
            log.info("[DINGTALK_SCHEDULE] reason=EVENT_PUBLISHED tenantId={} {} assignee={} clientId={}",
                    event.tenantId(), DingtalkMessageEvent.diagnosticIds(event.businessKey()), event.userId(), event.clientId());
        } catch (Exception ignored) {
            // 包含线程池拒绝；禁止输出原异常，可能含有凭据或业务正文。
            log.warn("[DINGTALK_SCHEDULE] reason=EVENT_PUBLISH_FAILED tenantId={} {} assignee={} clientId={}",
                    event.tenantId(), DingtalkMessageEvent.diagnosticIds(event.businessKey()), event.userId(), event.clientId());
        }
    }
}