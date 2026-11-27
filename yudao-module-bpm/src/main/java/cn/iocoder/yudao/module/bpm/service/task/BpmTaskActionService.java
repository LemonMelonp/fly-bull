package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionRunReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionRunRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action.BpmTaskActionStateRespVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.service.definition.dto.BpmFormInputBinding;
import org.flowable.task.api.Task;

import java.util.Map;

public interface BpmTaskActionService {

    BpmTaskActionRunRespVO execute(Task task, BpmTaskActionRunReqVO reqVO);

    BpmTaskActionStateRespVO getState(String taskId, String actionKey);

    Object resolveBindingValue(Task currentTask, BpmFormInputBinding binding);

    void createNodeSnapshot(Task task, BpmFormVersionDO formVersion, Map<String, Object> formData);

}
