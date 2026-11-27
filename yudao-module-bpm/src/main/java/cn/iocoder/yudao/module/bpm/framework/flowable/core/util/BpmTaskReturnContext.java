package cn.iocoder.yudao.module.bpm.framework.flowable.core.util;

import org.flowable.task.service.impl.persistence.entity.TaskEntity;

import java.util.Map;

/**
 * 仅覆盖本次同步 changeState 的退回任务创建，不使用会污染后续节点的流程变量。
 * 任务尚未 flush 时直接写事件实体；变量和任务一起提交或回滚。
 */
public final class BpmTaskReturnContext implements AutoCloseable {

    private static final ThreadLocal<BpmTaskReturnContext> CURRENT = new ThreadLocal<>();

    public static final String COUNTS_VARIABLE = "notificationReturnCountsV1";

    /** 仅在真实退回业务事务内调用；流程级变量独立于款式批次，重提/重分配不重置。 */
    public static long incrementCount(org.flowable.engine.RuntimeService runtimeService, String instanceId, String targetKey) {
        Object stored = runtimeService.getVariable(instanceId, COUNTS_VARIABLE);
        Map<String, Long> counts = new java.util.HashMap<>();
        if (stored instanceof Map<?, ?> values) {
            values.forEach((key, value) -> counts.put((String) key, ((Number) value).longValue()));
        } else if (stored != null) {
            throw new IllegalStateException("退回计数变量格式不正确");
        }
        long next = Math.addExact(counts.getOrDefault(targetKey, 0L), 1L);
        counts.put(targetKey, next);
        runtimeService.setVariable(instanceId, COUNTS_VARIABLE, counts);
        return next;
    }

    private final BpmTaskReturnContext previous;
    private final String instanceId;
    private final String targetKey;
    private final Map<String, Object> variables;

    private BpmTaskReturnContext(String instanceId, String targetKey, Map<String, Object> variables) {
        this.previous = CURRENT.get();
        this.instanceId = instanceId;
        this.targetKey = targetKey;
        this.variables = Map.copyOf(variables);
    }

    public static BpmTaskReturnContext open(String instanceId, String targetKey, Map<String, Object> variables) {
        BpmTaskReturnContext context = new BpmTaskReturnContext(instanceId, targetKey, variables);
        CURRENT.set(context);
        return context;
    }

    public static void markCreatedTask(TaskEntity task) {
        BpmTaskReturnContext context = CURRENT.get();
        if (context != null && context.instanceId.equals(task.getProcessInstanceId())
                && context.targetKey.equals(task.getTaskDefinitionKey())) {
            task.setVariablesLocal(context.variables);
        }
    }

    @Override
    public void close() {
        // 支持嵌套调用；最外层必须 remove，线程池复用不能携带旧的退回来源。
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }
}