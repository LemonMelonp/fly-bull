package cn.iocoder.yudao.module.clothing.controller.admin.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO.ImportImage;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportReqVO;
import org.apache.poi.ss.usermodel.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.*;
import java.util.*;

/** 读取业务原表及旧简化模板；同义重复列取首列，业务含义不同的重复列分别保留。 */
final class ClothingLaunchNodeExcelReader {
    private static final DateTimeFormatter DATE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-M-d HH:mm").optionalStart().appendPattern(":ss").optionalEnd()
            .toFormatter().withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-M-d")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter OUTPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<String, String> FIELDS = new LinkedHashMap<>();
    private static final Set<String> BASIC = Set.of("款号", "开发年份季节", "二级品类", "品类", "视觉重要层级", "视觉等级", "主推平台",
            "最早上新时间", "上新时间", "商品要求货期", "图片", "搭配参考", "系列图片（新增）", "备注");
    // 列名 -> 稳定节点编码。实际节点从当前发布模型读取，不创建模型中不存在的节点。
    private static final Map<String, String> PLAN_COLUMNS = new LinkedHashMap<>();
    static {
        String[][] fields = {
            {"出稿设计师", "draftDesigner"}, {"跟进设计师", "followDesigner"}, {"货期表识别", "deliveryDateRecognition"},
            {"季节代码", "seasonCode"}, {"性别代码", "genderCode"}, {"SKC", "skc"}, {"季节", "season"},
            {"性别", "gender"}, {"年龄层", "ageGroup"}, {"尺码段", "sizeRange"}, {"版型", "bottomFit"}, {"下装版型", "bottomFit"},
            {"唯品基础年龄层", "vipBaseAgeGroup"}, {"唯品三级类目", "vipThirdCategory"}, {"唯品主款式", "vipMainStyle"},
            {"特殊面料", "specialFabric"}, {"商品层级", "productLevel"}, {"风格", "style"}, {"产品系列", "productSeries"},
            {"属性", "attribute"}, {"绒种", "downType"}, {"天气（建议温度）", "weather"}, {"天气", "weather"},
            {"唯品吊牌价上限", "vipTagPriceLimit"}, {"调整吊牌价日期", "tagPriceAdjustDate"}, {"吊牌价折扣", "tagPriceDiscount"},
            {"吊牌价", "tagPrice"}, {"商品定价", "productPrice"}, {"商品分码日期", "productSizeDate"},
            {"设计下单时间", "designOrderTime"}, {"首单实际下单数", "firstOrderQuantity"}, {"链接完成时间", "linkCompletedTime"},
            {"生产重要等级", "productionPriority"}, {"算法-是否准期", "algorithmOnTime"}, {"样衣生产周期", "sampleProductionCycle"},
            {"品牌处理天数", "brandProcessingDays"}, {"排样异常", "sampleLayoutException"}, {"拍摄场景感", "shootingSceneFeel"},
            {"是否需要拍创意图", "needCreativeImage"}, {"强搭配", "strongMatching"}, {"天猫第一张主图主色", "tmallMainImageColor"},
            {"细节主色", "detailMainColor"}, {"静物样衣颜色", "stillSampleColor"}, {"静物样衣尺码", "stillSampleSize"},
            {"模特主拍颜色", "modelMainColor"}, {"模特拍摄颜色", "modelShootingColor"}, {"模拍尺码", "modelSize"}, {"模特尺码", "modelSize"},
            {"模特", "model"}, {"拍摄模特类型", "modelShootingType"}, {"样衣调整", "sampleAdjustment"},
            {"样衣调整时间", "sampleAdjustmentTime"}, {"静物样衣需求时间", "stillSampleRequiredTime"}, {"模特样衣需求时间", "modelSampleRequiredTime"},
            {"参考链接1", "referenceLink1"}, {"参考链接2", "referenceLink2"}, {"上新调整备注", "listingAdjustmentRemark"},
            {"详情页特别说明", "detailPageNote"}, {"天猫发布链接备注", "tmallLinkRemark"}, {"唯品发布链接备注", "vipLinkRemark"},
            {"静物吊牌&洗水唛拍摄备注", "stillTagWashingLabelRemark"}, {"实拍&视频主色备注", "realVideoMainColorRemark"},
            {"模特拍摄要求备注", "modelShootingRemark"}, {"模特样衣备注", "modelSampleRemark"}, {"系列图片（新增）", "seriesImages"}
        };
        for (String[] field : fields) FIELDS.put(field[0], field[1]);
        PLAN_COLUMNS.put("工厂交样衣（计划）", "sample_delivery");
        PLAN_COLUMNS.put("静物计划拍摄日期", "still_photography");
        PLAN_COLUMNS.put("文案策划计划日期", "copywriting_output");
        PLAN_COLUMNS.put("AI方案计划日期", "styling_review");
        PLAN_COLUMNS.put("AI模特/实拍模特完成日期", "action_image_review");
        PLAN_COLUMNS.put("模特修图计划日期", "retouch_review");
        PLAN_COLUMNS.put("主图视频计划日期", "main_video");
        PLAN_COLUMNS.put("页面排版计划日期", "page_review");
        PLAN_COLUMNS.put("链接完成时间", "listing");
    }

