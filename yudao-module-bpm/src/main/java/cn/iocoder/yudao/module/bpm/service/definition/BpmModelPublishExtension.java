package cn.iocoder.yudao.module.bpm.service.definition;

import org.flowable.bpmn.model.BpmnModel;
import org.flowable.engine.repository.Model;

/** 可选发布扩展；与流程部署处于同一事务，未启用的模型不产生副作用。 */
public interface BpmModelPublishExtension {
    void validate(Long userId, Model model, BpmnModel bpmnModel);
    void published(Long userId, Model model, BpmnModel bpmnModel, String definitionId);
}
