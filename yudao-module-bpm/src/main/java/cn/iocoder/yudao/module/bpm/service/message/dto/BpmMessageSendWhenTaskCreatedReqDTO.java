package cn.iocoder.yudao.module.bpm.service.message.dto;

import lombok.Data;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/**
 * BPM 发送任务被分配 Request DTO
 */
@Data
public class BpmMessageSendWhenTaskCreatedReqDTO {

    private String transferActor;
    private String transferTarget;
    private String transferReason;

    /** 仅由本次退回创建的任务局部来源赋值，不根据历史状态推断。 */
    private boolean returned;
    private String returner;
    private String returnReason;
    /** 自启用计数起、同实例同目标节点的累计次数；旧任务未知时保持 null。 */
    private Long returnCount;

    /** Flowable 任务的真实到期时间；未设置时为 null。 */
    private java.time.Instant dueTime;

    /**
     * 流程实例的编号
     */
    @NotEmpty(message = "流程实例的编号不能为空")
    private String processInstanceId;
    /**
     * 流程实例的名字
     */
    @NotEmpty(message = "流程实例的名字不能为空")
    private String processInstanceName;
    @NotNull(message = "发起人的用户编号")
    private Long startUserId;
    @NotEmpty(message = "发起人的昵称")
    private String startUserNickname;

    /**
     * 流程任务的编号
     */
    @NotEmpty(message = "流程任务的编号不能为空")
    private String taskId;
    /**
     * 流程任务的名字
     */
    @NotEmpty(message = "流程任务的名字不能为空")
    private String taskName;

    /**
     * 审批人的用户编号
     */
    @NotNull(message = "审批人的用户编号不能为空")
    private Long assigneeUserId;

}
