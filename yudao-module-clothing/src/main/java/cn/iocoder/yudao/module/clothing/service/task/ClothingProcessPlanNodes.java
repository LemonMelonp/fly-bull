package cn.iocoder.yudao.module.clothing.service.task;

import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.FlowElementsContainer;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.SubProcess;
import org.flowable.bpmn.model.UserTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnModelConstants.START_USER_NODE_ID;

/** 按连线而非 XML 中的声明顺序收集业务任务；多实例节点只设置一份计划。 */
final class ClothingProcessPlanNodes {

    private ClothingProcessPlanNodes() { }

    static List<Map<String, Object>> fromModel(BpmnModel model) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        if (model != null && model.getMainProcess() != null) {
            visitContainer(model.getMainProcess(), new HashSet<>(), nodes);
        }
        return nodes;
    }

    private static void visitContainer(FlowElementsContainer container, Set<String> visited,
                                       List<Map<String, Object>> nodes) {
        for (FlowElement element : container.getFlowElements()) {
            if (element instanceof StartEvent) {
                visit(element, container, visited, nodes);
            }
        }
    }

    private static void visit(FlowElement element, FlowElementsContainer container, Set<String> visited,
                              List<Map<String, Object>> nodes) {
        if (!(element instanceof FlowNode node) || !visited.add(node.getId())) {
            return;
        }
        if (node instanceof UserTask && !START_USER_NODE_ID.equals(node.getId())) {
            String name = node.getName() == null || node.getName().isBlank() ? node.getId() : node.getName();
            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("nodeKey", node.getId());
            plan.put("nodeName", name);
            plan.put("description", node.getDocumentation() == null || node.getDocumentation().isBlank()
                    ? name : node.getDocumentation());
            nodes.add(plan);
        }
        if (node instanceof SubProcess subProcess) {
            visitContainer(subProcess, visited, nodes);
        }
        node.getOutgoingFlows().forEach(flow -> visit(container.getFlowElement(flow.getTargetRef()),
                container, visited, nodes));
    }
}
