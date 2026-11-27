package cn.iocoder.yudao.module.clothing.controller.admin.task.vo;

import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmApprovalDetailRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import lombok.Data;

import java.util.List;

@Data
public class ClothingProcessDetailRespVO {
    private BpmApprovalDetailRespVO approvalDetail;
    private List<ReworkRecord> reworkHistory;
    public record ReworkRecord(String taskId, String sourceNodeName, String targetNodeName,
                               String reason, String operatorName, java.util.Date operateTime) { }
    private List<BpmTaskRespVO> tasks;
    /** 来自实例部署模型，仅供详情展示，不参与审批。 */
    private java.util.Map<String, String> nodeApprovalModes;
    private java.util.Map<String, TaskParticipation> taskParticipation;
    public record TaskParticipation(String roundId, boolean orSignCanceled) { }
    private java.util.Map<String, Long> nodeEffectiveDurations;
    private java.util.Map<String, Long> taskEffectiveDurations;
    private java.util.Map<String, cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.Info> taskClaims;
}
