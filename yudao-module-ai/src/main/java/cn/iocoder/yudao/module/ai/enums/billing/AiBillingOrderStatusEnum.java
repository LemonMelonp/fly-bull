package cn.iocoder.yudao.module.ai.enums.billing;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** AI 计费订单状态。 */
@AllArgsConstructor
@Getter
public enum AiBillingOrderStatusEnum {
    RESERVED(10, "预占中"),
    PARTIAL_SUCCESS(20, "部分成功"),
    SUCCESS(30, "已完成"),
    RELEASED(40, "已释放");

    private final Integer status;
    private final String name;
}