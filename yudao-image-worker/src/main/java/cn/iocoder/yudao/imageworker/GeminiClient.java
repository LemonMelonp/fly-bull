package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.stereotype.Component;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.io.*;

@Component
public class GeminiClient {
    private final WorkerProperties properties;
    private final ObjectMapper json;
    private final HttpClient directHttp;
    private final HttpClient providerHttp;
    public record Prepared(URI uri, String key, byte[] body, int timeoutSeconds) {
        @Override public String toString() { return "已准备模型请求"; }
    }
    public GeminiClient(WorkerProperties properties, ObjectMapper json) {
        this.properties = properties; this.json = json;
        this.directHttp = httpClient(null);
        this.providerHttp = httpClient(properties.effectiveProxyUrl());
    }

    private HttpClient httpClient(String proxy) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER);
        if (proxy != null && !proxy.isBlank()) {
            URI uri = proxyUri(proxy);
            builder.proxy(java.net.ProxySelector.of(new InetSocketAddress(uri.getHost(), uri.getPort())));
        }
        return builder.build();
    }

    private URI proxyUri(String value) {
        try {
            URI uri = URI.create(value);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
                    || (uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !"/".equals(uri.getRawPath()))
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
                throw new IllegalArgumentException();
            return uri;
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Worker 代理地址无效，必须为带端口的 HTTP/HTTPS 地址");
        }
    }

    HttpClient clientFor(URI uri) {
        return properties.shouldProxyProvider(uri) ? providerHttp : directHttp;
    }

    static boolean isGoogleOfficialHost(URI uri) {
        if (uri == null || uri.getHost() == null) return true;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return "generativelanguage.googleapis.com".equals(host) || host.endsWith(".googleapis.com");
    }

    static URI buildGenerateUri(URI endpoint, String model) {
        String base = endpoint.toString().replaceAll("/+$", "");
        if (base.endsWith("/v1") || base.endsWith("/v1beta")) {
            return URI.create(base + "/models/" + model + ":generateContent");
        }
        String host = endpoint.getHost();
        if (host != null && ("www.zchmy.top".equalsIgnoreCase(host) || "zchmy.top".equalsIgnoreCase(host))) {
            return URI.create(base + "/v1/models/" + model + ":generateContent");
        }
        return URI.create(base + "/v1beta/models/" + model + ":generateContent");
    }

    public Set<String> availableReferences() {
        Set<String> result = new HashSet<>();
        Set<String> references = new HashSet<>(properties.getCredentials().keySet());
        references.forEach(ref -> {
            String key = properties.resolveCredential(ref);
            if (key != null && !key.isBlank()) result.add(ref);
        });
        return result;
    }

    /** 输入和密钥校验在 started 前完成；任何 URL 都不携带平台凭据。 */
    public Prepared prepare(PlatformClient.Claim claim) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        if (route.snapshot() != null) throw new IllegalArgumentException("平台连接必须先 resolve");
        if (!"gemini".equals(route.provider()) || (route.protocol() != null && !"gemini".equals(route.protocol())))
            throw new IllegalArgumentException("Gemini 路由不支持");
        String model = route.model();
        if (model == null || !model.matches("[A-Za-z0-9._-]{1,128}")) throw new IllegalArgumentException("模型名无效");
        URI endpoint = properties.resolveEndpoint(route.endpointRef(), "gemini", "gemini", properties.getGeminiBaseUrl());
        String key = properties.resolveCredential(route.credentialRef());
        if (key == null || key.isBlank()) throw new IllegalArgumentException("本地凭据引用未就绪");
        return prepareBody(claim, model, endpoint, key);
    }

    /** v2 不查询本地密钥，不缓存 resolve 结果；对返回连接逐字段匹配 claim 快照。 */
    public Prepared prepare(PlatformClient.Claim claim, PlatformClient.Connection connection) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        ConnectionSnapshot snapshot = route.snapshot();
        if (snapshot == null || connection == null || !"gemini".equals(snapshot.provider())
                || !"gemini".equals(snapshot.protocol()) || !Objects.equals(snapshot.model(), connection.model())
                || !Objects.equals(snapshot.provider(), connection.provider())
                || !Objects.equals(snapshot.protocol(), connection.protocol())
                || !Objects.equals(snapshot.baseUrl(), connection.baseUrl())
                || connection.apiKey() == null || connection.apiKey().isBlank())
            throw new IllegalArgumentException("平台连接与任务快照不匹配");
        URI endpoint = properties.validateProviderUrl(connection.baseUrl());
        return prepareBody(claim, snapshot.model(), endpoint, connection.apiKey());
    }

    private Prepared prepareBody(PlatformClient.Claim claim, String model, URI endpoint, String key) throws Exception {
        JsonNode snapshot = json.readTree(claim.request());
        ArrayNode parts = json.createArrayNode();
        parts.add(json.createObjectNode().put("text", snapshot.path("prompt").asText()));
        JsonNode inputs = json.readTree(claim.inputImages());
        if (!inputs.isArray() || inputs.size() > 14) throw new IllegalArgumentException("输入图片列表无效");
        int referenceCount = inputs.size();
        for (JsonNode input : inputs) {
            // 与 aiec 一致：长边超限先缩放，避免 Base64 内联请求体膨胀到无法发送。
            GeneratedAsset picture = shrinkReference(download(input.asText()).bytes());
            parts.add(json.valueToTree(Map.of("inlineData", Map.of("mimeType", picture.mime(),
                    "data", Base64.getEncoder().encodeToString(picture.bytes())))));
        }
        byte[] body = json.writeValueAsBytes(Map.of("contents", List.of(Map.of("role", "user", "parts", parts)),
                "generationConfig", Map.of("responseModalities", List.of("TEXT", "IMAGE"),
                        "imageConfig", Map.of("aspectRatio", snapshot.path("aspectRatio").asText(),
                                "imageSize", snapshot.path("imageSize").asText()))));
        if (body.length > properties.getMaxRequestBytes())
            throw new IllegalArgumentException("参考图与提示词总量超过请求上限");
        // aiec 的实测经验：4K 且参考图较多时需要更长等待，否则会被误判超时。
        int timeoutSeconds = properties.getImageRequestTimeoutSeconds();
        if ("4K".equalsIgnoreCase(snapshot.path("imageSize").asText()) && referenceCount >= 3)
            timeoutSeconds += (referenceCount - 2) * 60;
        return new Prepared(buildGenerateUri(endpoint, model), key, body, timeoutSeconds);
    }

    /** MVP 只接受显式 IPv4 字面量。避免 DNS 重绑定，域名 URL 不静默降级放行。 */
    public void validateInput(URI uri) throws Exception {
        String host = uri.getHost();
        if (host == null || !host.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")
                || !properties.getInputHosts().contains(host) || uri.getUserInfo() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())))
            throw new IllegalArgumentException("输入地址不在显式 IPv4 白名单，禁止域名、凭据和重定向");
        for (String octet : host.split("\\.")) {
            if (Integer.parseInt(octet) > 255 || (octet.length() > 1 && octet.startsWith("0")))
                throw new IllegalArgumentException("IP 格式无效");
        }
        InetAddress address = InetAddress.getByName(host);
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isMulticastAddress() || host.equals("255.255.255.255"))
            throw new IllegalArgumentException("禁止本机、链路本地、元数据和广播地址");
        if ((address.isSiteLocalAddress() || "http".equals(uri.getScheme()))
                && !properties.getPrivateInputHosts().contains(host))
            throw new IllegalArgumentException("私网/明文输入必须额外显式信任");
    }

    GeneratedAsset downloadInputAndShrink(String url, long maxBytes) throws Exception {
        return shrinkReference(download(url).bytes(), maxBytes);
    }

    private GeneratedAsset download(String url) throws Exception {
        URI uri = URI.create(url);
        validateInput(uri);
        // 与 aiec 一致：大图先完整下载再缩放到 2048 长边，因此超时按 60 秒预留。
        HttpResponse<byte[]> response = BoundedHttp.send(directHttp,
            HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build(),
            properties.getMaxImageBytes(), Duration.ofSeconds(60));
        {
            if (response.statusCode() != 200) throw new IOException("输入下载失败或重定向被拒绝");
            byte[] bytes = response.body();
            return inputPicture(bytes);
        }
    }

    /** 输入存储的扩展名及响应类型可能不准确，按文件内容确定传给模型的类型。 */
    GeneratedAsset inputPicture(byte[] bytes) {
        byte[] pngSignature = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        boolean png = bytes.length > 8 && Arrays.equals(Arrays.copyOf(bytes, 8), pngSignature);
        boolean jpeg = bytes.length > 3 && bytes[0] == (byte) 0xff
                && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff;
        String mime = png ? "image/png" : jpeg ? "image/jpeg" : "";
        validatePicture(mime, bytes);
        return new GeneratedAsset(mime, bytes);
    }

    /**
     * 参考图按 aiec 的做法处理：长边超过上限时等比缩小，并统一转 JPEG。
     * 只缩小不放大；透明区域按白底合成，避免 4K 参考图 Base64 后撑爆请求体。
     */
    GeneratedAsset shrinkReference(byte[] bytes) throws IOException {
        return shrinkReference(bytes, properties.getMaxImageBytes());
    }

    GeneratedAsset shrinkReference(byte[] bytes, long maxBytes) throws IOException {
        long limit = Math.min(properties.getMaxImageBytes(), maxBytes);
        int maxEdge = properties.getReferenceImageMaxEdge();
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
        if (source == null) throw new IllegalArgumentException("图片类型或大小无效");
        int width = source.getWidth();
        int height = source.getHeight();
        int targetWidth = width;
        int targetHeight = height;
        if (Math.max(width, height) > maxEdge) {
            double scale = (double) maxEdge / Math.max(width, height);
            targetWidth = Math.max(1, (int) Math.round(width * scale));
            targetHeight = Math.max(1, (int) Math.round(height * scale));
        }
        boolean resized = targetWidth != width || targetHeight != height;
        if (!resized && bytes.length <= Math.min(properties.getReferenceImageKeepOriginalBytes(), limit)) {
            return inputPicture(bytes);
        }
        BufferedImage output = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = output.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, targetWidth, targetHeight);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        float[] qualities = {0.95f, 0.85f, 0.75f, 0.60f, 0.45f, 0.30f};
        for (float quality : qualities) {
            byte[] compressed = encodeJpeg(output, quality);
            if (compressed.length <= limit) {
                return new GeneratedAsset("image/jpeg", compressed);
            }
        }
        throw new IllegalArgumentException("参考图压缩后仍超过图片大小上限");
    }

    private static byte[] encodeJpeg(BufferedImage output, float quality) throws IOException {
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(encoded)) {
            writer.setOutput(stream);
            ImageWriteParam parameters = writer.getDefaultWriteParam();
            parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            parameters.setCompressionQuality(quality);
            writer.write(null, new IIOImage(output, null, null), parameters);
        } finally {
            writer.dispose();
        }
        return encoded.toByteArray();
    }

    /** 校验输出图片字节；非 PNG/JPEG 但可解码的图片（如 BMP/GIF/扩展 WebP）统一重编码为 PNG。 */
    GeneratedAsset normalizeOutputImage(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > properties.getMaxImageBytes())
            throw new IllegalArgumentException("图片类型或大小无效");
        byte[] pngSignature = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        if (bytes.length > 8 && Arrays.equals(Arrays.copyOf(bytes, 8), pngSignature)) {
            validatePicture("image/png", bytes);
            return new GeneratedAsset("image/png", bytes);
        }
        if (bytes.length > 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff) {
            validatePicture("image/jpeg", bytes);
            return new GeneratedAsset("image/jpeg", bytes);
        }
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
        if (decoded == null || decoded.getWidth() < 1 || decoded.getHeight() < 1
                || (long) decoded.getWidth() * decoded.getHeight() > 40_000_000L)
            throw new IllegalArgumentException("图片类型或大小无效");
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        if (!ImageIO.write(decoded, "png", encoded))
            throw new IllegalArgumentException("图片重编码失败");
        byte[] pngBytes = encoded.toByteArray();
        validatePicture("image/png", pngBytes);
        return new GeneratedAsset("image/png", pngBytes);
    }

    /** 外部模型结果 CDN 下载：仅允许公网 HTTPS，禁止凭据、内网/元数据 IP，并对每一跳重定向复验。 */
    void validatePublicHttpsUri(URI uri) throws Exception {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null)
            throw new IllegalArgumentException("结果图片地址必须为无凭据的公网 HTTPS 地址");
        InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
        if (addresses.length == 0) throw new IllegalArgumentException("结果图片域名无法解析");
        for (InetAddress address : addresses) {
            byte[] raw = address.getAddress();
            boolean uniqueLocalV6 = raw.length == 16 && (raw[0] & 0xfe) == 0xfc;
            boolean carrierNatV4 = raw.length == 4 && (raw[0] & 0xff) == 100 && (raw[1] & 0xc0) == 64;
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress() || uniqueLocalV6 || carrierNatV4)
                throw new IllegalArgumentException("禁止从私网、回环或元数据地址下载模型结果");
        }
    }

    GeneratedAsset downloadExternalResultImage(String url, Duration timeout) throws Exception {
        URI current = URI.create(url);
        for (int hop = 0; hop <= 3; hop++) {
            validatePublicHttpsUri(current);
            HttpRequest request = HttpRequest.newBuilder(current).timeout(timeout).GET().build();
            HttpResponse<byte[]> response = BoundedHttp.send(clientFor(current), request,
                    properties.getMaxImageBytes(), timeout);
            int status = response.statusCode();
            if (status == 200) {
                return normalizeOutputImage(response.body());
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = response.headers().firstValue("Location").orElse("");
                if (location.isBlank() || hop == 3) throw new IOException("结果图片重定向超限或无效");
                current = current.resolve(location);
                continue;
            }
            throw new IOException("结果图片下载失败，HTTP=" + status);
        }
        throw new IOException("结果图片下载失败");
    }

    /** 无租约上下文的调用保持单次语义。 */
    public List<GeneratedAsset> generate(Prepared prepared) throws Exception {
        return generate(prepared, null, "无子项上下文");
    }

    /** 只在 HTTP 发送边界重试明确的初始握手失败，不重跑准备、解析或上传。 */
    List<GeneratedAsset> generate(Prepared prepared, Runnable beforeCall, String context) throws Exception {
        Duration timeout = Duration.ofSeconds(prepared.timeoutSeconds());
        HttpRequest.Builder builder = HttpRequest.newBuilder(prepared.uri()).timeout(timeout)
                .header("Content-Type", "application/json");
        if (isGoogleOfficialHost(prepared.uri())) {
            builder.header("x-goog-api-key", prepared.key());
        } else {
            builder.header("Authorization", "Bearer " + prepared.key());
        }
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofByteArray(prepared.body())).build();
        HttpResponse<byte[]> response = beforeCall == null
            ? BoundedHttp.send(clientFor(prepared.uri()), request, properties.getMaxResponseBytes(), timeout)
            : new HandshakeRetry().send(
                () -> httpClient(properties.shouldProxyProvider(prepared.uri())
                    ? properties.effectiveProxyUrl() : null),
                request, properties.getMaxResponseBytes(), timeout, beforeCall, context);
        {
            if (response.statusCode() != 200) throw new IOException("供应商调用未确认成功，HTTP=" + response.statusCode());
            JsonNode result = json.readTree(response.body());
            List<GeneratedAsset> pictures = new ArrayList<>();
            for (JsonNode candidate : result.path("candidates")) {
                for (JsonNode part : candidate.path("content").path("parts")) {
                    JsonNode data = part.has("inlineData") ? part.get("inlineData") : part.get("inline_data");
                    if (data == null) continue;
                    byte[] bytes = Base64.getDecoder().decode(data.path("data").asText());
                    GeneratedAsset picture = normalizeOutputImage(bytes);
                    if (pictures.size() >= 16) throw new IOException("供应商图片数量超限");
                    pictures.add(picture);
                }
            }
            if (pictures.isEmpty()) throw new IOException("供应商未返回完整图片");
            return pictures;
        }
    }
    private void validatePicture(String mime, byte[] bytes) {
        boolean png = bytes.length > 8 && bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47;
        boolean jpeg = bytes.length > 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff;
        if (bytes.length > properties.getMaxImageBytes() || !(png && "image/png".equals(mime) || jpeg && "image/jpeg".equals(mime)))
            throw new IllegalArgumentException("图片类型或大小无效");
    }
}
