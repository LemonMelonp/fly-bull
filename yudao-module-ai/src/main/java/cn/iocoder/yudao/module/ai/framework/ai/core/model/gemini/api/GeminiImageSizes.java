package cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api;

import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 谷歌 Gemini 图片尺寸工具类
 *
 * 谷歌原生接口使用 {@code aspectRatio} + {@code imageSize} 控制输出，而非宽高像素；
 * 本工具类负责把常见的 {@code 宽x高} 写法（例如 1536x2048）转换为这两者，便于前端沿用旧的传参习惯。
 *
 * @author 芋道源码
 */
@Slf4j
public class GeminiImageSizes {

    /**
     * 默认输出比例
     */
    public static final String DEFAULT_ASPECT_RATIO = "1:1";

    /**
     * 默认输出分辨率
     */
    public static final String DEFAULT_IMAGE_SIZE = "2K";

    /**
     * 标准尺寸 → (aspectRatio, imageSize) 的映射，与官方文档保持一致
     */
    private static final Map<String, String[]> SIZE_MAPPING = new LinkedHashMap<>();

    /**
     * 谷歌支持的比例（宽:高），用于非标准尺寸的近似匹配
     */
    private static final Map<String, Double> SUPPORTED_RATIOS = new LinkedHashMap<>();

    /**
     * 支持的分辨率
     */
    private static final Map<String, Boolean> SUPPORTED_IMAGE_SIZES = new LinkedHashMap<>();

    static {
        // 3:4 纵向
        SIZE_MAPPING.put("1536x2048", new String[]{"3:4", "2K"});
        SIZE_MAPPING.put("2304x3072", new String[]{"3:4", "4K"});
        // 4:3 横向
        SIZE_MAPPING.put("2048x1536", new String[]{"4:3", "2K"});
        SIZE_MAPPING.put("3072x2304", new String[]{"4:3", "4K"});
        // 9:16 纵向
        SIZE_MAPPING.put("1152x2048", new String[]{"9:16", "2K"});
        SIZE_MAPPING.put("1728x3072", new String[]{"9:16", "4K"});
        // 16:9 横向
        SIZE_MAPPING.put("2048x1152", new String[]{"16:9", "2K"});
        SIZE_MAPPING.put("3072x1728", new String[]{"16:9", "4K"});
        // 1:1 正方形
        SIZE_MAPPING.put("2048x2048", new String[]{"1:1", "2K"});
        SIZE_MAPPING.put("3072x3072", new String[]{"1:1", "4K"});
        SIZE_MAPPING.put("4096x4096", new String[]{"1:1", "4K"});
        // 4:5 / 5:4
        SIZE_MAPPING.put("1638x2048", new String[]{"4:5", "2K"});
        SIZE_MAPPING.put("2048x1638", new String[]{"5:4", "2K"});

        SUPPORTED_RATIOS.put("1:1", 1.0);
        SUPPORTED_RATIOS.put("3:4", 0.75);
        SUPPORTED_RATIOS.put("4:3", 4.0 / 3.0);
        SUPPORTED_RATIOS.put("2:3", 2.0 / 3.0);
        SUPPORTED_RATIOS.put("3:2", 1.5);
        SUPPORTED_RATIOS.put("9:16", 9.0 / 16.0);
        SUPPORTED_RATIOS.put("16:9", 16.0 / 9.0);
        SUPPORTED_RATIOS.put("4:5", 0.8);
        SUPPORTED_RATIOS.put("5:4", 1.25);
        SUPPORTED_RATIOS.put("1:4", 0.25);
        SUPPORTED_RATIOS.put("4:1", 4.0);
        SUPPORTED_RATIOS.put("1:8", 0.125);
        SUPPORTED_RATIOS.put("8:1", 8.0);
        SUPPORTED_RATIOS.put("21:9", 21.0 / 9.0);

        SUPPORTED_IMAGE_SIZES.put("1K", true);
        SUPPORTED_IMAGE_SIZES.put("2K", true);
        SUPPORTED_IMAGE_SIZES.put("4K", true);
    }

