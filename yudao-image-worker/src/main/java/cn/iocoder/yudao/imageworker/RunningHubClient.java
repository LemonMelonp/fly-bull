package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;

/** RunningHub OpenAPI v2 生图客户端：内网原图先本地压缩再上传临时素材，提交任务单次执行防重复计费。 */
@Component
public class RunningHubClient {
    public static final String DEFAULT_BASE_URL = "https://www.runninghub.ai";
    private static final int MAX_REFERENCE_IMAGES = 14;
    private static final long MAX_REFERENCE_IMAGE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> SUPPORTED_RESOLUTIONS = Set.of("1k", "2k", "4k");
    private static final Set<String> TERMINAL_FAILURE_STATES = Set.of("FAILED", "CANCELLED", "CANCELED");
    private static final Set<String> RESULT_IMAGE_TYPES = Set.of("", "png", "jpg", "jpeg", "webp");

    private final WorkerProperties properties;
    private final ObjectMapper json;
    private final GeminiClient geminiClient;

    public record Prepared(String v2Base, String slug, String key, String prompt,
                           String aspectRatio, String resolution, List<GeneratedAsset> referenceImages) {
        @Override public String toString() { return "已准备 RunningHub 请求"; }
    }

    public RunningHubClient(WorkerProperties properties, ObjectMapper json, GeminiClient geminiClient) {
        this.properties = properties;
        this.json = json;
        this.geminiClient = geminiClient;
    }

    public Set<String> availableReferences() {
        return geminiClient.availableReferences();
    }

    static String resolveEndpointSlug(String model) {
        if (model == null || !model.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new IllegalArgumentException("RunningHub 模型标识无效");
        }
        String normalized = model.toLowerCase(Locale.ROOT);
        if ("rh-nano-banana-2".equals(normalized)) {
            return "rhart-image-n-g31-flash-official";
        }
        return model;
    }

    static String buildOpenApiV2Base(URI endpoint) {
        String base = endpoint.toString().replaceAll("/+$", "");
        return base.endsWith("/openapi/v2") ? base : base + "/openapi/v2";
    }

