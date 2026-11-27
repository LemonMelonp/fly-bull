package cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo;

import lombok.Data;
import java.util.List;
import java.util.Map;

/** 预览只读取文件，不上传图片、不写业务数据、不发起流程。 */
@Data
public class ClothingLaunchNodePreviewRespVO {
    private int total;
    private int validCount;
    private java.time.LocalDate importDate;
    private List<Row> rows;

    @Data
    public static class Row {
        private String sourceSheet;
        private Integer sourceRow;
        private String styleNo;
        private String developmentSeason;
        private String categoryName;
        private String mainPlatform;
        private String visualLevel;
        private int imageCount;
        private int matchingImageCount;
        private int seriesImageCount;
        private List<Map<String, Object>> nodePlans;
        private List<String> errors;
        private List<String> warnings;
    }
}
