package cn.iocoder.yudao.module.clothing.service.task;

import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEvent;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEventListener;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

@Component
public class ClothingTaskStatusListener extends BpmProcessInstanceStatusEventListener {

    @Resource
    private ClothingTaskService taskService;

    @Override
    protected String getProcessDefinitionKey() {
        return ClothingTaskService.PROCESS_DEFINITION_KEY;
    }

    @Override
    protected void onEvent(BpmProcessInstanceStatusEvent event) {
        taskService.updateProcessStatus(Long.valueOf(event.getBusinessKey()), event.getStatus());
    }

}
