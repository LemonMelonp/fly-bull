package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import org.flowable.engine.TaskService;
import org.flowable.engine.HistoryService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import java.util.*;

/** 独立版本类型，绝不从旧文本昵称猜测用户身份。 */
@Service
public class BpmTaskTransferRecordService {
    public static final String TYPE = "TASK_TRANSFER_V1";
    @Resource private TaskService taskService;
    @Resource private HistoryService historyService;

    public record Record(String id, String taskId, String processInstanceId, Long fromUserId,
                         String fromNickname, Long toUserId, String toNickname, String reason, Date createTime) { }

    public void record(Task task, AdminUserRespDTO from, AdminUserRespDTO to, String reason) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("schemaVersion", 1); payload.put("fromUserId", from.getId());
        payload.put("fromNickname", from.getNickname()); payload.put("toUserId", to.getId());
        payload.put("toNickname", to.getNickname()); payload.put("reason", reason);
        taskService.addComment(task.getId(), task.getProcessInstanceId(), TYPE, JsonUtils.toJsonString(payload));
        taskService.setVariablesLocal(task.getId(), Map.of("notificationTransferFromUserId", from.getId(),
                "notificationTransferToUserId", to.getId(), "notificationTransferReason", reason == null ? "" : reason));
    }

    public PageResult<Record> page(Long userId, String taskId, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("页码须大于零，分页大小为1至100");
        var task = historyService.createHistoricTaskInstanceQuery().taskId(taskId)
                .taskTenantId(FlowableUtils.getTenantId()).singleResult();
        if (task == null) throw new IllegalArgumentException("任务不存在或无权查看");
        var process = historyService.createHistoricProcessInstanceQuery().processInstanceId(task.getProcessInstanceId())
                .processInstanceTenantId(FlowableUtils.getTenantId()).singleResult();
        boolean own = Objects.equals(task.getAssignee(), String.valueOf(userId))
                || process != null && Objects.equals(process.getStartUserId(), String.valueOf(userId));
        if (!own) own = taskService.createTaskQuery().processInstanceId(task.getProcessInstanceId())
                .taskTenantId(FlowableUtils.getTenantId()).taskAssignee(String.valueOf(userId)).count() > 0;
        // 只允许本任务实际参与过转办的用户读取记录，不扩张为整个流程任意历史参与者。
        var comments = taskService.getTaskComments(taskId, TYPE);
        if (!own) own = comments.stream().anyMatch(comment -> {
            Map<?, ?> data = JsonUtils.parseObject(comment.getFullMessage(), Map.class);
            return Objects.equals(String.valueOf(userId), String.valueOf(data.get("fromUserId")))
                    || Objects.equals(String.valueOf(userId), String.valueOf(data.get("toUserId")));
        });
        if (!own) throw new IllegalArgumentException("无权查看该任务转办记录");
        var rows = comments.stream().sorted(Comparator.comparing(org.flowable.engine.task.Comment::getTime)
                .thenComparing(org.flowable.engine.task.Comment::getId).reversed()).skip((long) (pageNo - 1) * pageSize)
                .limit(pageSize).map(comment -> {
                    Map<?, ?> data = JsonUtils.parseObject(comment.getFullMessage(), Map.class);
                    return new Record(comment.getId(), taskId, task.getProcessInstanceId(),
                            Long.valueOf(String.valueOf(data.get("fromUserId"))), (String) data.get("fromNickname"),
                            Long.valueOf(String.valueOf(data.get("toUserId"))), (String) data.get("toNickname"),
                            (String) data.get("reason"), comment.getTime());
                }).toList();
        return new PageResult<>(rows, (long) comments.size());
    }
}