    public Prepared prepare(PlatformClient.Claim claim) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        if (route.snapshot() != null) throw new IllegalArgumentException("平台连接必须先 resolve");
        if (!"runninghub".equals(route.provider())
                || (route.protocol() != null && !"runninghub".equals(route.protocol()))) {
            throw new IllegalArgumentException("RunningHub 路由不支持");
        }
        URI endpoint = properties.resolveEndpoint(route.endpointRef(), "runninghub", "runninghub", DEFAULT_BASE_URL);
        String key = properties.resolveCredential(route.credentialRef());
        if (key == null || key.isBlank()) throw new IllegalArgumentException("本地凭据引用未就绪");
        return prepareBody(claim, route.model(), endpoint, key);
    }

    public Prepared prepare(PlatformClient.Claim claim, PlatformClient.Connection connection) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        ConnectionSnapshot snapshot = route.snapshot();
        if (snapshot == null || connection == null
                || !"runninghub".equals(snapshot.provider())
                || !"runninghub".equals(snapshot.protocol())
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
        String slug = resolveEndpointSlug(model);
        JsonNode snapshot = json.readTree(claim.request());
        String prompt = snapshot.path("prompt").asText("").trim();
        if (prompt.isEmpty() || prompt.length() > 20000) {
            throw new IllegalArgumentException("RunningHub 提示词长度必须在 1 到 20000 字符之间");
        }
        String aspectRatio = snapshot.path("aspectRatio").asText("1:1").trim();
        if (aspectRatio.isEmpty()) aspectRatio = "1:1";
        String resolution = snapshot.path("imageSize").asText("2K").trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_RESOLUTIONS.contains(resolution)) {
            throw new IllegalArgumentException("RunningHub 仅支持 1K、2K、4K 分辨率");
        }
        JsonNode inputs = json.readTree(claim.inputImages());
        if (!inputs.isArray() || inputs.size() > MAX_REFERENCE_IMAGES) {
            throw new IllegalArgumentException("RunningHub 输入图片列表无效或超过 14 张上限");
        }
        List<GeneratedAsset> references = new ArrayList<>(inputs.size());
        for (JsonNode input : inputs) {
            references.add(geminiClient.downloadInputAndShrink(input.asText(), MAX_REFERENCE_IMAGE_BYTES));
        }
        return new Prepared(buildOpenApiV2Base(endpoint), slug, key, prompt,
                aspectRatio, resolution, List.copyOf(references));
    }

    public List<GeneratedAsset> generate(Prepared prepared) throws Exception {
        URI baseUri = URI.create(prepared.v2Base());
        List<String> uploadedUrls = new ArrayList<>(prepared.referenceImages().size());
        Map<String, String> digestCache = new HashMap<>();
        for (int index = 0; index < prepared.referenceImages().size(); index++) {
            GeneratedAsset image = prepared.referenceImages().get(index);
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image.bytes()));
            String cached = digestCache.get(digest);
            if (cached != null) {
                uploadedUrls.add(cached);
                continue;
            }
            String downloadUrl = uploadReferenceImage(baseUri, prepared.key(), image, index + 1);
            digestCache.put(digest, downloadUrl);
            uploadedUrls.add(downloadUrl);
        }

        Map<String, Object> submitPayload = new LinkedHashMap<>();
        String modePath;
        if (!uploadedUrls.isEmpty()) {
            modePath = "/image-to-image";
            submitPayload.put("imageUrls", uploadedUrls);
        } else {
            modePath = "/text-to-image";
        }
        submitPayload.put("prompt", prepared.prompt());
        submitPayload.put("aspectRatio", prepared.aspectRatio());
        submitPayload.put("resolution", prepared.resolution());

        URI submitUri = URI.create(prepared.v2Base() + "/" + prepared.slug() + modePath);
        JsonNode submitted = unwrapResponse(postJson(submitUri, prepared.key(), submitPayload));
        String taskId = submitted.path("taskId").asText("").trim();
        if (taskId.isEmpty()) {
            throw new IOException("RunningHub 未返回 taskId");
        }

        JsonNode completed = waitForResult(URI.create(prepared.v2Base() + "/query"), prepared.key(), submitted, taskId);
        List<String> resultUrls = extractResultUrls(completed);
        if (resultUrls.isEmpty()) {
            throw new IOException("RunningHub 任务成功但未返回结果图片");
        }
        List<GeneratedAsset> assets = new ArrayList<>();
        for (String url : resultUrls) {
            if (assets.size() >= 16) throw new IOException("RunningHub 返回图片数量超限");
            assets.add(geminiClient.downloadExternalResultImage(url, Duration.ofSeconds(120)));
        }
        return assets;
    }

    private String uploadReferenceImage(URI baseUri, String key, GeneratedAsset image, int index) throws Exception {
        URI uploadUri = URI.create(baseUri.toString() + "/media/upload/binary");
        String ext = "image/jpeg".equals(image.mime()) ? ".jpg" : ".png";
        String boundary = "rh-worker-" + UUID.randomUUID();
        ByteArrayOutputStream multipart = new ByteArrayOutputStream(image.bytes().length + 512);
        multipart.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"reference_"
                + index + ext + "\"\r\nContent-Type: " + image.mime() + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        multipart.write(image.bytes());
        multipart.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        Duration timeout = Duration.ofSeconds(120);
        HttpRequest request = HttpRequest.newBuilder(uploadUri).timeout(timeout)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipart.toByteArray()))
                .build();
        HttpResponse<byte[]> response = BoundedHttp.send(geminiClient.clientFor(uploadUri), request,
                4 * 1024 * 1024, timeout);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("RunningHub 参考图上传失败，HTTP=" + response.statusCode());
        }
        JsonNode payload = json.readTree(response.body());
        JsonNode codeNode = payload.get("code");
        if (codeNode != null && !codeNode.isNull()) {
            String codeText = codeNode.asText("").trim();
            if (!codeText.isEmpty() && !"0".equals(codeText)) {
                throw new IOException("RunningHub 参考图上传业务码=" + codeText);
            }
        }
        JsonNode data = payload.path("data");
        String downloadUrl = data.path("download_url").asText(data.path("downloadUrl").asText("")).trim();
        if (downloadUrl.isEmpty()) {
            throw new IOException("RunningHub 参考图上传未返回 download_url");
        }
        return downloadUrl;
    }

    private JsonNode waitForResult(URI queryUri, String key, JsonNode initial, String taskId) throws Exception {
        JsonNode current = initial;
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(properties.getRunningHubPollTimeoutSeconds()).toNanos();
        long intervalMillis = properties.getRunningHubPollIntervalSeconds() * 1000L;
        int consecutiveQueryErrors = 0;

        while (true) {
            String status = current.path("status").asText("").trim().toUpperCase(Locale.ROOT);
            if ("SUCCESS".equals(status)) {
                return current;
            }
            if (TERMINAL_FAILURE_STATES.contains(status)) {
                throw new IOException("RunningHub 任务执行失败，状态=" + status);
            }
            if (System.nanoTime() >= deadlineNanos) {
                throw new IOException("RunningHub 任务等待超时");
            }
            Thread.sleep(intervalMillis);
            try {
                current = unwrapResponse(postJson(queryUri, key, Map.of("taskId", taskId)));
                consecutiveQueryErrors = 0;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception queryEx) {
                consecutiveQueryErrors++;
                if (consecutiveQueryErrors >= 5) {
                    throw new IOException("RunningHub 状态连续查询失败", queryEx);
                }
            }
        }
    }

    private JsonNode postJson(URI uri, String key, Map<String, Object> payload) throws Exception {
        Duration timeout = Duration.ofSeconds(120);
        byte[] body = json.writeValueAsBytes(payload);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        HttpResponse<byte[]> response = BoundedHttp.send(geminiClient.clientFor(uri), request,
                4 * 1024 * 1024, timeout);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("RunningHub API 调用失败，HTTP=" + response.statusCode());
        }
        return json.readTree(response.body());
    }

    static JsonNode unwrapResponse(JsonNode node) {
        if (node == null || !node.isObject()) return node;
        JsonNode nested = node.get("data");
        if (nested != null && nested.isObject() && !node.hasNonNull("taskId")) {
            return nested;
        }
        return node;
    }

    static List<String> extractResultUrls(JsonNode payload) {
        if (payload == null) return List.of();
        JsonNode results = payload.path("results");
        if (!results.isArray()) return List.of();
        List<String> urls = new ArrayList<>();
        for (JsonNode item : results) {
            if (item == null || !item.isObject()) continue;
            String outputType = item.path("outputType").asText("").trim().toLowerCase(Locale.ROOT);
            String url = item.path("url").asText("").trim();
            if (!url.isEmpty() && RESULT_IMAGE_TYPES.contains(outputType)) {
                urls.add(url);
            }
        }
        return urls;
    }
}
