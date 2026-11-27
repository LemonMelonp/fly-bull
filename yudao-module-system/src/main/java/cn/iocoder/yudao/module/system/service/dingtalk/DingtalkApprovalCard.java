package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;
import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaStatus;

import java.util.UUID;

/** 只构建展示与跳转数据，不接受审批回调或改变收件人。 */
final class DingtalkApprovalCard {
    private DingtalkApprovalCard() { }

    static JSONObject request(DingtalkProperties.InteractiveCard config, String appKey,
                              Long tenant, Long client, Long logId, String userId,
                              DingtalkMessageSendReqDTO req) {
        require(tenant.equals(config.getTenantId()), "互动卡片租户绑定不匹配");
        require(logId != null && logId > 0, "互动卡片必须先持久化通知日志");
        var card = req.getOaCard();
        // 状态模板优先；未配置或为空时回退基础模板，避免未发布模板导致整条通知失败。
        String templateId = config.getTemplateIds() == null
                ? null : config.getTemplateIds().get(card.status().name());
        if (templateId == null || templateId.isBlank()) templateId = config.getTemplateId();
        require(templateId != null && templateId.matches("[A-Za-z0-9_.-]{1,128}"),
                "互动卡片模板编号无效");
        String robot = config.getRobotCode();
                if (robot == null || robot.isBlank()) {
                        require(config.isAppKeyAsRobotCode(), "请配置机器人编码或确认复用当前应用 AppKey");
                        robot = appKey;
                }
        require(robot != null && robot.matches("[A-Za-z0-9_-]{1,128}"), "互动卡片机器人编号无效");
        boolean returned = card.status() == OaStatus.RETURNED;
        boolean todo = returned || card.status() == OaStatus.PENDING || card.status() == OaStatus.TIMEOUT;
        String target = card.taskName() == null || card.taskName().isBlank() ? card.processName() : card.taskName();
        JSONObject params = JSONUtil.createObj()
                .set("statusText", returned ? card.returnedTitle().substring(card.status().getMarker().length()).stripLeading()
                        : "【" + card.statusText() + "】" + text(target))
                .set("statusColor", "#" + card.status().getColor())
                                .set("statusBackgroundColor", switch (card.status()) {
                                        case PENDING -> "#E6F4FF";
                                        case TIMEOUT -> "#FFFBE6";
                                        case RETURNED -> "#FFF3E0";
                                        case APPROVED -> "#F6FFED";
                                        case REJECTED -> "#FFF1F0";
                                })
                .set("processName", text(card.processName()))
                .set("taskName", todo ? text(card.taskName()) : "")
                // 提交人与退回人是两个独立字段，退回通知也保留真实提交人。
                .set("submitterName", todo ? text(card.submitter()) : "")
                .set("dueTime", todo ? card.dueTimeText() : "")
                .set("returnerName", returned ? text(card.returner()) : "")
                .set("reason", returned || card.status() == OaStatus.REJECTED ? text(card.reason()) : "")
                .set("returnCount", returned ? card.returnCountText() + "（自启用起累计，旧历史未计入）" : "")
                .set("transferInfo", card.transferred() ? text(card.transferSummary()) : "")
                .set("detailUrl", DingtalkMessageService.oaMessage(req).getByPath("action_card.single_url", String.class));
        return JSONUtil.createObj().set("cardTemplateId", templateId)
                // 自增日志编号只在单库内唯一；共享机器人应用的环境必须使用独立实例 ID。
                // 每次通知仅构造一次请求，后续发送和追踪沿用此值，不自动重试或补发。
                .set("outTrackId", "bpm-card-" + UUID.randomUUID())
                .set("cardData", JSONUtil.createObj().set("cardParamMap", params))
                .set("userIdType", 1).set("openSpaceId", "dtv1.card//IM_ROBOT." + userId)
                .set("imRobotOpenSpaceModel", JSONUtil.createObj().set("supportForward", false))
                .set("imRobotOpenDeliverModel", JSONUtil.createObj().set("spaceType", "IM_ROBOT").set("robotCode", robot));
    }

    private static String text(String value) {
        return DingtalkMessageSendReqDTO.plainText(value, 512);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new DingtalkApiClient.SafeFailure(message);
    }
}