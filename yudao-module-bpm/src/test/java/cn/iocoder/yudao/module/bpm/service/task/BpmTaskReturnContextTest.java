package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmTaskReturnContext;
import org.flowable.task.service.impl.persistence.entity.TaskEntity;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BpmTaskReturnContextTest {

    private TaskEntity task(String instance, String node) {
        TaskEntity task = mock(TaskEntity.class);
        when(task.getProcessInstanceId()).thenReturn(instance);
        when(task.getTaskDefinitionKey()).thenReturn(node);
        return task;
    }

    @Test
    void restrictsInstanceAndTargetAndRestoresNestedContextOnFailure() {
        TaskEntity target = task("instance", "target");
        TaskEntity otherInstance = task("other", "target");
        TaskEntity nextNode = task("instance", "next");
        Map<String, Object> markers = Map.of("notificationReturnSourceTaskId", "source");
        try (var outer = BpmTaskReturnContext.open("instance", "target", markers)) {
            BpmTaskReturnContext.markCreatedTask(otherInstance);
            BpmTaskReturnContext.markCreatedTask(nextNode);
            assertThrows(IllegalStateException.class, () -> {
                try (var inner = BpmTaskReturnContext.open("other", "target", Map.of("nested", true))) {
                    BpmTaskReturnContext.markCreatedTask(target);
                    throw new IllegalStateException("模拟创建失败");
                }
            });
            verify(target, never()).setVariablesLocal(anyMap());
            BpmTaskReturnContext.markCreatedTask(target);
            verify(target).setVariablesLocal(markers);
        }
        BpmTaskReturnContext.markCreatedTask(target);
        verify(target, times(1)).setVariablesLocal(anyMap());
        verify(otherInstance, never()).setVariablesLocal(anyMap());
        verify(nextNode, never()).setVariablesLocal(anyMap());
    }

    @Test
    void simultaneousThreadsNeverShareReturnSources() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            var first = executor.submit(() -> concurrentReturn("source-1", barrier));
            var second = executor.submit(() -> concurrentReturn("source-2", barrier));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private Void concurrentReturn(String source, CyclicBarrier barrier) throws Exception {
        // 相同实例/节点仍需按线程隔离，屏障确保两个上下文同时存在。
        TaskEntity target = task("instance", "target");
        Map<String, Object> markers = Map.of("notificationReturnSourceTaskId", source);
        try (var ignored = BpmTaskReturnContext.open("instance", "target", markers)) {
            barrier.await(5, TimeUnit.SECONDS);
            BpmTaskReturnContext.markCreatedTask(target);
            verify(target).setVariablesLocal(markers);
            barrier.await(5, TimeUnit.SECONDS);
        }
        BpmTaskReturnContext.markCreatedTask(target);
        verify(target, times(1)).setVariablesLocal(anyMap());
        return null;
    }
}