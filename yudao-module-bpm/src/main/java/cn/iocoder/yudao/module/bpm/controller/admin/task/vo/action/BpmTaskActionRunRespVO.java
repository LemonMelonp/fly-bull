package cn.iocoder.yudao.module.bpm.controller.admin.task.vo.action;

import lombok.Data;
import lombok.experimental.Accessors;

@Data
@Accessors(chain = true)
public class BpmTaskActionRunRespVO {
    private Long runId;
    private String status;
}
