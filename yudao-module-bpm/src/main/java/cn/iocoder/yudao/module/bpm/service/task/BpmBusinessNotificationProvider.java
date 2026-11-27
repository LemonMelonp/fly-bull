package cn.iocoder.yudao.module.bpm.service.task;

import java.time.Instant;

/** 可选业务通知元数据；只读业务计划，不修改引擎截止时间和定时器。 */
public interface BpmBusinessNotificationProvider {
    Instant deadline(Long tenantId, String processInstanceId, String nodeKey);
}