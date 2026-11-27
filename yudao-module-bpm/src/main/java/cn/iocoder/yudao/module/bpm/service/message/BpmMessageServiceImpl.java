package cn.iocoder.yudao.module.bpm.service.message;

import cn.iocoder.yudao.framework.web.config.WebProperties;
import cn.iocoder.yudao.module.bpm.convert.message.BpmMessageConvert;
import cn.iocoder.yudao.module.bpm.enums.message.BpmMessageEnum;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenProcessInstanceApproveReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenProcessInstanceRejectReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskCreatedReqDTO;
import cn.iocoder.yudao.module.bpm.service.message.dto.BpmMessageSendWhenTaskTimeoutReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.DingtalkMessageApi;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaCard;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaStatus;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import cn.iocoder.yudao.module.system.api.sms.SmsSendApi;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.util.UriUtils;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * BPM 消息 Service 实现类
 *
 * @author 芋道源码
 */
@Service
@Validated
@Slf4j
public class BpmMessageServiceImpl implements BpmMessageService {

    @Resource
    private SmsSendApi smsSendApi;

    @Resource
    private NotifyMessageSendApi notifyMessageSendApi;

    @Resource
    private PlatformTransactionManager transactionManager;

    @Resource
    private DingtalkMessageApi dingtalkMessageApi;

    @Resource
    private WebProperties webProperties;

    @Override
    public void sendMessageWhenProcessInstanceApprove(BpmMessageSendWhenProcessInstanceApproveReqDTO reqDTO) {
        Map<String, Object> templateParams = new HashMap<>();
        templateParams.put("processInstanceName", reqDTO.getProcessInstanceName());
        templateParams.put("detailUrl", getProcessInstanceDetailUrl(reqDTO.getProcessInstanceId()));
        sendNotifySafely(reqDTO.getStartUserId(), BpmMessageEnum.PROCESS_INSTANCE_APPROVE, templateParams);
        sendSmsSafely(reqDTO.getStartUserId(), BpmMessageEnum.PROCESS_INSTANCE_APPROVE, templateParams);
        sendDingtalkSafely(reqDTO.getStartUserId(), "流程审批通过",
            "您发起的流程【" + reqDTO.getProcessInstanceName() + "】已审批通过。",
            (String) templateParams.get("detailUrl"),
            "bpm:approve:" + reqDTO.getProcessInstanceId() + ":" + reqDTO.getStartUserId(), false,
            new OaCard(OaStatus.APPROVED, reqDTO.getProcessInstanceName(), null, null, null));
    }

    @Override
    public void sendMessageWhenProcessInstanceReject(BpmMessageSendWhenProcessInstanceRejectReqDTO reqDTO) {
        Map<String, Object> templateParams = new HashMap<>();
        templateParams.put("processInstanceName", reqDTO.getProcessInstanceName());
        templateParams.put("reason", reqDTO.getReason());
        templateParams.put("detailUrl", getProcessInstanceDetailUrl(reqDTO.getProcessInstanceId()));
        sendNotifySafely(reqDTO.getStartUserId(), BpmMessageEnum.PROCESS_INSTANCE_REJECT, templateParams);
        sendSmsSafely(reqDTO.getStartUserId(), BpmMessageEnum.PROCESS_INSTANCE_REJECT, templateParams);
        sendDingtalkSafely(reqDTO.getStartUserId(), "流程审批拒绝",
            "您发起的流程【" + reqDTO.getProcessInstanceName() + "】已被拒绝。\n拒绝原因：" + reqDTO.getReason(),
            (String) templateParams.get("detailUrl"),
            "bpm:reject:" + reqDTO.getProcessInstanceId() + ":" + reqDTO.getStartUserId(), false,
            new OaCard(OaStatus.REJECTED, reqDTO.getProcessInstanceName(), null, null, reqDTO.getReason()));
    }

