package cn.iocoder.yudao.module.clothing.controller.admin.launchnode;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportReqVO;
import org.junit.jupiter.api.Assumptions;

import static org.junit.jupiter.api.Assertions.*;

class ClothingLaunchNodeExcelReaderTest {

    @Test
    void downloadedTemplateUsesSameSingleRowHeadersAsImport() throws Exception {
        var response = new MockHttpServletResponse();
        new ClothingLaunchNodeController().importTemplate(response);
        var items = ClothingLaunchNodeExcelReader.read(response.getContentAsByteArray());
        assertEquals(1, items.size());
        assertEquals("2026秋冬", items.get(0).getDevelopmentSeason());
        assertEquals("毛绒外套", items.get(0).getCategoryName());
        assertEquals("重点款", items.get(0).getVisualLevel());
        assertEquals("天猫", items.get(0).getMainPlatform());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void readsExactBusinessColumnsAndLeftmostDuplicateInXlsAndXlsx(boolean xlsx) throws Exception {
        try (Workbook workbook = xlsx ? new XSSFWorkbook() : new HSSFWorkbook()) {
            var sheet = workbook.createSheet("业务原表");
            var header = sheet.createRow(0);
            String[] names = {"款号", "开发年份季节", "季节", "品类", "二级品类", "视觉重要层级",
                    "唯品主款式", "主推平台", "唯品三级类目", "最早上新时间", "天猫上新时间",
                    "商品要求货期", "最早上新时间", "主推平台", "视觉重要层级"};
            for (int i = 0; i < names.length; i++) {
                header.createCell(i).setCellValue(names[i]);
            }
            Row row = sheet.createRow(1);
            String[] values = {" JJG648921 ", "2026秋冬", "冬款", "外套", "毛绒外套", "SA",
                    "羊羔绒外套", "天猫", "儿童外套/夹克/风衣"};
            for (int i = 0; i < values.length; i++) {
                row.createCell(i).setCellValue(values[i]);
            }
            row.createCell(9).setCellValue(LocalDateTime.of(2026, 10, 16, 0, 0));
            row.createCell(10).setCellValue(LocalDateTime.of(2026, 10, 15, 0, 0));
            row.createCell(11).setCellValue("2026/10/17 12:30:00");
            row.createCell(12).setCellValue(LocalDateTime.of(2027, 1, 1, 0, 0));
            row.createCell(13).setCellValue("错误平台");
            row.createCell(14).setCellValue("错误层级");
            var item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertEquals("JJG648921", item.getStyleNo());
            assertEquals("2026秋冬", item.getDevelopmentSeason());
            assertEquals("毛绒外套", item.getCategoryName());
            assertEquals("SA", item.getVisualLevel());
            assertEquals("天猫", item.getMainPlatform());
            assertEquals(LocalDateTime.of(2026, 10, 16, 0, 0), item.getListingTime());
            assertEquals(LocalDateTime.of(2026, 10, 17, 12, 30), item.getProductDeadline());

            // 对应列为空时保持为空，不能回退至唯品字段或后面的重复列。
            row.getCell(5).setBlank();
            row.getCell(7).setBlank();
            item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertEquals("", item.getVisualLevel());
            assertEquals("", item.getMainPlatform());
        }
    }

    @Test
    void readsSecondRowHeaderAndCachedFormulaWithoutExternalRecalculation() throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("状态/公式说明");
            var header = sheet.createRow(1);
            header.createCell(0).setCellValue("款号");
            header.createCell(1).setCellValue("开发年份季节");
            header.createCell(2).setCellValue("最早上新时间");
            header.createCell(3).setCellValue("商品要求货期");
            Row row = sheet.createRow(2);
            row.createCell(0).setCellValue("JJG1");
            row.createCell(1).setCellValue("2026秋冬");
            row.createCell(2).setCellFormula("DATE(2026,10,16)");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(row.getCell(2));
            row.createCell(3).setCellValue("2026-10-17");
            sheet.createRow(3).createCell(3).setCellValue("无款号的备注行");
            var items = ClothingLaunchNodeExcelReader.read(bytes(workbook));
            assertEquals(1, items.size());
            assertEquals(LocalDateTime.of(2026, 10, 16, 0, 0), items.get(0).getListingTime());
            assertEquals(LocalDateTime.of(2026, 10, 17, 0, 0), items.get(0).getProductDeadline());
        }
    }

    @Test
    void readsSeasonAsDevelopmentSeasonWithoutInventingYear() throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("款号");
            sheet.getRow(0).createCell(1).setCellValue("季节");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("JJG1");
            row.createCell(1).setCellValue("春款");
            var item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertEquals("春款", item.getDevelopmentSeason());
            assertEquals("春款", item.getExtension().get("season"));
        }
    }

    @Test
    void rejectsImpossibleDateWithRowAndColumnInsteadOfSilentlyNormalizing() throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("款号");
            header.createCell(1).setCellValue("开发年份季节");
            header.createCell(2).setCellValue("最早上新时间");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("JJG1");
            row.createCell(1).setCellValue("2026秋冬");
            row.createCell(2).setCellValue("2026-02-30");
            var item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertTrue(item.getErrors().get(0).contains("第2行“最早上新时间”"));
        }
    }

    @Test
    void readsProvidedBusinessWorkbookWithoutChangingIt() throws Exception {
        String fixture = System.getProperty("clothing.import.fixture", "");
        Assumptions.assumeTrue(!fixture.isBlank(), "实际业务原表由本地验证参数提供，不纳入仓库");
        byte[] original = Files.readAllBytes(Path.of(fixture));
        var defaults = ClothingLaunchNodeImportReqVO.builder().defaultDevelopmentSeason("2027春夏")
                .defaultMainPlatform("天猫").defaultVisualLevel("S").build();
        var rows = ClothingLaunchNodeExcelReader.read(original, defaults);
        assertEquals(12, rows.size());
        assertTrue(rows.stream().allMatch(row -> row.getErrors().isEmpty()), rows.toString());
        assertEquals(12, rows.stream().mapToInt(row -> row.getImageFiles().getOrDefault("images", java.util.List.of()).size()).sum());
        assertEquals(7, rows.stream().mapToInt(row -> row.getImageFiles().getOrDefault("matchingReference", java.util.List.of()).size()).sum());
        assertEquals(5, rows.stream().mapToInt(row -> row.getImageFiles().getOrDefault("seriesImages", java.util.List.of()).size()).sum());
        var first = rows.get(0);
        assertEquals("春款", first.getDevelopmentSeason());
        assertEquals("春款", first.getExtension().get("season"));
        assertEquals("套头衬衫", first.getCategoryName());
        assertEquals("天猫", first.getMainPlatform());
        assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), first.getListingTime());
        assertEquals(LocalDateTime.of(2026, 10, 28, 0, 0), first.getPlanDates().get("styling_review"));
        assertEquals(LocalDateTime.of(2026, 11, 4, 0, 0), first.getPlanDates().get("action_image_review"));
        assertEquals(LocalDateTime.of(2026, 11, 11, 0, 0), first.getPlanDates().get("retouch_review"));
        assertEquals(LocalDateTime.of(2026, 11, 19, 0, 0), first.getPlanDates().get("page_review"));
        assertFalse(first.getPlanDates().containsKey("styling_output"));
        assertFalse(first.getPlanDates().containsKey("model_image_generate"));
        assertFalse(first.getPlanDates().containsKey("retouch"));
        assertFalse(first.getPlanDates().containsKey("page_make"));
        assertEquals("12", first.getExtension().get("静物拍摄差异天数"));
        assertEquals("7", first.getExtension().get("主图视频差异天数"));
        assertArrayEquals(original, Files.readAllBytes(Path.of(fixture)));
    }

    @Test
    void batchDefaultsOnlyFillBlankBusinessFieldsAndReadOtherRowsAfterBadDate() throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            String[] headings = {"款号", "开发年份季节", "主推平台", "视觉重要层级", "最早上新时间", "AI方案计划日期"};
            var header = sheet.createRow(0);
            for (int i = 0; i < headings.length; i++) header.createCell(i).setCellValue(headings[i]);
            var bad = sheet.createRow(1);
            bad.createCell(0).setCellValue("BAD");
            bad.createCell(4).setCellValue("2026-02-30");
            var good = sheet.createRow(2);
            good.createCell(0).setCellValue("GOOD");
            good.createCell(1).setCellValue("2026冬款");
            good.createCell(2).setCellValue("唯品");
            good.createCell(3).setCellValue("SA");
            good.createCell(4).setCellValue("2026-11-30");
            good.createCell(5).setCellValue("2026-10-28");
            var request = ClothingLaunchNodeImportReqVO.builder().defaultDevelopmentSeason("2027春夏")
                    .defaultMainPlatform("天猫").defaultVisualLevel("S").build();
            var rows = ClothingLaunchNodeExcelReader.read(bytes(workbook), request);
            assertEquals(2, rows.size());
            assertFalse(rows.get(0).getErrors().isEmpty());
            assertTrue(rows.get(1).getErrors().isEmpty());
            assertEquals("2026冬款", rows.get(1).getDevelopmentSeason());
            assertEquals("唯品", rows.get(1).getMainPlatform());
            assertEquals("SA", rows.get(1).getVisualLevel());
            assertEquals(LocalDateTime.of(2026, 10, 28, 0, 0), rows.get(1).getPlanDates().get("styling_review"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void readsSeasonPlatformAndVisualLevelFromEachStyleRow(boolean xlsx) throws Exception {
        try (Workbook workbook = xlsx ? new XSSFWorkbook() : new HSSFWorkbook()) {
            var sheet = workbook.createSheet();
            String[] headings = {"款号", "季节", "主推平台", "视觉等级"};
            var header = sheet.createRow(0);
            for (int i = 0; i < headings.length; i++) header.createCell(i).setCellValue(headings[i]);
            String[][] values = {
                    {"STYLE1", "2027春", "抖音", "SA"},
                    {"STYLE2", "2027夏", "", ""},
                    {"STYLE3", "", "京东", "S"}
            };
            for (int i = 0; i < values.length; i++) {
                var row = sheet.createRow(i + 1);
                for (int j = 0; j < values[i].length; j++) row.createCell(j).setCellValue(values[i][j]);
            }
            // 旧客户端即使仍发送批次补充值，也不能覆盖同款号的行数据或空值规则。
            var request = ClothingLaunchNodeImportReqVO.builder().defaultDevelopmentSeason("错误批次季节")
                    .defaultMainPlatform("错误批次平台").defaultVisualLevel("S").build();
            var rows = ClothingLaunchNodeExcelReader.read(bytes(workbook), request);
            assertEquals(List.of("STYLE1", "STYLE2", "STYLE3"), rows.stream().map(item -> item.getStyleNo()).toList());
            assertEquals(List.of("2027春", "2027夏", ""), rows.stream().map(item -> item.getDevelopmentSeason()).toList());
            assertEquals(List.of("抖音", "", "京东"), rows.stream().map(item -> item.getMainPlatform()).toList());
            assertEquals(List.of("SA", "", "S"), rows.stream().map(item -> item.getVisualLevel()).toList());
        }
    }

    @Test
    void fallsBackToSeasonAndVisualLevelAliasesWhenLegacyCellsAreEmpty() throws Exception {
        try (Workbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            String[] headings = {"款号", "开发年份季节", "季节", "视觉重要层级", "视觉等级"};
            var header = sheet.createRow(0);
            for (int i = 0; i < headings.length; i++) header.createCell(i).setCellValue(headings[i]);
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("STYLE1");
            row.createCell(2).setCellValue("2027春");
            row.createCell(4).setCellValue("SA");
            var item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertEquals("2027春", item.getDevelopmentSeason());
            assertEquals("SA", item.getVisualLevel());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void listingPlanUsesLinkDateAndWarnsWhenDuplicateLinkDatesDisagree(boolean xlsx) throws Exception {
        try (Workbook workbook = xlsx ? new XSSFWorkbook() : new HSSFWorkbook()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            String[] names = {"款号", "链接完成时间", "最早上新时间", "链接完成时间", "AI模特审核日期"};
            for (int i = 0; i < names.length; i++) header.createCell(i).setCellValue(names[i]);
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("STYLE1");
            row.createCell(1).setCellValue("2026-11-23");
            row.createCell(2).setCellValue("2026-11-30");
            row.createCell(3).setCellValue("2026-11-24");
            row.createCell(4).setCellValue("不作为排期来源");
            var item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertEquals(LocalDateTime.of(2026, 11, 23, 0, 0), item.getPlanDates().get("listing"));
            assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), item.getListingTime());
            assertTrue(item.getErrors().isEmpty());
            assertTrue(item.getWarnings().stream().anyMatch(w -> w.contains("日期不一致")));
            row.getCell(1).setBlank();
            item = ClothingLaunchNodeExcelReader.read(bytes(workbook)).get(0);
            assertFalse(item.getPlanDates().containsKey("listing"));
        }
    }

    @Test
    void readsNovemberScheduleWorkbookAndEmbeddedPicturesWithoutWritingFile() throws Exception {
        String fixture = System.getProperty("clothing.import.schedule-fixture", "");
        Assumptions.assumeTrue(!fixture.isBlank(), "实际排期原表由本地验证参数提供");
        byte[] original = Files.readAllBytes(Path.of(fixture));
        var rows = ClothingLaunchNodeExcelReader.read(original);
        assertEquals(1, rows.size());
        var row = rows.get(0);
        assertEquals("JCG71505", row.getStyleNo());
        assertTrue(row.getErrors().isEmpty(), row.getErrors().toString());
        assertEquals(LocalDateTime.of(2026, 11, 23, 0, 0), row.getPlanDates().get("listing"));
        assertEquals(LocalDateTime.of(2026, 10, 28, 0, 0), row.getPlanDates().get("styling_review"));
        assertEquals(LocalDateTime.of(2026, 11, 4, 0, 0), row.getPlanDates().get("action_image_review"));
        assertEquals(LocalDateTime.of(2026, 11, 11, 0, 0), row.getPlanDates().get("retouch_review"));
        assertEquals(LocalDateTime.of(2026, 11, 19, 0, 0), row.getPlanDates().get("page_review"));
        assertEquals(1, row.getImageFiles().get("images").size());
        assertEquals(1, row.getImageFiles().get("matchingReference").size());
        assertArrayEquals(original, Files.readAllBytes(Path.of(fixture)));
    }

    private byte[] bytes(Workbook workbook) throws Exception {
        var output = new ByteArrayOutputStream();
        workbook.write(output);
        return output.toByteArray();
    }
}
