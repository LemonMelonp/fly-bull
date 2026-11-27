package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Grok 视频同步适配：平台任务一次领取对应一次供应商提交，状态轮询不重新提交。 */
@Component
public class GrokClient {
    private final WorkerProperties properties;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    public record Prepared(URI endpoint, String key, byte[] body) { }
    public GrokClient(WorkerProperties properties, ObjectMapper json) { this.properties = properties; this.json = json; }
    public Set<String> availableReferences() {
        Set<String> result = new HashSet<>();
        properties.getCredentials().forEach((ref, key) -> { if (ref != null && key != null && !key.isBlank()) result.add(ref); });
        return Set.copyOf(result);
    }
    public Prepared prepare(PlatformClient.Claim claim, ProviderRoute route) throws Exception {
        if (!"grok".equals(route.provider()) || (route.protocol() != null && !"xai".equals(route.protocol())))
            throw new IllegalArgumentException("Grok 路由不支持");
        URI endpoint = properties.resolveEndpoint(route.endpointRef(), "grok", "xai", "https://api.x.ai");
        String key = properties.resolveCredential(route.credentialRef());
        if (key == null || key.isBlank()) throw new IllegalArgumentException("Grok 凭据引用未就绪");
        JsonNode request = json.readTree(claim.request());
        Map<String,Object> body = new LinkedHashMap<>();
        body.put("model", request.path("model").asText("grok-imagine-video"));
        body.put("prompt", request.path("prompt").asText());
        body.put("duration", request.path("duration").asInt(5));
        if (!request.path("aspectRatio").asText().isBlank()) body.put("aspect_ratio", request.path("aspectRatio").asText());
        if (!request.path("resolution").asText().isBlank()) body.put("resolution", request.path("resolution").asText());
        String mode = request.path("mode").asText("reference");
        JsonNode images = request.path("imageUrls");
        JsonNode videos = request.path("videoUrls");
        if ("video_edit".equals(mode) && videos.isArray() && videos.size() > 0) body.put("video_url", videos.get(0).asText());
        else if (images.isArray() && images.size() > 0) body.put("reference_image_urls", json.convertValue(images, List.class));
        return new Prepared(URI.create(endpoint.toString().replaceAll("/$", "") + "/v1/videos/generations"), key, json.writeValueAsBytes(body));
    }
    public List<GeneratedAsset> generate(Prepared prepared) throws Exception {
        JsonNode created = send(prepared.endpoint(), prepared.key(), "POST", prepared.body());
        String id = created.path("request_id").asText(created.path("id").asText());
        if (id.isBlank()) throw new java.io.IOException("Grok 未返回任务编号");
        long deadline = System.currentTimeMillis() + Duration.ofMinutes(30).toMillis();
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(5000);
            JsonNode status = send(URI.create(prepared.endpoint().toString().replace("/generations", "/") + id), prepared.key(), "GET", null);
            String state = status.path("status").asText().toLowerCase(Locale.ROOT);
            if (Set.of("failed", "expired").contains(state)) throw new java.io.IOException("Grok 视频任务失败");
            if (Set.of("done", "completed", "succeeded").contains(state)) {
                String url = status.path("video").path("url").asText(status.path("video_url").asText());
                if (url.isBlank()) throw new java.io.IOException("Grok 未返回视频地址");
                HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() != 200 || response.body().length > properties.getMaxVideoBytes()) throw new java.io.IOException("Grok 视频下载失败或文件过大");
                return List.of(new GeneratedAsset("video/mp4", response.body()));
            }
        }
        throw new java.io.IOException("Grok 视频任务等待超时");
    }
    private JsonNode send(URI uri, String key, String method, byte[] body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10)).header("Authorization", "Bearer " + key);
        HttpRequest request = "POST".equals(method) ? builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body)).build() : builder.GET().build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() < 200 || response.statusCode() >= 300) throw new java.io.IOException("Grok 请求失败");
        return json.readTree(response.body());
    }
}