package cn.iocoder.yudao.module.ai.framework.ai.core.model.gemini.api;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.List;

/**
 * 谷歌 Gemini 图片生成 API，对接原生的 {@code generateContent} 接口
 *
 * 相比 Spring AI 的 {@link org.springframework.ai.image.ImageModel}，本 API 的核心差异是：
 * 1. 支持传入多张参考图（官方限制最多 14 张），从而实现「图片编辑 / 图生图」
 * 2. 通过 {@code aspectRatio} + {@code imageSize} 控制输出比例与分辨率，而非宽高像素
 *
 * 接口文档：<a href="https://ai.google.dev/gemini-api/docs/image-generation">Image generation</a>
 *
 * @author 芋道源码
 */
@Slf4j
public class GeminiImageApi {

    /**
     * 默认的 API 地址；密钥信息来自 {@code ai_api_key} 表，此处仅作为兜底
     */
    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";

    /**
     * 参考图最大数量（谷歌官方限制）
     */
    public static final int MAX_REFERENCE_IMAGES = 14;

    /**
     * 默认的响应超时时间（毫秒）：4K 图片生成耗时可能达到数分钟
     */
    private static final int DEFAULT_TIMEOUT = 600 * 1000;

    /**
     * 响应数据的内存缓冲区上限：图片以 base64 返回，体积可能较大
     */
    private static final int MAX_IN_MEMORY_SIZE = 64 * 1024 * 1024;

    private final String effectiveBaseUrl;
    private final WebClient webClient;