    /**
     * 把「宽x高」尺寸转换为 {@code [aspectRatio, imageSize]}
     *
     * @param size 尺寸，例如 1536x2048；允许为空
     * @return 长度为 2 的数组：[比例, 分辨率]
     */
    public static String[] convert(String size) {
        if (StrUtil.isBlank(size)) {
            return new String[]{DEFAULT_ASPECT_RATIO, DEFAULT_IMAGE_SIZE};
        }
        String normalized = StrUtil.trim(size).toLowerCase();
        // 情况一：命中标准尺寸，直接返回
        String[] standard = SIZE_MAPPING.get(normalized);
        if (standard != null) {
            return standard.clone();
        }
        // 情况二：非标准尺寸，按比例近似匹配 + 按像素数选择分辨率
        try {
            String[] parts = normalized.split("x");
            int width = Integer.parseInt(parts[0].trim());
            int height = Integer.parseInt(parts[1].trim());
            if (width <= 0 || height <= 0) {
                return new String[]{DEFAULT_ASPECT_RATIO, DEFAULT_IMAGE_SIZE};
            }
            double ratio = (double) width / height;
            String aspectRatio = SUPPORTED_RATIOS.entrySet().stream()
                    .min(Comparator.comparingDouble(entry -> Math.abs(entry.getValue() - ratio)))
                    .map(Map.Entry::getKey)
                    .orElse(DEFAULT_ASPECT_RATIO);
            String imageSize = (long) width * height > 3_000_000 ? "4K" : "2K";
            log.info("[convert][尺寸({}) 转换为 aspectRatio({}) imageSize({})]", size, aspectRatio, imageSize);
            return new String[]{aspectRatio, imageSize};
        } catch (Exception ex) {
            log.warn("[convert][尺寸({}) 解析失败，使用默认值]", size, ex);
            return new String[]{DEFAULT_ASPECT_RATIO, DEFAULT_IMAGE_SIZE};
        }
    }

    /**
     * 规范化输出比例，非法值回退默认值
     */
    public static String normalizeAspectRatio(String aspectRatio) {
        if (StrUtil.isBlank(aspectRatio) || !SUPPORTED_RATIOS.containsKey(aspectRatio.trim())) {
            return DEFAULT_ASPECT_RATIO;
        }
        return aspectRatio.trim();
    }

    /**
     * 规范化输出分辨率，非法值回退默认值
     */
    public static String normalizeImageSize(String imageSize) {
        if (StrUtil.isBlank(imageSize) || !SUPPORTED_IMAGE_SIZES.containsKey(imageSize.trim().toUpperCase())) {
            return DEFAULT_IMAGE_SIZE;
        }
        return imageSize.trim().toUpperCase();
    }

    /**
     * 把 {@code aspectRatio} + {@code imageSize} 换算为像素宽高
     *
     * 用途：ai_image 表的 width/height 为 NOT NULL 列，生图时必须写入具体像素值
     *
     * @param aspectRatio 输出比例，例如 3:4
     * @param imageSize   输出分辨率，例如 2K
     * @return 长度为 2 的数组：[宽, 高]
     */
    public static int[] toPixels(String aspectRatio, String imageSize) {
        String ratio = normalizeAspectRatio(aspectRatio);
        String size = normalizeImageSize(imageSize);
        try {
            // 情况一：命中标准尺寸表，直接返回真实像素
            for (Map.Entry<String, String[]> entry : SIZE_MAPPING.entrySet()) {
                String[] value = entry.getValue();
                if (value[0].equals(ratio) && value[1].equals(size)) {
                    String[] widthAndHeight = entry.getKey().split("x");
                    return new int[]{Integer.parseInt(widthAndHeight[0]), Integer.parseInt(widthAndHeight[1])};
                }
            }
            // 情况二：按「长边 = 分辨率基准」推导（1K=1024、2K=2048、4K=4096）
            int base = "1K".equals(size) ? 1024 : ("4K".equals(size) ? 4096 : 2048);
            String[] ratioParts = ratio.split(":");
            int ratioWidth = Integer.parseInt(ratioParts[0]);
            int ratioHeight = Integer.parseInt(ratioParts[1]);
            if (ratioWidth >= ratioHeight) {
                return new int[]{base, Math.max(1, Math.round(base * (float) ratioHeight / ratioWidth))};
            }
            return new int[]{Math.max(1, Math.round(base * (float) ratioWidth / ratioHeight)), base};
        } catch (Exception ex) {
            log.warn("[toPixels][比例({}) 分辨率({}) 换算失败，使用 2048x2048]", aspectRatio, imageSize, ex);
            return new int[]{2048, 2048};
        }
    }

}
