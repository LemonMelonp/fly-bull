package cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer;

import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormSaveReqVO;
import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.model.BpmModelSaveReqVO;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

/** 可迁移的定义快照；不包含运行实例、审核记录和媒体文件。 */
@Data
public class BpmDefinitionPackageVO {
    private Integer formatVersion = 1;
    /** BPM_FORM 或 BPM_MODEL。 */
    private String kind;
    private BpmModelSaveReqVO model;
    private List<FormSnapshot> forms = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    @Data
    public static class FormSnapshot {
        private Long sourceFormId;
        private Long sourceVersionId;
        private Integer sourceVersionNo;
        private Integer sourceStatus;
        private BpmFormSaveReqVO form;
    }
}