    public GeminiImageApi(String baseUrl, String apiKey) {
        this.effectiveBaseUrl = StrUtil.blankToDefault(baseUrl, DEFAULT_BASE_URL).replaceAll("/+$", "");
        this.webClient = WebClient.builder()
                .baseUrl(this.effectiveBaseUrl)
                .defaultHeaders(httpHeaders -> {
                    httpHeaders.setContentType(MediaType.APPLICATION_JSON);
                    // 谷歌官方推荐使用 x-goog-api-key 请求头传递密钥
                    if (isGoogleOfficialHost(this.effectiveBaseUrl)) {
                        httpHeaders.set("x-goog-api-key", apiKey);
                    } else {
                        httpHeaders.set("Authorization", "Bearer " + apiKey);
                    }
                })
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(MAX_IN_MEMORY_SIZE))
                .build();
    }

    /**
     * 生成图片（支持多参考图）
     *
     * @param model   模型标识，例如 gemini-3.1-flash-image-preview
     * @param request 请求
     * @return 响应
     */
    public GenerateContentResponse generateContent(String model, GenerateContentRequest request) {
        String uri = resolveGenerateUri(this.effectiveBaseUrl, model);
        String response = webClient.post()
                .uri(uri)
                .body(Mono.just(JsonUtils.toJsonString(request)), String.class)
                .retrieve()
                .onStatus(status -> !status.is2xxSuccessful(),
                        clientResponse -> clientResponse.bodyToMono(String.class)
                                .handle((responseBody, sink) -> {
                                    log.error("[generateContent][调用失败！模型({}) 请求({}) 响应({})]",
                                            model, request, responseBody);
                                    sink.error(new IllegalStateException(StrUtil.format(
                                            "[gemini-image-api] 调用失败！{}", parseErrorMessage(responseBody))));
                                }))
                .bodyToMono(String.class)
                .block(Duration.ofMillis(DEFAULT_TIMEOUT));
        GenerateContentResponse contentResponse = JsonUtils.parseObject(response, GenerateContentResponse.class);
        if (contentResponse == null) {
            throw new IllegalStateException("[gemini-image-api] 响应解析失败");
        }
        return contentResponse;
    }

    /**
     * 解析错误响应，提取谷歌返回的 error.message；解析失败则截断原始响应
     */
    public static boolean isGoogleOfficialHost(String baseUrl) {
        try {
            String host = URI.create(StrUtil.blankToDefault(baseUrl, DEFAULT_BASE_URL)).getHost();
            if (host == null) {
                return true;
            }
            String normalized = host.toLowerCase(Locale.ROOT);
            return "generativelanguage.googleapis.com".equals(normalized) || normalized.endsWith(".googleapis.com");
        } catch (Exception ignore) {
            return true;
        }
    }

    public static String resolveGenerateUri(String baseUrl, String model) {
        String normalizedBase = StrUtil.blankToDefault(baseUrl, DEFAULT_BASE_URL).replaceAll("/+$", "");
        if (normalizedBase.endsWith("/v1") || normalizedBase.endsWith("/v1beta")) {
            return StrUtil.format("/models/{}:generateContent", model);
        }
        try {
            String host = URI.create(normalizedBase).getHost();
            if (host != null && ("www.zchmy.top".equalsIgnoreCase(host) || "zchmy.top".equalsIgnoreCase(host))) {
                return StrUtil.format("/v1/models/{}:generateContent", model);
            }
        } catch (Exception ignore) {
        }
        return StrUtil.format("/v1beta/models/{}:generateContent", model);
    }

    private static String parseErrorMessage(String responseBody) {
        if (StrUtil.isBlank(responseBody)) {
            return "未知错误";
        }
        try {
            ErrorResponse errorResponse = JsonUtils.parseObject(responseBody, ErrorResponse.class);
            if (errorResponse != null && errorResponse.getError() != null
                    && StrUtil.isNotBlank(errorResponse.getError().getMessage())) {
                return errorResponse.getError().getMessage();
            }
        } catch (Exception ignore) {
            // 忽略解析异常，走下面的截断逻辑
        }
        return StrUtil.maxLength(responseBody, 500);
    }

    // ========== 请求结构 ==========

    @Data
    public static class GenerateContentRequest {

        /**
         * 输入内容（提示词 + 参考图）
         */
        private List<Content> contents;

        /**
         * 生成配置
         */
        private GenerationConfig generationConfig;

    }

    @Data
    public static class Content {

        /**
         * 角色，请求时固定为 user
         */
        private String role;

        /**
         * 内容块（文本 + 图片）
         */
        private List<Part> parts;

        public static Content of(String role, List<Part> parts) {
            Content content = new Content();
            content.setRole(role);
            content.setParts(parts);
            return content;
        }

    }

    @Data
    public static class Part {

        /**
         * 文本内容
         */
        private String text;

        /**
         * 内联图片（base64）
         */
        private InlineData inlineData;

        public static Part text(String text) {
            Part part = new Part();
            part.setText(text);
            return part;
        }

        public static Part inlineData(String mimeType, String data) {
            Part part = new Part();
            InlineData inline = new InlineData();
            inline.setMimeType(mimeType);
            inline.setData(data);
            part.setInlineData(inline);
            return part;
        }

    }

    @Data
    public static class InlineData {

        /**
         * MIME 类型，例如 image/jpeg、image/png
         */
        private String mimeType;

        /**
         * base64 编码的图片数据
         */
        private String data;

    }

    @Data
    public static class GenerationConfig {

        /**
         * 响应模态，图片生成需要包含 TEXT 与 IMAGE
         */
        private List<String> responseModalities;

        /**
         * 图片配置
         */
        private ImageConfig imageConfig;

    }

    @Data
    public static class ImageConfig {

        /**
         * 输出比例，例如 1:1、3:4、16:9
         */
        private String aspectRatio;

        /**
         * 输出分辨率，例如 1K、2K、4K
         */
        private String imageSize;

    }

    // ========== 响应结构 ==========

    @Data
    public static class GenerateContentResponse {

        private List<Candidate> candidates;

        /**
         * 提示词反馈：内容被安全策略拦截时，会返回 blockReason
         */
        private PromptFeedback promptFeedback;

        private UsageMetadata usageMetadata;

        /**
         * 获得首个候选的响应内容
         */
        public Content getFirstContent() {
            if (candidates == null || candidates.isEmpty()) {
                return null;
            }
            return candidates.get(0).getContent();
        }

    }

    @Data
    public static class Candidate {

        private Content content;

        private String finishReason;

    }

    @Data
    public static class PromptFeedback {

        /**
         * 拦截原因，例如 PROHIBITED_CONTENT、SAFETY
         */
        private String blockReason;

        private String blockReasonMessage;

    }

    @Data
    public static class UsageMetadata {

        private Integer promptTokenCount;

        private Integer candidatesTokenCount;

        private Integer totalTokenCount;

    }

    @Data
    public static class ErrorResponse {

        private ErrorDetail error;

    }

    @Data
    public static class ErrorDetail {

        private Integer code;

        private String message;

        private String status;

    }

}
