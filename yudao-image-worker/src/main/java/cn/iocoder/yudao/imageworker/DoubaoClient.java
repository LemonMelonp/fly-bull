package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/** 火山引擎方舟（豆包 Seedream）生图客户端：自动升级最低像素要求，内网参考图本地压缩转 Base64。 */
@Component
public class DoubaoClient {
    public static final String DEFAULT_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3";
    static final long MIN_PIXELS = 3_686_400L;
    static final long MAX_PIXELS = 16_777_216L;
    private static final int MAX_REFERENCE_IMAGES = 14;
    private static final long MAX_TOTAL_REFERENCE_BYTES = 8L * 1024 * 1024;

    private final WorkerProperties properties;
    private final ObjectMapper json;
    private final GeminiClient geminiClient;

    public record Prepared(URI uri, String key, byte[] body, int timeoutSeconds) {
        @Override public String toString() { return "已准备豆包模型请求"; }
    }

    public DoubaoClient(WorkerProperties properties, ObjectMapper json, GeminiClient geminiClient) {
        this.properties = properties;
        this.json = json;
        this.geminiClient = geminiClient;
    }

    public Set<String> availableReferences() {
        return geminiClient.availableReferences();
    }

    static URI buildGenerationsUri(URI endpoint) {
        String base = endpoint.toString().replaceAll("/+$", "");
        if (base.endsWith("/images/generations")) {
            return URI.create(base);
        }
        if (base.endsWith("/api/v3")) {
            return URI.create(base + "/images/generations");
        }
        return URI.create(base + "/api/v3/images/generations");
    }

    /** 将比例与分辨率档位换算为满足豆包 [3,686,400, 16,777,216] 像素约束的 WxH。 */
    static String toDoubaoSize(String aspectRatio, String imageSize) {
        String ratio = aspectRatio == null || aspectRatio.isBlank() ? "1:1" : aspectRatio.trim();
        String level = imageSize == null || imageSize.isBlank() ? "2K" : imageSize.trim().toUpperCase(Locale.ROOT);
        switch (ratio) {
            case "3:4":
                return "2304x3072";
            case "4:3":
                return "3072x2304";
            case "9:16":
                return "1728x3072";
            case "16:9":
                return "3072x1728";
            case "1:1":
                return "4K".equals(level) ? "3072x3072" : "2048x2048";
            default:
                break;
        }
        int rw = 1;
        int rh = 1;
        try {
            String[] parts = ratio.split(":");
            if (parts.length == 2) {
                int parsedW = Integer.parseInt(parts[0].trim());
                int parsedH = Integer.parseInt(parts[1].trim());
                if (parsedW > 0 && parsedH > 0) {
                    rw = parsedW;
                    rh = parsedH;
                }
            }
        } catch (NumberFormatException ignored) {
        }
        int base = "4K".equals(level) ? 4096 : 2048;
        int w;
        int h;
        if (rw >= rh) {
            w = base;
            h = Math.max(64, Math.round(base * (float) rh / rw));
        } else {
            h = base;
            w = Math.max(64, Math.round(base * (float) rw / rh));
        }
        if ((long) w * h < MIN_PIXELS) {
            double scale = Math.sqrt((double) MIN_PIXELS / ((long) w * h));
            w = (((int) Math.ceil(w * scale) + 63) / 64) * 64;
            h = (((int) Math.ceil(h * scale) + 63) / 64) * 64;
        }
        if ((long) w * h > MAX_PIXELS) {
            double scale = Math.sqrt((double) MAX_PIXELS / ((long) w * h));
            w = Math.max(64, (((int) Math.floor(w * scale)) / 64) * 64);
            h = Math.max(64, (((int) Math.floor(h * scale)) / 64) * 64);
        }
        return w + "x" + h;
    }