    private ClothingLaunchNodeExcelReader() { }

    static List<ClothingLaunchNodeImportExcelVO> read(byte[] bytes) throws IOException {
        return read(bytes, null);
    }

    static List<ClothingLaunchNodeImportExcelVO> read(byte[] bytes, ClothingLaunchNodeImportReqVO ignoredRequest) throws IOException {
        // 保留旧调用签名，但基础信息仅按款号所在行读取，不再使用批次补充值。
        List<ClothingLaunchNodeImportExcelVO> result = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            DataFormatter formatter = new DataFormatter();
            formatter.setUseCachedValuesForFormulaCells(true);
            ClothingLaunchNodeImages images = new ClothingLaunchNodeImages(workbook);
            for (Sheet sheet : workbook) {
                int headerRow = findHeaderRow(sheet, formatter);
                if (headerRow < 0) continue;
                Map<String, Integer> columns = columns(sheet.getRow(headerRow), formatter);
                Map<String, List<ImportImage>> floating = images.floating(sheet);
                for (int index = headerRow + 1; index <= sheet.getLastRowNum(); index++) {
                    Row row = sheet.getRow(index);
                    if (row == null || text(row, columns, "款号", formatter).isBlank()) continue;
                    var item = ClothingLaunchNodeImportExcelVO.builder()
                            .styleNo(text(row, columns, "款号", formatter))
                            .sourceSheet(sheet.getSheetName()).sourceRow(index + 1)
                            .developmentSeason(orDefault(text(row, columns, "开发年份季节", formatter),
                                    text(row, columns, "季节", formatter)))
                            .categoryName(text(row, columns, column(columns, "二级品类", "品类"), formatter))
                            .visualLevel(orDefault(text(row, columns, "视觉重要层级", formatter),
                                    text(row, columns, "视觉等级", formatter)))
                            .mainPlatform(text(row, columns, "主推平台", formatter))
                            .remark(text(row, columns, "备注", formatter))
                            .extension(new LinkedHashMap<>()).planDates(new LinkedHashMap<>())
                            .imageFiles(new LinkedHashMap<>()).errors(new ArrayList<>()).warnings(new ArrayList<>()).build();
                    try {
                        item.setListingTime(date(row, columns, column(columns, "最早上新时间", "上新时间"), formatter));
                        item.setProductDeadline(date(row, columns, "商品要求货期", formatter));
                        for (String name : PLAN_COLUMNS.keySet()) {
                            LocalDateTime value = date(row, columns, name, formatter);
                            if (value != null) item.getPlanDates().put(PLAN_COLUMNS.get(name), value);
                        }
                        warnDuplicatePlanDates(row, columns, formatter, item);
                        readExtension(row, columns, formatter, item);
                        readImages(row, columns, images, floating, item, "图片", "images", 5);
                        readImages(row, columns, images, floating, item, "搭配参考", "matchingReference", 1);
                        readImages(row, columns, images, floating, item, "系列图片（新增）", "seriesImages", 5);
                    } catch (IllegalArgumentException ex) {
                        item.getErrors().add(ex.getMessage());
                    }
                    result.add(item);
                }
            }
        } catch (IOException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalArgumentException("Excel 读取失败：" + ex.getMessage(), ex); }
        return result;
    }

    private static void warnDuplicatePlanDates(Row row, Map<String, Integer> columns, DataFormatter formatter,
                                               ClothingLaunchNodeImportExcelVO item) {
        Row header = row.getSheet().getRow(findHeaderRow(row.getSheet(), formatter));
        for (Cell heading : header) {
            String name = normalize(formatter.formatCellValue(heading));
            if (!PLAN_COLUMNS.containsKey(name) || columns.get(name) == heading.getColumnIndex()) continue;
            LocalDateTime first = date(row, columns, name, formatter);
            LocalDateTime duplicate = date(row, Map.of(name, heading.getColumnIndex()), name, formatter);
            if (!Objects.equals(first == null ? null : first.toLocalDate(),
                    duplicate == null ? null : duplicate.toLocalDate())) {
                item.getWarnings().add("重复列“" + name + "”日期不一致，按最左侧同名列读取，请核对");
            }
        }
    }

    private static void readExtension(Row row, Map<String, Integer> columns, DataFormatter formatter,
                                      ClothingLaunchNodeImportExcelVO item) {
        for (var entry : columns.entrySet()) {
            String name = entry.getKey();
            if (BASIC.contains(name)) continue;
            Cell cell = row.getCell(entry.getValue());
            // 图片公式由专门的图片读取器处理，不能作为文本变量保存。
            if (cell != null && cell.getCellType() == CellType.FORMULA && cell.getCellFormula().contains("DISPIMG")) continue;
            String value = text(row, columns, name, formatter);
            if (value.isBlank()) continue;
            if (cell != null && (cell.getCellType() == CellType.NUMERIC
                    || cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC)
                    && DateUtil.isCellDateFormatted(cell)) value = cell.getLocalDateTimeCellValue().format(OUTPUT);
            String key = FIELDS.getOrDefault(name, name.matches("[A-Za-z_$].*") ? "来源资料：" + name : name);
            item.getExtension().putIfAbsent(key, value);
        }
        // 原表中这两组同名列属于不同阶段，不能合并成一个字段。
        Map<String, Integer> seen = new HashMap<>();
        Row header = row.getSheet().getRow(findHeaderRow(row.getSheet(), formatter));
        for (Cell heading : header) {
            String name = normalize(formatter.formatCellValue(heading));
            int occurrence = seen.merge(name, 1, Integer::sum);
            if (!Set.of("差异天数", "修图负责人", "模特修图是否准期").contains(name)) continue;
            String key = switch (name) {
                case "差异天数" -> occurrence == 1 ? "静物拍摄差异天数" : "主图视频差异天数";
                case "修图负责人" -> occurrence == 1 ? "静物修图负责人" : "模特修图负责人";
                default -> occurrence == 1 ? "模特修图准期概览" : "模特修图是否准期";
            };
            String value = normalize(formatter.formatCellValue(row.getCell(heading.getColumnIndex())));
            if (!value.isBlank()) item.getExtension().put(key, value);
            if (!"模特修图是否准期".equals(name)) item.getExtension().remove(name);
        }
    }

    private static void readImages(Row row, Map<String, Integer> columns, ClothingLaunchNodeImages images,
                                   Map<String, List<ImportImage>> floating, ClothingLaunchNodeImportExcelVO item,
                                   String heading, String field, int limit) {
        Integer col = columns.get(heading);
        if (col == null) return;
        List<ImportImage> files = images.at(row.getCell(col), floating, row.getRowNum(), col);
        if (files.size() > limit) throw new IllegalArgumentException(heading + "最多允许 " + limit + " 张图片");
        if (!files.isEmpty()) item.getImageFiles().put(field, files);
    }

    private static int findHeaderRow(Sheet sheet, DataFormatter formatter) {
        for (int index = 0; index < 2; index++) {
            Row row = sheet.getRow(index);
            if (row != null && columns(row, formatter).containsKey("款号")) return index;
        }
        return -1;
    }
    private static Map<String, Integer> columns(Row row, DataFormatter formatter) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Cell cell : row) {
            String name = normalize(formatter.formatCellValue(cell));
            if (!name.isEmpty()) result.putIfAbsent(name, cell.getColumnIndex());
        }
        return result;
    }
    private static String column(Map<String, Integer> columns, String primary, String alias) {
        return columns.containsKey(primary) ? primary : alias;
    }
    private static Cell cell(Row row, Map<String, Integer> columns, String name) {
        Integer index = columns.get(name);
        return index == null ? null : row.getCell(index);
    }
    private static String text(Row row, Map<String, Integer> columns, String name, DataFormatter formatter) {
        return normalize(formatter.formatCellValue(cell(row, columns, name)));
    }
    private static LocalDateTime date(Row row, Map<String, Integer> columns, String name, DataFormatter formatter) {
        Cell cell = cell(row, columns, name);
        if (cell == null || text(row, columns, name, formatter).isBlank()) return null;
        try {
            CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
            if (type == CellType.NUMERIC && DateUtil.isValidExcelDate(cell.getNumericCellValue())) return cell.getLocalDateTimeCellValue();
            String value = text(row, columns, name, formatter).replace('/', '-').replace('T', ' ');
            return value.contains(" ") ? LocalDateTime.parse(value, DATE_TIME) : LocalDate.parse(value, DATE).atStartOfDay();
        } catch (DateTimeParseException | IllegalStateException ex) {
            throw new IllegalArgumentException("工作表「" + row.getSheet().getSheetName() + "」第" + (row.getRowNum() + 1)
                    + "行“" + name + "”日期无效，请填写 Excel 日期或 yyyy-MM-dd HH:mm:ss", ex);
        }
    }
    private static String orDefault(String value, String fallback) {
        return value.isBlank() ? normalize(fallback) : value;
    }
    private static String normalize(String value) {
        return value == null ? "" : value.replace('\u00a0', ' ').trim();
    }
}
