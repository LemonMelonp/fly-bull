package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

@Component
public class PlatformClient {
    public enum ErrorCode { NONE, BEFORE_CALL, CALL_RESULT_UNCERTAIN, OTHER }
    /** 仅包含可公开标识和计数，禁止放入配置、地址或异常原文。 */
    public record Metadata(String version, String instanceId, Integer capacity, Integer executingCount,
                           Set<String> providers, Set<String> protocols, Set<Integer> schemaVersions,
                           Set<String> endpointRefs, ErrorCode errorCode) { }
    public record Capabilities(Set<String> credentialRefs, Metadata metadata) { }
    /** 密钥仅用于本次任务；禁止将此对象写入日志、缓存或持久化。 */
    public record Connection(String model, String baseUrl, String apiKey, String provider, String protocol) {
        @Override public String toString() { return "任务连接凭据[已隐藏]"; }
    }
    public record ConnectionResolve(Event event, JsonNode snapshot) { }
    public Connection resolve(Claim claim, ConnectionSnapshot snapshot) throws Exception {
        JsonNode data = post("connections/resolve", new ConnectionResolve(claim.event(), snapshot.value()));
        if (data == null || !data.isObject() || data.size() != 5) throw new IOException("平台连接响应无效");
        for (String field : Set.of("model", "baseUrl", "apiKey", "provider", "protocol")) {
            if (!data.path(field).isTextual() || data.path(field).textValue().isBlank())
                throw new IOException("平台连接响应无效");
        }
        return json.treeToValue(data, Connection.class);
    }
    private final WorkerProperties properties;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    public record Event(long itemId, int attemptNo, String leaseToken) {
        @Override public String toString() { return "租约子项=" + itemId; }
    }
    public record Claim(long itemId, int attemptNo, String leaseToken, String route, String request, String inputImages, String taskType) {
        public Event event() { return new Event(itemId, attemptNo, leaseToken); }
        @Override public String toString() { return "领取子项=" + itemId; }
    }
    public PlatformClient(WorkerProperties properties, ObjectMapper json) {
        this.properties = properties; this.json = json;
    }
    public Claim claim(Set<String> references) throws Exception {
        return claim(references, null);
    }
    public Claim claim(Set<String> references, Metadata metadata) throws Exception {
        JsonNode data = post("claim", new Capabilities(references, metadata));
        return data == null || data.isNull() ? null : json.treeToValue(data, Claim.class);
    }
    public JsonNode post(String path, Object body) throws Exception {
        return send(path, "application/json", json.writeValueAsBytes(body));
    }
    public String upload(Event event, int imageNo, GeneratedAsset picture) throws Exception {
        String boundary = "worker-" + UUID.randomUUID();
        var bytes = new ByteArrayOutputStream();
        for (var field : Map.of("itemId", Long.toString(event.itemId()), "attemptNo", Integer.toString(event.attemptNo()),
                "leaseToken", event.leaseToken(), "imageNo", Integer.toString(imageNo)).entrySet()) {
            bytes.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        bytes.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"result\"\r\nContent-Type: "
                + picture.mime() + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bytes.write(picture.bytes());
        bytes.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return send("assets", "multipart/form-data; boundary=" + boundary, bytes.toByteArray()).asText();
    }
    private JsonNode send(String path, String contentType, byte[] body) throws Exception {
        String base = properties.getPlatformUrl().replaceAll("/+$", "");
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/" + path)).timeout(Duration.ofSeconds(60))
                .header("X-Worker-Id", properties.getId()).header("X-Worker-Token", properties.getToken())
                .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        HttpResponse<byte[]> response = BoundedHttp.send(http, request, 1024 * 1024, Duration.ofSeconds(60));
        {
            byte[] data = response.body();
            if (response.statusCode() != 200) throw new PlatformHttpException(response.statusCode());
            JsonNode result = json.readTree(data);
            if (result.path("code").asInt(-1) != 0)
                throw new PlatformBusinessException(result.path("code").asInt(-1));
            return result.get("data");
        }
    }
    public static final class PlatformHttpException extends IOException {
        private final int status;
        public PlatformHttpException(int status) { super("平台 HTTP 状态=" + status); this.status = status; }
        public int status() { return status; }
    }
    public static final class PlatformBusinessException extends IOException {
        private final int code;
        public PlatformBusinessException(int code) { super("平台业务码=" + code); this.code = code; }
        public int code() { return code; }
    }
    public static byte[] limited(InputStream input, long maximum) throws IOException {
        var output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int size; (size = input.read(buffer)) != -1;) {
            if ((long) output.size() + size > maximum) throw new IOException("响应超过上限");
            output.write(buffer, 0, size);
        }
        return output.toByteArray();
    }
}