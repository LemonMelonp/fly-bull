package cn.iocoder.yudao.module.clothing.service.task;

import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElementsContainer;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.SubProcess;
import org.flowable.bpmn.model.UserTask;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.START_USER_NODE_ID;
import static org.junit.jupiter.api.Assertions.*;

class ClothingProcessPlanNodesTest {

    @Test
    void readsAllTwentyFourStagesInFlowOrderInsteadOfXmlDeclarationOrder() {
        Process process = new Process();
        StartEvent start = new StartEvent();
        start.setId("start");
        process.addFlowElement(start);
        List<UserTask> tasks = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            tasks.add(task("Activity_" + i, "Stage " + i));
        }
        tasks.get(0).setDocumentation("Delivery instructions");
        List<UserTask> declarations = new ArrayList<>(tasks);
        Collections.reverse(declarations);
        declarations.forEach(process::addFlowElement);
        link(process, start, tasks.get(0));
        for (int i = 1; i < tasks.size(); i++) {
            link(process, tasks.get(i - 1), tasks.get(i));
        }

        var plans = ClothingProcessPlanNodes.fromModel(model(process));

        assertEquals(24, plans.size());
        for (int i = 0; i < tasks.size(); i++) {
            assertEquals("Activity_" + i, plans.get(i).get("nodeKey"));
            assertEquals("Stage " + i, plans.get(i).get("nodeName"));
        }
        assertEquals("Delivery instructions", plans.get(0).get("description"));
        assertEquals("Stage 1", plans.get(1).get("description"));
    }

    @Test
    void skipsStartUserAndOrphansAndCollectsMultiInstanceAndCyclicBranchesOnce() {
        Process process = new Process();
        StartEvent start = new StartEvent();
        start.setId("start");
        UserTask initiator = task(START_USER_NODE_ID, "Initiator");
        UserTask first = task("first", "First");
        first.setLoopCharacteristics(new MultiInstanceLoopCharacteristics());
        UserTask second = task("second", "Second");
        UserTask otherBranch = task("other", null);
        process.addFlowElement(start);
        process.addFlowElement(initiator);
        process.addFlowElement(first);
        process.addFlowElement(second);
        process.addFlowElement(otherBranch);
        process.addFlowElement(task("orphan", "Orphan"));
        link(process, start, initiator);
        link(process, initiator, first);
        link(process, first, second);
        link(process, second, first);
        link(process, initiator, otherBranch);
        link(process, otherBranch, second);

        var plans = ClothingProcessPlanNodes.fromModel(model(process));

        assertEquals(List.of("first", "second", "other"),
                plans.stream().map(plan -> plan.get("nodeKey")).toList());
        assertEquals("other", plans.get(2).get("nodeName"));
    }

    @Test
    void visitsEmbeddedSubprocessBeforeFollowingStage() {
        Process process = new Process();
        StartEvent start = new StartEvent();
        start.setId("start");
        SubProcess subprocess = new SubProcess();
        subprocess.setId("subprocess");
        StartEvent innerStart = new StartEvent();
        innerStart.setId("innerStart");
        UserTask inner = task("inner", "Inner");
        subprocess.addFlowElement(innerStart);
        subprocess.addFlowElement(inner);
        link(subprocess, innerStart, inner);
        UserTask last = task("last", "Last");
        process.addFlowElement(start);
        process.addFlowElement(subprocess);
        process.addFlowElement(last);
        link(process, start, subprocess);
        link(process, subprocess, last);

        var plans = ClothingProcessPlanNodes.fromModel(model(process));

        assertEquals(List.of("inner", "last"),
                plans.stream().map(plan -> plan.get("nodeKey")).toList());
    }

    @Test
    void handlesMissingModelOrBusinessTasks() {
        assertTrue(ClothingProcessPlanNodes.fromModel(null).isEmpty());
        assertTrue(ClothingProcessPlanNodes.fromModel(new BpmnModel()).isEmpty());
        assertTrue(ClothingProcessPlanNodes.fromModel(model(new Process())).isEmpty());
    }

    private static BpmnModel model(Process process) {
        process.setId("clothing_new_product");
        BpmnModel model = new BpmnModel();
        model.addProcess(process);
        return model;
    }

    private static UserTask task(String id, String name) {
        UserTask task = new UserTask();
        task.setId(id);
        task.setName(name);
        return task;
    }

    private static void link(FlowElementsContainer container, FlowNode source, FlowNode target) {
        SequenceFlow flow = new SequenceFlow(source.getId(), target.getId());
        flow.setId(source.getId() + "_" + target.getId());
        container.addFlowElement(flow);
        source.getOutgoingFlows().add(flow);
        target.getIncomingFlows().add(flow);
    }
}
