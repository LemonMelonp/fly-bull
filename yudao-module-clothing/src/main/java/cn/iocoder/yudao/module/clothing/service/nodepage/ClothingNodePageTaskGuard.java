package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskOperationGuard;
import cn.iocoder.yudao.module.clothing.enums.ClothingTaskNodeEnum;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import jakarta.annotation.Resource;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.TaskInfo;
import org.springframework.stereotype.Service;
import java.util.Objects;
import java.util.Map;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.*;

/** 新增动态节点不能通过通用 BPM 接口绕过办理权限；旧固定节点维持原入口权限。 */
@Service
public class ClothingNodePageTaskGuard implements BpmTaskOperationGuard {
    @Resource private RepositoryService repositoryService;
    @Resource private TaskService flowableTaskService;
    @Resource private HistoryService historyService;
    @Resource private ClothingNodePageService nodePageService;
    @Resource private ClothingTaskMapper taskMapper;

    @Override
    public void validate(Long userId, String taskId, String operation) {
        if ("withdraw".equals(operation)) {
            var task = historyService.createHistoricTaskInstanceQuery().taskId(taskId)
                    .taskTenantId(FlowableUtils.getTenantId()).finished().singleResult();
            validateTask(userId, task, false, operation);
            return;
        }
        var task = flowableTaskService.createTaskQuery().taskId(taskId)
                .taskTenantId(FlowableUtils.getTenantId()).singleResult();
        validateTask(userId, task, task != null && task.isSuspended(), operation);
    }

    private void validateTask(Long userId, TaskInfo task, boolean suspended, String operation) {
        if (task == null || ClothingTaskNodeEnum.fromKey(task.getTaskDefinitionKey()) != null) return;
        var definition = repositoryService.getProcessDefinition(task.getProcessDefinitionId());
        if (!ClothingTaskService.PROCESS_DEFINITION_KEY.equals(definition.getKey())) return;
        var bpmnModel = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        var page = ClothingNodePageConfig.read(bpmnModel).stream()
                .filter(item -> item.nodeKey().equals(task.getTaskDefinitionKey())).findFirst().orElse(null);
        if (page == null) return; // 未启用页面配置的节点继续遵循原 BPM 权限规则。
        var model = repositoryService.createModelQuery().modelTenantId(FlowableUtils.getTenantId())
                .modelKey(definition.getKey()).singleResult();
        if (model == null || userId == null || !String.valueOf(userId).equals(task.getAssignee()) || suspended)
            throw exception(TASK_ACCESS_DENIED);
        var current = nodePageService.getConfig(userId, model.getId(), page.config().getPageCode());
        if (!Boolean.TRUE.equals(current.getCanHandle()) || !Objects.equals(current.getNodeKey(), task.getTaskDefinitionKey()))
            throw exception(TASK_ACCESS_DENIED);
        ClothingTaskDO business = taskMapper.selectOne(ClothingTaskDO::getProcessInstanceId, task.getProcessInstanceId());
        if (business == null) throw exception(TASK_ACCESS_DENIED);
        if (Boolean.TRUE.equals(business.getFrozen())) throw exception(TASK_FROZEN);
        validateButton(repositoryService, task, operation);
    }

    static void validateButton(RepositoryService repositoryService, TaskInfo task, String operation) {
        Integer button = Map.of("approve", 1, "reject", 2, "transfer", 3, "delegate", 4, "sign", 5, "return", 6, "copy", 7).get(operation);
        if (button == null) return;
        var settings = BpmnModelUtils.parseButtonsSetting(repositoryService.getBpmnModel(task.getProcessDefinitionId()), task.getTaskDefinitionKey());
        if (settings != null && settings.get(button) != null && Boolean.FALSE.equals(settings.get(button).getEnable()))
            throw exception(TASK_ACCESS_DENIED);
    }
}
