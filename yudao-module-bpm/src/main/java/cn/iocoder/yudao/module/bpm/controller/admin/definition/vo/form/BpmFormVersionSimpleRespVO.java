package cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 已发布动态表单版本精简 Response VO")
@Data
public class BpmFormVersionSimpleRespVO {
    private Long id;
    private Long formId;
    private String name;
    private Integer versionNo;
}
