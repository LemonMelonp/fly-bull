package cn.iocoder.yudao.module.bpm.enums.definition;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum BpmFormVersionStatusEnum {
    DRAFT(0, "草稿"),
    PUBLISHED(1, "已发布"),
    RETIRED(2, "已停用");

    private final Integer status;
    private final String name;
}
