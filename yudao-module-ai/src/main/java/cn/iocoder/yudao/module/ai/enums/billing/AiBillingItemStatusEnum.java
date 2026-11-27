package cn.iocoder.yudao.module.ai.enums.billing;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** AI 计费子项状态。 */
@AllArgsConstructor
@Getter
public enum AiBillingItemStatusEnum {
    RESERVED(10), SETTLED(20), RELEASED(30);
    private final Integer status;
}