    @Override
    public void sendMessageWhenTaskAssigned(BpmMessageSendWhenTaskCreatedReqDTO reqDTO) {
        Map<String, Object> templateParams = new HashMap<>();
        templateParams.put("processInstanceName", reqDTO.getProcessInstanceName());
        templateParams.put("taskName", reqDTO.getTaskName());
        templateParams.put("startUserNickname", reqDTO.getStartUserNickname());
        templateParams.put("detailUrl", getProcessInstanceDetailUrl(reqDTO.getProcessInstanceId(), reqDTO.getTaskId()));
        sendNotifySafely(reqDTO.getAssigneeUserId(), BpmMessageEnum.TASK_ASSIGNED, templateParams);
        sendSmsSafely(reqDTO.getAssigneeUserId(), BpmMessageEnum.TASK_ASSIGNED, templateParams);
        // 此方法由任务服务的 afterCompletion 调用，不再登记事务提交回调。
        // 字段名沿用历史命名；实际提交人来源不明时由任务服务明确标为未记录。
        boolean returned = reqDTO.isReturned();
        String returner = DingtalkMessageSendReqDTO.plainText(reqDTO.getReturner(), 96);
        String reason = DingtalkMessageSendReqDTO.plainText(reqDTO.getReturnReason(), 192);
        OaCard card = new OaCard(returned ? OaStatus.RETURNED : OaStatus.PENDING,
            reqDTO.getProcessInstanceName(), reqDTO.getTaskName(), reqDTO.getStartUserNickname(),
            returned ? reason : null, reqDTO.getDueTime(), returned ? returner : null,
            returned ? reqDTO.getReturnCount() : null, reqDTO.getTransferActor(), reqDTO.getTransferTarget(), reqDTO.getTransferReason());
        sendDingtalkSafely(reqDTO.getAssigneeUserId(), returned ? "任务已退回待修改" : "您有新的待办任务",
            returned ? returnedContent(card)
                : (card.transferred() ? card.transferText() + "\n" : "") + "流程：【" + reqDTO.getProcessInstanceName() + "】\n任务：【" + reqDTO.getTaskName()
                    + "】\n提交人：" + reqDTO.getStartUserNickname() + "\n请及时审批。",
            (String) templateParams.get("detailUrl"),
            "bpm:assigned:" + reqDTO.getProcessInstanceId() + ":" + reqDTO.getTaskId()
                + ":" + reqDTO.getAssigneeUserId(), true,
            card);
    }

    /** 先预留关键字段，避免异步快照的 512 字节截断挤掉退回原因。 */
    private static String returnedContent(OaCard card) {
        String required = card.returnCountText() + "\n到期时间：" + card.dueTimeText()
            + (card.transferred() ? "\n" + DingtalkMessageSendReqDTO.plainText(card.transferText(), 160) : "")
            + "\n任务已退回，请修改后重新提交。\n退回原因："
            + (card.transferred() ? DingtalkMessageSendReqDTO.plainText(card.reason(), 96) : card.reason()) + "\n退回人：";
        int remaining = 512 - required.getBytes(StandardCharsets.UTF_8).length;
        String content = required + DingtalkMessageSendReqDTO.plainText(card.returner(), Math.min(96, remaining));
        remaining = 512 - content.getBytes(StandardCharsets.UTF_8).length;
        // 流程和任务仍保留在 OA 字段及导航中，兼容正文仅使用剩余预算。
        if (remaining >= 4) {
            content += "\n" + DingtalkMessageSendReqDTO.plainText(
                "流程：【" + card.processName() + "】 任务：【" + card.taskName() + "】", remaining - 1);
        }
        return content;
    }