    public Prepared prepare(PlatformClient.Claim claim) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        if (route.snapshot() != null) throw new IllegalArgumentException("平台连接必须先 resolve");
        if (!"doubao".equals(route.provider()) || (route.protocol() != null && !"ark".equals(route.protocol()))) {
            throw new IllegalArgumentException("豆包路由不支持");
        }
        String model = route.model();
        if (model == null || !model.matches("[A-Za-z0-9._-]{1,128}")) throw new IllegalArgumentException("豆包模型名无效");
        URI endpoint = properties.resolveEndpoint(route.endpointRef(), "doubao", "ark", DEFAULT_BASE_URL);
        String key = properties.resolveCredential(route.credentialRef());
        if (key == null || key.isBlank()) throw new IllegalArgumentException("本地凭据引用未就绪");
        return prepareBody(claim, model, endpoint, key);
    }

    public Prepared prepare(PlatformClient.Claim claim, PlatformClient.Connection connection) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        ConnectionSnapshot snapshot = route.snapshot();
        if (snapshot == null || connection == null
                || !"doubao".equals(snapshot.provider())
                || !"ark".equals(snapshot.protocol())
                || !Objects.equals(snapshot.model(), connection.model())
                || !Objects.equals(snapshot.provider(), connection.provider())
                || !Objects.equals(snapshot.protocol(), connection.protocol())
                || !Objects.equals(snapshot.baseUrl(), connection.baseUrl())
                || connection.apiKey() == null || connection.apiKey().isBlank()) {
            throw new IllegalArgumentException("平台连接与任务快照不匹配");
        }
        URI endpoint = properties.validateProviderUrl(connection.baseUrl());
        return prepareBody(claim, snapshot.model(), endpoint, connection.apiKey());
    }

    private Prepared prepareBody(PlatformClient.Claim claim, String model, URI endpoint, String key) throws Exception {
        JsonNode snapshot = json.readTree(claim.request());
        String prompt = snapshot.path("prompt").asText("").trim();
        if (prompt.isEmpty()) throw new IllegalArgumentException("豆包提示词不能为空");
        String size = toDoubaoSize(snapshot.path("aspectRatio").asText(), snapshot.path("imageSize").asText());

        JsonNode inputs = json.readTree(claim.inputImages());
        if (!inputs.isArray() || inputs.size() > MAX_REFERENCE_IMAGES) {
            throw new IllegalArgumentException("豆包输入图片列表无效或超过上限");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("prompt", prompt);
        payload.put("size", size);
        payload.put("watermark", false);
        payload.put("sequential_image_generation", "auto");
        payload.put("sequential_image_generation_options", Map.of("max_images", 1));

        if (!inputs.isEmpty()) {
            long perImageBudget = Math.max(256 * 1024L, MAX_TOTAL_REFERENCE_BYTES / inputs.size());
            List<String> encodedImages = new ArrayList<>(inputs.size());
            long totalBytes = 0;
            for (JsonNode input : inputs) {
                GeneratedAsset shrunk = geminiClient.downloadInputAndShrink(input.asText(), perImageBudget);
                totalBytes += shrunk.bytes().length;
                encodedImages.add("data:" + shrunk.mime() + ";base64,"
                        + Base64.getEncoder().encodeToString(shrunk.bytes()));
            }
            if (totalBytes > 10L * 1024 * 1024) {
                throw new IllegalArgumentException("豆包参考图压缩后总大小仍超过 10MB 上限");
            }
            payload.put("image", encodedImages.size() == 1 ? encodedImages.get(0) : encodedImages);
        }

        byte[] body = json.writeValueAsBytes(payload);
        if (body.length > properties.getMaxRequestBytes()) {
            throw new IllegalArgumentException("豆包参考图与提示词总量超过请求上限");
        }
        int timeoutSeconds = Math.max(300, properties.getImageRequestTimeoutSeconds());
        return new Prepared(buildGenerationsUri(endpoint), key, body, timeoutSeconds);
    }

    public List<GeneratedAsset> generate(Prepared prepared) throws Exception {
        Duration timeout = Duration.ofSeconds(prepared.timeoutSeconds());
        HttpRequest request = HttpRequest.newBuilder(prepared.uri()).timeout(timeout)
                .header("Authorization", "Bearer " + prepared.key())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(prepared.body()))
                .build();
        HttpResponse<byte[]> response = BoundedHttp.send(geminiClient.clientFor(prepared.uri()), request,
                properties.getMaxResponseBytes(), timeout);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("豆包调用未确认成功，HTTP=" + response.statusCode());
        }
        JsonNode result = json.readTree(response.body());
        JsonNode dataList = result.path("data");
        if (!dataList.isArray() || dataList.isEmpty()) {
            throw new IOException("豆包未返回图片数据");
        }
        List<GeneratedAsset> pictures = new ArrayList<>();
        for (JsonNode item : dataList) {
            if (pictures.size() >= 16) throw new IOException("豆包返回图片数量超限");
            String b64 = item.path("b64_json").asText("").trim();
            if (!b64.isEmpty()) {
                pictures.add(geminiClient.normalizeOutputImage(Base64.getDecoder().decode(b64)));
                continue;
            }
            String url = item.path("url").asText("").trim();
            if (!url.isEmpty()) {
                pictures.add(geminiClient.downloadExternalResultImage(url, Duration.ofSeconds(90)));
            }
        }
        if (pictures.isEmpty()) {
            throw new IOException("豆包未返回有效图片");
        }
        return pictures;
    }
}
