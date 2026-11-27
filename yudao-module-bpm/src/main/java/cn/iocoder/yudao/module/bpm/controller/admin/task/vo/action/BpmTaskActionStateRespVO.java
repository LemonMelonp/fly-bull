package cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.Map;

@Data
@Accessors(chain = true)
public class BpmTaskActionStateRespVO {
    private String taskId;
    private String actionKey;
    private Map<String, Object> outputs;
}
