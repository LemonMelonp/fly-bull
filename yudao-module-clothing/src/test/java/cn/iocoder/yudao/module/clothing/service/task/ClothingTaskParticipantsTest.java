package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.clothing.controller.admin.task.vo.ClothingProcessDetailRespVO;
import org.flowable.bpmn.model.*;
import org.flowable.engine.*;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ClothingTaskParticipantsTest {
    private static ProcessEngine engine;
    private static ClothingTaskParticipants participants;
    @BeforeAll static void start() {
        var config = new StandaloneInMemProcessEngineConfiguration();
        config.setJdbcUrl("jdbc:h2:mem:participants_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        config.setAsyncExecutorActivate(false);
        engine = config.buildProcessEngine();
        participants = new ClothingTaskParticipants();
        org.springframework.test.util.ReflectionTestUtils.setField(participants, "runtimeService", engine.getRuntimeService());
        org.springframework.test.util.ReflectionTestUtils.setField(participants, "taskService", engine.getTaskService());
        engine.getRuntimeService().addEventListener(new org.flowable.engine.delegate.event.AbstractFlowableEngineEventListener() {
            @Override protected void taskCreated(org.flowable.common.engine.api.delegate.event.FlowableEngineEntityEvent event) {
                participants.taskCreated((org.flowable.task.api.Task) event.getEntity());
            }
        }, org.flowable.common.engine.api.delegate.event.FlowableEngineEventType.TASK_CREATED);
    }
    @AfterAll static void stop() { if (engine != null) engine.close(); }

    @ParameterizedTest @ValueSource(strings = {"ANY", "ALL", "SEQUENTIAL", "SINGLE"})
    void groupsRealEngineRoundsAndSeparatesReturn(String mode) {
        BpmnModel model = model(mode);
        String deployment = engine.getRepositoryService().createDeployment().addBpmnModel("participants.bpmn", model).deploy().getId();
        String definition = engine.getRepositoryService().createProcessDefinitionQuery().deploymentId(deployment).singleResult().getId();
        String instance = engine.getRuntimeService().startProcessInstanceById(definition, Map.of("users", List.of("1", "2"))).getId();
        String firstTask = tasks(instance, "review").get(0).getId();
        var first = info(instance, model);
        assertEquals(mode, first.getNodeApprovalModes().get("review"));
        String firstRound = first.getTaskParticipation().get(firstTask).roundId();
        assertNotNull(firstRound, () -> engine.getHistoryService().createHistoricActivityInstanceQuery().processInstanceId(instance).list()
                .stream().map(a -> a.getActivityId() + ":" + a.getActivityType() + ":" + a.getExecutionId()).toList().toString());
        assertEquals(1, first.getTaskParticipation().values().stream().map(p -> p.roundId()).distinct().count());
        // 升级前已创建的待办没有标识，仍应通过运行时根执行识别同一轮。
        var active = tasks(instance, "review");
        active.forEach(task -> engine.getTaskService().removeVariableLocal(task.getId(), ClothingTaskParticipants.ROUND_VARIABLE));
        var legacy = info(instance, model);
        active.forEach(task -> assertEquals(firstRound, legacy.getTaskParticipation().get(task.getId()).roundId()));
        active.forEach(participants::taskCreated);
        while (!tasks(instance, "review").isEmpty()) engine.getTaskService().complete(tasks(instance, "review").get(0).getId());
        var finished = info(instance, model);
        var history = engine.getHistoryService().createHistoricTaskInstanceQuery().processInstanceId(instance).taskDefinitionKey("review").list();
        history.forEach(task -> assertEquals(firstRound, finished.getTaskParticipation().get(task.getId()).roundId()));
        assertEquals("ANY".equals(mode) ? 1 : 0, finished.getTaskParticipation().values().stream().filter(p -> p.orSignCanceled()).count());
        engine.getRuntimeService().createChangeActivityStateBuilder().processInstanceId(instance).moveActivityIdTo("after", "review").changeState();
        var next = info(instance, model);
        String nextRound = next.getTaskParticipation().get(tasks(instance, "review").get(0).getId()).roundId();
        assertNotNull(nextRound);
        assertNotEquals(firstRound, nextRound);
        history.forEach(task -> assertEquals(firstRound, next.getTaskParticipation().get(task.getId()).roundId()));
        var missingHistory = new ClothingProcessDetailRespVO();
        participants.populate(missingHistory, model, history);
        if (!"SINGLE".equals(mode)) assertTrue(missingHistory.getTaskParticipation().values().stream().allMatch(p -> p.roundId() == null));
    }

    private List<org.flowable.task.api.Task> tasks(String instance, String node) {
        return engine.getTaskService().createTaskQuery().processInstanceId(instance).taskDefinitionKey(node).list();
    }
    private ClothingProcessDetailRespVO info(String instance, BpmnModel model) {
        var result = new ClothingProcessDetailRespVO();
        participants.populate(result, model,
                engine.getHistoryService().createHistoricTaskInstanceQuery().processInstanceId(instance).includeTaskLocalVariables().list());
        return result;
    }
    private BpmnModel model(String mode) {
        var model = new BpmnModel(); var process = new org.flowable.bpmn.model.Process(); process.setId("clothing_new_product"); model.addProcess(process);
        var start = new StartEvent(); start.setId("start");
        var review = new UserTask(); review.setId("review"); review.setAssignee("1");
        if (!"SINGLE".equals(mode)) {
            var loop = new MultiInstanceLoopCharacteristics(); loop.setSequential("SEQUENTIAL".equals(mode));
            loop.setInputDataItem("${users}"); loop.setElementVariable("user");
            loop.setCompletionCondition("ANY".equals(mode) ? "${nrOfCompletedInstances>0}" : "${nrOfCompletedInstances>=nrOfInstances}");
            review.setLoopCharacteristics(loop); review.setAssignee("${user}");
        }
        var after = new UserTask(); after.setId("after");
        var end = new EndEvent(); end.setId("end");
        List<FlowNode> nodes = List.of(start, review, after, end); nodes.forEach(process::addFlowElement);
        for (int i = 1; i < nodes.size(); i++) {
            var flow = new SequenceFlow(nodes.get(i - 1).getId(), nodes.get(i).getId()); flow.setId("f" + i); process.addFlowElement(flow);
        }
        return model;
    }
}
