package cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo;

import jakarta.validation.constraints.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 兼容旧参数，省略时使用租户默认配置；不匹配时拒绝。 */
@Data
public class DingtalkReqVO {
    @Positive
    private Long clientId;
    @Size(max = 128) @Pattern(regexp = "^[a-zA-Z0-9_-]+$")
    private String corpId;

    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class Sync extends DingtalkReqVO {
        @NotNull @Positive
        private Long rootDeptId;
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class BindUser extends DingtalkReqVO {
        @NotNull @Positive
        private Long localUserId;
        @NotBlank @Size(max = 128) @Pattern(regexp = "^[a-zA-Z0-9_.@-]+$")
        private String dingtalkUserId;
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class BindDept extends DingtalkReqVO {
        @NotNull @Positive
        private Long localDeptId;
        @NotNull @Positive
        private Long dingtalkDeptId;
    }
}