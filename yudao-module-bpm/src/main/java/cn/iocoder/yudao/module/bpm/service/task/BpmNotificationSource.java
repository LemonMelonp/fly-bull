package cn.iocoder.yudao.module.bpm.service.task;

import java.util.Objects;

/** 只在一次已校验的提交命令内有效；持久来源由 execution/task local 保存，不使用全流程最近历史。 */
final class BpmNotificationSource implements AutoCloseable {
    static final String VARIABLE = "notificationSubmitterIdV1";
    private static final ThreadLocal<BpmNotificationSource> CURRENT = new ThreadLocal<>();
    private final BpmNotificationSource previous;
    private final String tenantId;
    private final String processInstanceId;
    private final Long actor;

    private BpmNotificationSource(String tenantId, String processInstanceId, Long actor) {
        this.previous = CURRENT.get();
        this.tenantId = tenantId;
        this.processInstanceId = processInstanceId;
        this.actor = actor == null ? 0L : actor;
        CURRENT.set(this);
    }

    static BpmNotificationSource open(String tenantId, String processInstanceId, Long actor) {
        return new BpmNotificationSource(tenantId, processInstanceId, actor);
    }

    static Long current(String tenantId, String processInstanceId) {
        var source = CURRENT.get();
        return source != null && Objects.equals(source.tenantId, tenantId)
                && Objects.equals(source.processInstanceId, processInstanceId) ? source.actor : null;
    }

    static Long userId(Object value) {
        return value instanceof Number number && number.longValue() > 0 ? number.longValue() : null;
    }

    /** 自动入口的零值也是显式来源，不能退化为其传入的受理人。 */
    static Long submitter(String tenantId, String processInstanceId, Long validatedUserId, Object persisted) {
        Long inherited = current(tenantId, processInstanceId);
        return inherited != null ? inherited : validatedUserId != null ? validatedUserId : userId(persisted);
    }

    @Override public void close() {
        if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
    }
}