package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO.OaCard;

/** 进程内异步事件，不持久恢复、不自动重试；每条事件仅对应一个接收人。 */
public record DingtalkMessageEvent(Long tenantId, Long clientId, String corpId, Long userId,
                                   String title, String content, String url, String businessKey, OaCard oaCard) {

    public DingtalkMessageEvent(Long tenantId, Long clientId, String corpId, Long userId,
                               String title, String content, String url, String businessKey) {
        this(tenantId, clientId, corpId, userId, title, content, url, businessKey, null);
    }

    /** 仅接受系统生成的 BPM 编号格式，不将任意业务键或正文写入日志。 */
    public static String diagnosticIds(String businessKey) {
        if (businessKey != null && businessKey.matches(
                "bpm:(assigned|timeout):[A-Za-z0-9-]{1,64}:[A-Za-z0-9-]{1,64}:[0-9]{1,20}(:[0-9]{1,20})?")) {
            String[] parts = businessKey.split(":");
            return "taskId=" + parts[3] + " processInstanceId=" + parts[2];
        }
        if (businessKey != null && businessKey.matches(
                "bpm:(approve|reject):[A-Za-z0-9-]{1,64}:[0-9]{1,20}")) {
            return "taskId=null processInstanceId=" + businessKey.split(":")[2];
        }
        return "taskId=null processInstanceId=null";
    }
}