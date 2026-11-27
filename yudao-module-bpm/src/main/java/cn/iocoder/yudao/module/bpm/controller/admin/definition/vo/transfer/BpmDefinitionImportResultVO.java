package cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.transfer;

import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class BpmDefinitionImportResultVO {
    private String modelId;
    private List<FormMapping> forms = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    @Data
    public static class FormMapping {
        private Long sourceVersionId;
        private Long formId;
        private Long versionId;
        private String name;
    }
}
