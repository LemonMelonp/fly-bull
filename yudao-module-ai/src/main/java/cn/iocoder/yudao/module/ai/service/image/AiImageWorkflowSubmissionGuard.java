package cn.iocoder.yudao.module.ai.service.image;

import java.util.Map;

/** 在真实入库事务内执行；实现必须先锁业务行，再校验当前任务和发布表单范围。 */
public interface AiImageWorkflowSubmissionGuard {
    boolean validate(Long userId, Map<?, ?> context);
}