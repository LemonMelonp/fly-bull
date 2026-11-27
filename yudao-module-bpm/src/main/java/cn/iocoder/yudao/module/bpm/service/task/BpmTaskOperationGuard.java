package cn.iocoder.yudao.module.bpm.service.task;

/** HTTP 人工操作的业务权限扩展，不拦截流程引擎内部自动审批。 */
public interface BpmTaskOperationGuard {
    void validate(Long userId, String taskId, String operation);

    /** 与真实待办创建同事务初始化业务状态，不能用当前最新模型补写旧任务。 */
    default void taskCreated(org.flowable.task.api.Task task) { }
    default boolean requiresManualHandling(org.flowable.task.api.Task task) { return false; }

    /** 在转办事务中执行；实现负责锁定业务及校验目标权限与历史资产可接管性。 */
    default void beforeTransfer(Long userId, Long targetUserId, String taskId) {
        validate(userId, taskId, "transfer");
    }
}
