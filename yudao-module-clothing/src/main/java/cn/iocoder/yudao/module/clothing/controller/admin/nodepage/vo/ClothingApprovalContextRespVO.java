package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import lombok.Data;

/** 审批中心只接受服务端解析的业务与页面绑定。 */
@Data
public class ClothingApprovalContextRespVO {
    private boolean clothing;
    private String message;
    private Long businessId;
    private String processInstanceId;
    private String taskId;
    private ClothingNodePageRespVO page;
    /** 当前业务基础信息，不代表历史节点提交快照。 */
    private BasicInfo basicInfo;

    @Data
    public static class BasicInfo {
        private String styleNo;
        private String developmentSeason;
        private String categoryName;
        private String mainPlatform;
        private String businessStatus;
    }
}