package cn.iocoder.yudao.module.clothing.controller.admin.launchnode;

import cn.iocoder.yudao.module.clothing.controller.admin.launchnode.vo.ClothingLaunchNodeImportExcelVO.ImportImage;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;
import org.apache.poi.hssf.usermodel.*;
import org.w3c.dom.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;

/** 同时读取 WPS DISPIMG 和普通浮动图片；只读取包内文件，不访问外部图片链接。 */
final class ClothingLaunchNodeImages {
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final Pattern DISPIMG = Pattern.compile("(?i)(?:_xlfn\\.)?DISPIMG\\s*\\(\\s*\"([^\"]+)\"");
    private static final String DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";
    private static final String MAIN_NS = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private final Map<String, ImportImage> cellImages = new HashMap<>();

    ClothingLaunchNodeImages(Workbook workbook) throws Exception {
        if (!(workbook instanceof XSSFWorkbook xssf)) return;
        var name = PackagingURIHelper.createPartName("/xl/cellimages.xml");
        if (!xssf.getPackage().containPart(name)) return;
        var part = xssf.getPackage().getPart(name);
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        try (InputStream in = part.getInputStream()) {
            var images = factory.newDocumentBuilder().parse(in).getElementsByTagNameNS(DRAWING_NS, "pic");
            for (int i = 0; i < images.getLength(); i++) {
                Element pic = (Element) images.item(i);
                var names = pic.getElementsByTagNameNS(DRAWING_NS, "cNvPr");
                var blips = pic.getElementsByTagNameNS(MAIN_NS, "blip");
                if (names.getLength() == 0 || blips.getLength() == 0) continue;
                String id = ((Element) names.item(0)).getAttribute("name");
                String rid = ((Element) blips.item(0)).getAttributeNS(REL_NS, "embed");
                var rel = part.getRelationship(rid);
                if (rel == null || rel.getTargetMode() == TargetMode.EXTERNAL) continue;
                var media = part.getRelatedPart(rel);
                try (InputStream data = media.getInputStream()) {
                    cellImages.put(id, image(media.getPartName().getName(), media.getContentType(),
                            data.readNBytes(MAX_IMAGE_BYTES + 1)));
                }
            }
        }
    }

    Map<String, List<ImportImage>> floating(Sheet sheet) {
        Map<String, List<ImportImage>> result = new HashMap<>();
        if (sheet instanceof XSSFSheet xs && xs.getDrawingPatriarch() != null) {
            for (XSSFShape shape : xs.getDrawingPatriarch().getShapes()) {
                if (shape instanceof XSSFPicture pic && pic.getClientAnchor() != null) {
                    add(result, pic.getClientAnchor(), pic.getPictureData());
                }
            }
        } else if (sheet instanceof HSSFSheet hs && hs.getDrawingPatriarch() != null) {
            for (HSSFShape shape : hs.getDrawingPatriarch().getChildren()) {
                if (shape instanceof HSSFPicture pic && pic.getAnchor() instanceof HSSFClientAnchor anchor) {
                    add(result, anchor, pic.getPictureData());
                }
            }
        }
        return result;
    }

    List<ImportImage> at(Cell cell, Map<String, List<ImportImage>> floating, int row, int col) {
        List<ImportImage> result = new ArrayList<>(floating.getOrDefault(row + ":" + col, List.of()));
        if (cell != null && cell.getCellType() == CellType.FORMULA) {
            var match = DISPIMG.matcher(cell.getCellFormula());
            if (match.find()) {
                ImportImage image = cellImages.get(match.group(1));
                if (image == null) throw new IllegalArgumentException("单元格图片缺少内嵌文件，请在 WPS 中重新保存后导入");
                result.add(image);
            }
        }
        return result;
    }

    private static void add(Map<String, List<ImportImage>> result, ClientAnchor anchor, PictureData data) {
        result.computeIfAbsent(anchor.getRow1() + ":" + anchor.getCol1(), key -> new ArrayList<>())
                .add(image("image." + data.suggestFileExtension(), data.getMimeType(), data.getData()));
    }

    private static ImportImage image(String name, String type, byte[] data) {
        if (data.length == 0 || data.length > MAX_IMAGE_BYTES) throw new IllegalArgumentException("单张导入图片须大于 0 且不超过 10MB");
        if (!Set.of("image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "image/x-ms-bmp").contains(type)) {
            throw new IllegalArgumentException("不支持的导入图片类型：" + type);
        }
        return new ImportImage(name.substring(name.lastIndexOf('/') + 1), type, data);
    }
}
