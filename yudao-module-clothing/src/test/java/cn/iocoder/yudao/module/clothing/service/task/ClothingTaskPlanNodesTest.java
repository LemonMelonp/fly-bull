package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.bpm.service.definition.BpmProcessDefinitionService;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.repository.ProcessDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.TASK_PLAN_MODEL_UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClothingTaskPlanNodesTest {

    @InjectMocks private ClothingTaskServiceImpl service;
    @Mock private BpmProcessDefinitionService processDefinitionService;
    private AutoCloseable mocks;

    @BeforeEach
    void setup() {
        mocks = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void cleanup() throws Exception {
        mocks.close();
    }

    @Test
    void usesSameActivePublishedDefinitionAsTaskCreationAndKeepsActualNodeId() {
        ProcessDefinition definition = mock(ProcessDefinition.class);
        when(definition.getId()).thenReturn("published-24");
        when(processDefinitionService.getActiveProcessDefinition("clothing_new_product"))
                .thenReturn(definition);
        StartEvent start = new StartEvent();
        start.setId("start");
        UserTask delivery = new UserTask();
        delivery.setId("Activity_cfg_sample_delivery");
        delivery.setName("Sample delivery");
        SequenceFlow flow = new SequenceFlow(start.getId(), delivery.getId());
        flow.setId("flow");
        start.getOutgoingFlows().add(flow);
        Process process = new Process();
        process.setId("clothing_new_product");
        process.addFlowElement(start);
        process.addFlowElement(delivery);
        process.addFlowElement(flow);
        BpmnModel model = new BpmnModel();
        model.addProcess(process);
        when(processDefinitionService.getProcessDefinitionBpmnModel("published-24")).thenReturn(model);

        var plans = service.getPlanNodes();

        assertEquals(1, plans.size());
        assertEquals(delivery.getId(), plans.get(0).get("nodeKey"));
        assertEquals(delivery.getName(), plans.get(0).get("nodeName"));
        verify(processDefinitionService).getActiveProcessDefinition("clothing_new_product");
        verify(processDefinitionService).getProcessDefinitionBpmnModel("published-24");
    }

    @Test
    void rejectsUnavailableModelInsteadOfReturningOldHardcodedStages() {
        var error = assertThrows(ServiceException.class, service::getPlanNodes);
        assertEquals(TASK_PLAN_MODEL_UNAVAILABLE.getCode(), error.getCode());
        verify(processDefinitionService, never()).getProcessDefinitionBpmnModel(anyString());
    }

    @Test
    void rejectsModelWithoutBusinessTasks() {
        ProcessDefinition definition = mock(ProcessDefinition.class);
        when(definition.getId()).thenReturn("empty");
        when(processDefinitionService.getActiveProcessDefinition("clothing_new_product"))
                .thenReturn(definition);
        when(processDefinitionService.getProcessDefinitionBpmnModel("empty")).thenReturn(new BpmnModel());

        assertEquals(TASK_PLAN_MODEL_UNAVAILABLE.getCode(),
                assertThrows(ServiceException.class, service::getPlanNodes).getCode());
    }
}
