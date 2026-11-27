package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import jakarta.annotation.Resource;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Around;
import org.flowable.engine.HistoryService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Set;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.TASK_FROZEN;

/** 业务冻结不是引擎 suspend；所有人工可变入口在同事务内锁定业务记录，防止从通用待办绕过。 */
@Aspect
@Component
@Order(-10)
public class ClothingTaskFreezeGuard {
    private static final Set<String> MUTATIONS = Set.of("approveTask", "rejectTask", "returnTask", "transferTask",
            "delegateTask", "createSignTask", "deleteSignTask", "withdrawTask", "copyTask", "execute");
    @Resource private ClothingTaskMapper taskMapper;
    @Resource private TaskService flowableTaskService;
    @Resource private HistoryService historyService;
    @Resource private PlatformTransactionManager transactionManager;
    @Resource private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageReturnPolicy returnPolicy;
    @Resource private cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService styleAssignmentService;
    @Resource private cn.iocoder.yudao.module.clothing.service.nodepage.ClothingTaskClaimService claimService;
    @Resource @org.springframework.context.annotation.Lazy
    private cn.iocoder.yudao.module.clothing.service.evaluation.ClothingImageEvaluationService imageEvaluationService;

    @Around("execution(public * cn.iocoder.yudao.module.bpm.service.task.BpmTaskServiceImpl.*(..)) || "
            + "execution(public * cn.iocoder.yudao.module.bpm.service.task.BpmTaskActionServiceImpl.execute(..))")
    public Object guard(ProceedingJoinPoint point) throws Throwable {
        String name = point.getSignature().getName();
        if (!MUTATIONS.contains(name)) return point.proceed();
        Object[] args = point.getArgs();
        String instanceId;
        if ("execute".equals(name)) instanceId = ((Task) args[0]).getProcessInstanceId();
        else if ("returnTask".equals(name) && args.length == 5 && args[2] instanceof Task task)
            instanceId = task.getProcessInstanceId();
        else {
            String taskId = "withdrawTask".equals(name) ? (String) args[1]
                    : String.valueOf(args[1].getClass().getMethod("getId").invoke(args[1]));
            if ("withdrawTask".equals(name)) {
                var task = historyService.createHistoricTaskInstanceQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
                instanceId = task == null ? null : task.getProcessInstanceId();
            } else {
                var task = flowableTaskService.createTaskQuery().taskId(taskId).taskTenantId(FlowableUtils.getTenantId()).singleResult();
                instanceId = task == null ? null : task.getProcessInstanceId();
            }
        }
        if (instanceId == null || taskMapper.selectOne(ClothingTaskDO::getProcessInstanceId, instanceId) == null)
            return point.proceed(); // 其他业务流程维持原有事务和失败记录语义。
        RuntimeException[] actionFailure = new RuntimeException[1];
        Object result = new TransactionTemplate(transactionManager).execute(status -> {
            var business = taskMapper.selectInstanceForUpdate(instanceId);
            if (business != null && Boolean.TRUE.equals(business.getFrozen())) throw exception(TASK_FROZEN);
            try {
                if (Set.of("approveTask", "rejectTask", "returnTask", "delegateTask", "createSignTask", "execute").contains(name)) {
                    Task current = "execute".equals(name) ? (Task) args[0]
                            : "returnTask".equals(name) && args.length == 5 ? (Task) args[2]
                            : flowableTaskService.createTaskQuery().taskId(String.valueOf(
                                args[1].getClass().getMethod("getId").invoke(args[1])))
                                .taskTenantId(FlowableUtils.getTenantId()).singleResult();
                    claimService.requireClaimed("execute".equals(name)
                            ? cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId()
                            : (Long) args[0], current);
                }
                if ("execute".equals(name) && business != null) {
                    Task submitted = (Task) args[0];
                    styleAssignmentService.lockBatches(submitted);
                    Task current = flowableTaskService.createNativeTaskQuery()
                        .sql("SELECT * FROM ACT_RU_TASK WHERE ID_ = #{id} AND TENANT_ID_ = #{tenant} FOR UPDATE")
                        .parameter("id", submitted.getId()).parameter("tenant", FlowableUtils.getTenantId()).singleResult();
                    if (current == null || !java.util.Objects.equals(current.getAssignee(), submitted.getAssignee())
                        || current.isSuspended()) throw exception(cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.TASK_ACCESS_DENIED);
                }
                // 在业务行锁内校验，通用待办/API 也不能绕过已发布的退回白名单。
                if ("returnTask".equals(name) || "rejectTask".equals(name)) {
                    Task current = args.length == 5 ? (Task) args[2] : flowableTaskService.createTaskQuery()
                            .taskId(String.valueOf(args[1].getClass().getMethod("getId").invoke(args[1])))
                            .taskTenantId(FlowableUtils.getTenantId()).singleResult();
                    if (current != null) {
                        if ("returnTask".equals(name)) {
                            var request = (cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskReturnReqVO) args[args.length == 5 ? 4 : 1];
                            returnPolicy.validateReturn(current, request.getTargetTaskDefinitionKey(), request.getReason());
                        } else {
                            var request = (cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRejectReqVO) args[1];
                            returnPolicy.validateReject(current, args.length == 3 && Boolean.TRUE.equals(args[2]), request.getReason());
                        }
                    }
                }
                if (Set.of("approveTask", "rejectTask", "returnTask").contains(name)) {
                    Task evaluationTask = args.length == 5 ? (Task) args[2] : flowableTaskService.createTaskQuery()
                            .taskId(String.valueOf(args[1].getClass().getMethod("getId").invoke(args[1])))
                            .taskTenantId(FlowableUtils.getTenantId()).singleResult();
                    java.util.Map<String, Object> evaluationVariables = "approveTask".equals(name)
                            ? ((cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskApproveReqVO) args[1]).getVariables()
                            : java.util.Map.of();
                    imageEvaluationService.submit((Long) args[0], evaluationTask, evaluationVariables,
                            "approveTask".equals(name) ? "APPROVE" : "returnTask".equals(name) ? "RETURN" : "REJECT");
                }
                Object value = point.proceed();
                if (business != null && ("returnTask".equals(name) || "rejectTask".equals(name))) {
                    var active = flowableTaskService.createTaskQuery().processInstanceId(instanceId).active().list();
                    if (active.isEmpty()) {
                        taskMapper.updateById(new ClothingTaskDO().setId(business.getId()).setBusinessStatus("REJECT"));
                        taskMapper.clearCurrentNode(business.getId());
                    }
                    else taskMapper.updateById(new ClothingTaskDO().setId(business.getId()).setBusinessStatus("RUNNING")
                            .setCurrentNodeKey(active.get(0).getTaskDefinitionKey()).setCurrentNodeName(active.get(0).getName()));
                }
                return value;
            }
            catch (RuntimeException ex) {
                // 流程动作本来会保存 FAILED 记录后抛错，不能因锁事务把失败记录回滚掉。
                if ("execute".equals(name)) { actionFailure[0] = ex; return null; }
                throw ex;
            }
            catch (Error ex) { throw ex; }
            catch (Throwable ex) { throw new java.lang.reflect.UndeclaredThrowableException(ex); }
        });
        if (actionFailure[0] != null) throw actionFailure[0];
        return result;
    }
}