    @Override
    public void sendMessageWhenTaskTimeout(BpmMessageSendWhenTaskTimeoutReqDTO reqDTO) {
        Map<String, Object> templateParams = new HashMap<>();
        templateParams.put("processInstanceName", reqDTO.getProcessInstanceName());
        templateParams.put("taskName", reqDTO.getTaskName());
        templateParams.put("detailUrl", getProcessInstanceDetailUrl(reqDTO.getProcessInstanceId(), reqDTO.getTaskId()));
        sendNotifySafely(reqDTO.getAssigneeUserId(), BpmMessageEnum.TASK_TIMEOUT, templateParams);
        sendSmsSafely(reqDTO.getAssigneeUserId(), BpmMessageEnum.TASK_TIMEOUT, templateParams);
        // 超时提醒可能重复触发，时间仅用于区分提醒批次，不承诺幂等。
        sendDingtalkSafely(reqDTO.getAssigneeUserId(), "任务审批超时提醒",
                "流程：【" + reqDTO.getProcessInstanceName() + "】\n任务：【" + reqDTO.getTaskName()
                        + "】审批已超时，请及时处理。",
                (String) templateParams.get("detailUrl"),
                "bpm:timeout:" + reqDTO.getProcessInstanceId() + ":" + reqDTO.getTaskId()
                        + ":" + reqDTO.getAssigneeUserId() + ":" + System.currentTimeMillis(), false,
                        new OaCard(OaStatus.TIMEOUT, reqDTO.getProcessInstanceName(), reqDTO.getTaskName(),
                            null, null, reqDTO.getDueTime()));
    }

    private void sendSmsSafely(Long userId, BpmMessageEnum event, Map<String, Object> templateParams) {
        try {
            smsSendApi.sendSingleSmsToAdmin(BpmMessageConvert.INSTANCE.convert(userId,
                    event.getSmsTemplateCode(), templateParams));
        } catch (Exception ignored) {
            // 不输出异常对象、消息或原因，避免下游异常泄露敏感信息。
            log.warn("BPM 短信通知发送失败，不影响审批及其他通知渠道");
        }
    }

    private void sendNotifySafely(Long userId, BpmMessageEnum event, Map<String, Object> templateParams) {
        try {
            NotifySendSingleToUserReqDTO request = new NotifySendSingleToUserReqDTO();
            request.setUserId(userId);
            request.setTemplateCode(event.getNotifyTemplateCode());
            request.setTemplateParams(templateParams);
            // 任务分配通知在 afterCompletion 中触发，必须开启新事务，避免写入无法提交。
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            transaction.executeWithoutResult(status -> notifyMessageSendApi.sendSingleMessageToAdmin(request));
        } catch (Exception ignored) {
            // 站内信失败不影响审批及其他通知渠道。
            log.warn("BPM 站内信通知发送失败，不影响审批及其他通知渠道");
        }
    }

    private void sendDingtalkSafely(Long userId, String title, String content, String url,
                                    String businessKey, boolean afterCompletion, OaCard oaCard) {
        try {
            DingtalkMessageSendReqDTO message = new DingtalkMessageSendReqDTO();
            message.setUserId(userId);
            message.setTitle(title);
                // 兼容正文也携带到期时间，OA 回退为 Markdown 或文本时仍可查看。
                message.setContent(oaCard != null
                    && (oaCard.status() == OaStatus.PENDING || oaCard.status() == OaStatus.TIMEOUT)
                    ? "到期时间：" + oaCard.dueTimeText() + "\n" + content : content);
            message.setUrl(url);
            message.setBusinessKey(businessKey);
            message.setOaCard(oaCard);
            if (afterCompletion) {
                dingtalkMessageApi.sendBpmMessageAfterCompletion(message);
            } else {
                dingtalkMessageApi.sendBpmMessage(message);
            }
        } catch (Exception ignored) {
            // 仅记录固定本地提示，不打印下游异常消息及异常链。
            log.warn("BPM 钉钉通知派发失败，不影响审批及其他通知渠道");
        }
    }

    private String getProcessInstanceDetailUrl(String processInstanceId, String taskId) {
        return webProperties.getAdminUi().getUrl().replaceAll("/+$", "")
            + "/bpm/task/todo?processInstanceId="
            + UriUtils.encodeQueryParam(processInstanceId, StandardCharsets.UTF_8)
            + (taskId == null || taskId.isBlank() ? ""
                : "&taskId=" + UriUtils.encodeQueryParam(taskId, StandardCharsets.UTF_8));
    }

    private String getProcessInstanceDetailUrl(String processInstanceId) {
        return webProperties.getAdminUi().getUrl().replaceAll("/+$", "")
                + "/bpm/process-instance/detail?id="
                + UriUtils.encodeQueryParam(processInstanceId, StandardCharsets.UTF_8);
    }

}
