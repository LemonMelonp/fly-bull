package cn.iocoder.yudao.module.system.dal.dataobject.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 已受理仅代表钉钉接受请求，不代表送达；不自动重试。 */
@TableName("system_dingtalk_message_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class DingtalkMessageLogDO extends TenantBaseDO {
    @TableId
    private Long id;
    private Long userId;
    private Long clientId;
    private String corpId;
    private String businessKey;
    private String title;
    private String content;
    private String url;
    /** 0 待发，1 已受理，2 失败。 */
    private Integer status;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long taskId;
    /** 仅保存本地固定提示，不保存异常原文或钉钉 errmsg。 */
    private String errorMessage;
}