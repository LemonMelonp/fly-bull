package cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo;

import cn.idev.excel.annotation.ExcelProperty;
import cn.idev.excel.annotation.ExcelIgnore;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 商品上新节点 Excel 导入 VO
 *
 * <p>注解用于下载简化模板。业务原表由专用读取器解析，图片、扩展资料与节点计划一并传递。</p>
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ClothingLaunchNodeImportExcelVO {

    @ExcelProperty("款号")
    private String styleNo;

    @ExcelProperty("开发年份季节")
    private String developmentSeason;

    @ExcelProperty("二级品类")
    private String categoryName;

    @ExcelProperty("视觉重要层级")
    private String visualLevel;

    @ExcelProperty("主推平台")
    private String mainPlatform;

    @ExcelProperty("最早上新时间")
    private LocalDateTime listingTime;

    @ExcelProperty("商品要求货期")
    private LocalDateTime productDeadline;

    @ExcelProperty("备注")
    private String remark;

    @ExcelIgnore
    private String sourceSheet;
    @ExcelIgnore
    private Integer sourceRow;
    @ExcelIgnore
    private Map<String, Object> extension;
    @ExcelIgnore
    private Map<String, LocalDateTime> planDates;
    @ExcelIgnore
    private List<Map<String, Object>> nodePlans;
    @ExcelIgnore
    private List<String> errors;
    @ExcelIgnore
    private List<String> warnings;
    @ExcelIgnore
    @JsonIgnore
    private Map<String, List<ImportImage>> imageFiles;

    public record ImportImage(String name, String contentType, byte[] content) { }

}
