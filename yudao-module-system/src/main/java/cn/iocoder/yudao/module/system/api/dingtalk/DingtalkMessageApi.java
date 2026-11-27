package cn.iocoder.yudao.module.system.api.dingtalk;

import cn.iocoder.yudao.module.system.api.dingtalk.dto.DingtalkMessageSendReqDTO;

/** 不依赖 BPM 模块的单人通知接口；通知失败不得影响调用方业务。 */
public interface DingtalkMessageApi {
    /** 有事务时仅在提交后派发，无事务时直接异步派发。 */
    void sendBpmMessage(DingtalkMessageSendReqDTO message);

    /** 供调用方已确认提交成功的 afterCompletion 回调使用，不再登记事务回调。 */
    void sendBpmMessageAfterCompletion(DingtalkMessageSendReqDTO message);
}