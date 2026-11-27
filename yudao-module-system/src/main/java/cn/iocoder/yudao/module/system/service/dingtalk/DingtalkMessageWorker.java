package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/** 独立代理 Bean，不能使用事务事件监听器，避免提交回调内发布事件丢失。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DingtalkMessageWorker {
    private final DingtalkMessageService service;

    @Async
    @EventListener
    public void onMessage(DingtalkMessageEvent event) {
        String ids = DingtalkMessageEvent.diagnosticIds(event.businessKey());
        if (event.tenantId() == null) {
            log.info("[DINGTALK_WORKER] reason=TENANT_MISSING tenantId={} {} assignee={} clientId={}",
                    event.tenantId(), ids, event.userId(), event.clientId());
            return;
        }
        log.info("[DINGTALK_WORKER] reason=WORKER_START tenantId={} {} assignee={} clientId={}",
                event.tenantId(), ids, event.userId(), event.clientId());
        try {
            TenantUtils.execute(event.tenantId(), (Runnable) () -> service.send(event.clientId(), event.corpId(),
                    new DingtalkMessageSendReqDTO(event.userId(), event.title(), event.content(),
                            event.url(), event.businessKey(), event.oaCard())));
                        // 仅表示调用返回，不代表钉钉已送达；业务结果仍以消息记录为准。
                        log.info("[DINGTALK_WORKER] reason=WORKER_RETURNED tenantId={} {} assignee={} clientId={}",
                            event.tenantId(), ids, event.userId(), event.clientId());
        } catch (Exception ignored) {
                        log.warn("[DINGTALK_WORKER] reason=WORKER_FAILED tenantId={} {} assignee={} clientId={}",
                            event.tenantId(), ids, event.userId(), event.clientId());
        }
    }
}