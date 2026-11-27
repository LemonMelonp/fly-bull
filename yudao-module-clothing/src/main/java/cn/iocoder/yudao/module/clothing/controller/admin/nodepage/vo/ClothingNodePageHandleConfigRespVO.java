package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import lombok.Data;

/** 当前待办所绑定流程版本的办理配置，不能使用最新页面配置替代。 */
@Data
public class ClothingNodePageHandleConfigRespVO {
    private String handleMode;
    private Boolean confirmBeforeHandle;
    private String actionLabel;
    private cn.iocoder.yudao.module.clothing.service.task.ClothingTaskClaimState.Info claim;
}
