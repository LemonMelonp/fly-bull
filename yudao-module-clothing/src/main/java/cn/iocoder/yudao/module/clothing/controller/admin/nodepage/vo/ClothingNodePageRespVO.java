package cn.iocoder.yudao.module.clothing.controller.admin.nodepage.vo;

import cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig;
import lombok.Data;

@Data
public class ClothingNodePageRespVO {
    private String modelId;
    private String pageCode;
    private String nodeKey;
    private String nodeName;
    /** 稳定业务节点标识；nodeKey 仍保留真实 BPMN 节点 ID，不能用于替代任务绑定。 */
    private String businessNodeKey;
    private ClothingNodePageConfig config;
    private Long menuId;
    private String queryPermission;
    private String handlePermission;
    private Boolean canHandle;
    private String downloadPermission;
    private String freezePermission;
    private String unfreezePermission;
    private Boolean canDownload;
    private Boolean canFreeze;
    private Boolean canUnfreeze;
}
