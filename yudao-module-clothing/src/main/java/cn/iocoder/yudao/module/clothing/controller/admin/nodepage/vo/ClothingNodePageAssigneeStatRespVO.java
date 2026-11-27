package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import lombok.Data;

@Data
public class ClothingNodePageAssigneeStatRespVO {

    /** 被分配人员用户 ID */
    private Long userId;

    /** 被分配人员姓名 */
    private String nickname;

    /** 当前进行中任务数 */
    private Integer runningCount;

}
