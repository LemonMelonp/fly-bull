package cn.iocoder.yudao.imageworker;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.net.URI;
import java.util.*;

/** 不使用会打印凭据的自动 toString。 */
@ConfigurationProperties("worker")
public class WorkerProperties {
    public enum ConnectionSource { PLATFORM, LOCAL }
    private ConnectionSource connectionSource = ConnectionSource.PLATFORM;
    private Set<String> trustedProviderHosts = new HashSet<>(Set.of("generativelanguage.googleapis.com"));
    private Set<String> trustedHttpProviderHosts = new HashSet<>();
    private Set<String> proxiedProviderHosts = new HashSet<>(Set.of("generativelanguage.googleapis.com"));
    public ConnectionSource getConnectionSource() { return connectionSource; }
    public void setConnectionSource(ConnectionSource value) { connectionSource = value; }
    public Set<String> getTrustedProviderHosts() { return trustedProviderHosts; }
    public void setTrustedProviderHosts(Set<String> value) { trustedProviderHosts = value; }
    public Set<String> getTrustedHttpProviderHosts() { return trustedHttpProviderHosts; }
    public void setTrustedHttpProviderHosts(Set<String> value) { trustedHttpProviderHosts = value; }
    public Set<String> getProxiedProviderHosts() { return proxiedProviderHosts; }
    public void setProxiedProviderHosts(Set<String> value) { proxiedProviderHosts = value; }
    public boolean shouldProxyProvider(URI uri) {
        if (uri == null || uri.getHost() == null) return false;
        return containsHost(proxiedProviderHosts, uri.getHost().toLowerCase(Locale.ROOT));
    }
    private static boolean containsHost(Set<String> hosts, String normalizedHost) {
        if (hosts == null || normalizedHost == null) return false;
        for (String item : hosts) {
            if (item != null && normalizedHost.equals(item.trim().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }
    /** 域名由本地运维授权，绝不信任平台下发的白名单或通配符。 */
    public URI validateProviderUrl(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null)
                throw new IllegalArgumentException();
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            boolean trustedHost = containsHost(trustedProviderHosts, host);
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            boolean trustedHttp = "http".equalsIgnoreCase(uri.getScheme())
                    && containsHost(trustedHttpProviderHosts, host);
            if (!trustedHost || !(https || trustedHttp))
                throw new IllegalArgumentException();
            return uri;
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("供应商地址必须为本地可信域名的受控地址且不含凭据、查询或片段");
        }
    }
    private boolean enabled;
    private String platformUrl = "";
    private String id = "";
    private String token = "";
    private String geminiBaseUrl = "https://generativelanguage.googleapis.com";
    /** Gemini 外网请求代理；为空时依次读取 HTTPS_PROXY、HTTP_PROXY。 */
    private String proxyUrl = "";
    private Map<String, Endpoint> endpoints = new HashMap<>();
    /** 仅允许运维在本地配置端点，绑定供应商与协议，避免跨供应商发送密钥。 */
    public static class Endpoint {
        private String provider;
        private String protocol;
        private String baseUrl;
        public String getProvider() { return provider; }
        public void setProvider(String value) { provider = value; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String value) { protocol = value; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String value) { baseUrl = value; }
    }
    public Map<String, Endpoint> getEndpoints() { return endpoints; }
    public void setEndpoints(Map<String, Endpoint> value) { endpoints = value; }
    public URI resolveEndpoint(String reference, String provider, String protocol, String defaultUrl) {
        String url = defaultUrl;
        if (reference != null) {
            Endpoint endpoint = endpoints.get(reference);
            if (endpoint == null || !provider.equals(endpoint.getProvider()) || !protocol.equals(endpoint.getProtocol()))
                throw new IllegalArgumentException("本地端点引用不存在或供应商/协议不匹配");
            url = endpoint.getBaseUrl();
        }
        try {
            return validateProviderUrl(url);
        } catch (RuntimeException invalid) {
            // 不附带原异常，避免 URI 解析错误泄露配置内容。
            throw new IllegalArgumentException("供应商端点必须为受控地址");
        }
    }
    private Map<String, String> credentialEnv = new HashMap<>();
    private Map<String, String> credentials = new HashMap<>();
    private Set<String> inputHosts = new HashSet<>();
    private Set<String> privateInputHosts = new HashSet<>();
    private boolean insecureLocalTest;
    private int reportAttempts = 5;
    private int imageConcurrency = 3;
    private int videoConcurrency = 1;
    private String spoolDirectory = "./data/result-spool";
    private long spoolMaxBytes = 1073741824L;
    public String getSpoolDirectory() { return spoolDirectory; }
    public void setSpoolDirectory(String value) { spoolDirectory = value; }
    public long getSpoolMaxBytes() { return spoolMaxBytes; }
    public void setSpoolMaxBytes(long value) { spoolMaxBytes = value; }
    /**
     * 单张图片字节上限，同时约束输入参考图下载和模型返回的图片。
     * 4K PNG（含透明通道）常见 20~50MB，与 aiec 一致按 64MB 放行；下载后会缩放到 referenceImageMaxEdge 再发送。
     */
    private long maxImageBytes = 67108864;
    private long maxVideoBytes = 524288000;
    private long maxResponseBytes = 67108864;
    /** 参考图长边上限；超过则等比缩放并转 JPEG，避免 Base64 内联请求体过大。 */
    private int referenceImageMaxEdge = 2048;
    /** 未超长边且体积不超过该值的参考图保留原字节，避免无谓重编码。 */
    private long referenceImageKeepOriginalBytes = 4194304L;
    /** Base64 内联后的请求体上限。 */
    private long maxRequestBytes = 67108864L;
    /** 单次模型调用超时（秒）；4K 多参考图会按数量加时。 */
    private int imageRequestTimeoutSeconds = 600;
    /** RunningHub 任务轮询间隔（秒）。 */
    private int runningHubPollIntervalSeconds = 5;
    /** RunningHub 任务轮询最大等待时间（秒）。 */
    private int runningHubPollTimeoutSeconds = 600;
    public void validate() {
        if (!enabled) return;
        if (spoolDirectory == null || spoolDirectory.isBlank() || spoolMaxBytes < maxResponseBytes + 65536L)
            throw new IllegalArgumentException("临时结果目录不能为空且配额必须足够容纳一批结果");
        if (token == null || token.length() < 32)
            throw new IllegalArgumentException("请在配置文件 worker.token 中填写至少32字符的机器令牌");
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("worker.id 不能为空");
        if (platformUrl == null || platformUrl.isBlank())
            throw new IllegalArgumentException("worker.platform-url 不能为空");
        if (connectionSource == null) throw new IllegalArgumentException("连接源不能为空");
        if (connectionSource == ConnectionSource.LOCAL && credentials.isEmpty())
            throw new IllegalArgumentException("请在配置文件 worker.credentials 中配置供应商密钥");
        if (reportAttempts < 1 || reportAttempts > 20 || imageConcurrency < 1 || imageConcurrency > 32
            || videoConcurrency < 1 || videoConcurrency > 8 || maxImageBytes < 1 || maxImageBytes > 67108864
            || maxVideoBytes < 1 || maxVideoBytes > 1073741824L
                || maxResponseBytes < 1 || maxResponseBytes > 67108864
                || referenceImageMaxEdge < 512 || referenceImageMaxEdge > 4096
                || referenceImageKeepOriginalBytes < 1 || referenceImageKeepOriginalBytes > 20971520
                || maxRequestBytes < 1 || maxRequestBytes > 67108864
                || imageRequestTimeoutSeconds < 60 || imageRequestTimeoutSeconds > 1800
                || runningHubPollIntervalSeconds < 1 || runningHubPollIntervalSeconds > 60
                || runningHubPollTimeoutSeconds < 30 || runningHubPollTimeoutSeconds > 1800)
            throw new IllegalArgumentException("Worker 回报次数、图片缩放或请求/响应大小上限超出允许范围");
        URI uri = URI.create(platformUrl);
        if ((!"https".equalsIgnoreCase(uri.getScheme()) && !(insecureLocalTest && "http".equalsIgnoreCase(uri.getScheme()) && isLocalTestHost(uri.getHost())))
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.getHost() == null || id.isBlank() || token.length() < 32)
            throw new IllegalArgumentException("worker.platform-url 必须为 HTTPS；局域网 HTTP 仅允许私网地址且需开启 worker.insecure-local-test，地址不能带用户信息、查询参数或片段");
        URI gemini = URI.create(geminiBaseUrl);
        if (!"https".equals(gemini.getScheme()) || gemini.getHost() == null || gemini.getUserInfo() != null
                || gemini.getQuery() != null || gemini.getFragment() != null)
            throw new IllegalArgumentException("Gemini 端点必须为受控 HTTPS 地址");
        if (!inputHosts.containsAll(privateInputHosts)) throw new IllegalArgumentException("私网白名单必须是输入白名单子集");
        for (String httpHost : trustedHttpProviderHosts) {
            if (httpHost == null || !containsHost(trustedProviderHosts, httpHost.toLowerCase(Locale.ROOT)))
                throw new IllegalArgumentException("明文 HTTP 供应商白名单必须是可信供应商域名子集");
        }
        credentials.forEach((reference, key) -> {
            if (!reference.matches("[A-Za-z0-9_-]{1,128}") || key == null || key.isBlank())
                throw new IllegalArgumentException("worker.credentials 的引用名无效或密钥为空，请在配置文件填写");
        });
    }
    private boolean isLocalTestHost(String host) {
        if (host == null) return false;
        String normalized = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalized) || "127.0.0.1".equals(normalized)) return true;
        String[] octets = normalized.split("\\.", -1);
        if (octets.length != 4) return false;
        try {
            int first = Integer.parseInt(octets[0]);
            int second = Integer.parseInt(octets[1]);
            for (String octet : octets) if (octet.isEmpty() || Integer.parseInt(octet) < 0 || Integer.parseInt(octet) > 255) return false;
            return first == 10 || (first == 172 && second >= 16 && second <= 31)
                    || (first == 192 && second == 168);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public String getPlatformUrl() { return platformUrl; }
    public void setPlatformUrl(String value) { platformUrl = value; }
    public String getId() { return id; }
    public void setId(String value) { id = value; }
    public String getToken() { return token; }
    public void setToken(String value) { token = value; }
    public String getGeminiBaseUrl() { return geminiBaseUrl; }
    public void setGeminiBaseUrl(String value) { geminiBaseUrl = value; }
    public String getProxyUrl() { return proxyUrl; }
    public void setProxyUrl(String value) { proxyUrl = value; }
    public String effectiveProxyUrl() {
        if (proxyUrl != null && !proxyUrl.isBlank()) return proxyUrl.trim();
        String https = System.getenv("HTTPS_PROXY");
        if (https != null && !https.isBlank()) return https.trim();
        String http = System.getenv("HTTP_PROXY");
        return http == null ? "" : http.trim();
    }
    public Map<String, String> getCredentialEnv() { return credentialEnv; }
    public Map<String, String> getCredentials() { return credentials; }
    public void setCredentials(Map<String, String> value) { credentials = value; }
    /** 仅从配置读取密钥；禁止记录返回值。 */
    public String resolveCredential(String reference) {
        return credentials.get(reference);
    }
    public void setCredentialEnv(Map<String, String> value) { credentialEnv = value; }
    public Set<String> getInputHosts() { return inputHosts; }
    public void setInputHosts(Set<String> value) { inputHosts = value; }
    public Set<String> getPrivateInputHosts() { return privateInputHosts; }
    public void setPrivateInputHosts(Set<String> value) { privateInputHosts = value; }
    public boolean isInsecureLocalTest() { return insecureLocalTest; }
    public void setInsecureLocalTest(boolean value) { insecureLocalTest = value; }
    public int getReportAttempts() { return reportAttempts; }
    public void setReportAttempts(int value) { reportAttempts = value; }
    public int getImageConcurrency() { return imageConcurrency; }
    public void setImageConcurrency(int value) { imageConcurrency = value; }
    public int getVideoConcurrency() { return videoConcurrency; }
    public void setVideoConcurrency(int value) { videoConcurrency = value; }
    public long getMaxImageBytes() { return maxImageBytes; }
    public void setMaxImageBytes(long value) { maxImageBytes = value; }
    public long getMaxVideoBytes() { return maxVideoBytes; }
    public void setMaxVideoBytes(long value) { maxVideoBytes = value; }
    public long getMaxResponseBytes() { return maxResponseBytes; }
    public void setMaxResponseBytes(long value) { maxResponseBytes = value; }
    public int getReferenceImageMaxEdge() { return referenceImageMaxEdge; }
    public void setReferenceImageMaxEdge(int value) { referenceImageMaxEdge = value; }
    public long getReferenceImageKeepOriginalBytes() { return referenceImageKeepOriginalBytes; }
    public void setReferenceImageKeepOriginalBytes(long value) { referenceImageKeepOriginalBytes = value; }
    public long getMaxRequestBytes() { return maxRequestBytes; }
    public void setMaxRequestBytes(long value) { maxRequestBytes = value; }
    public int getImageRequestTimeoutSeconds() { return imageRequestTimeoutSeconds; }
    public void setImageRequestTimeoutSeconds(int value) { imageRequestTimeoutSeconds = value; }
    public int getRunningHubPollIntervalSeconds() { return runningHubPollIntervalSeconds; }
    public void setRunningHubPollIntervalSeconds(int value) { runningHubPollIntervalSeconds = value; }
    public int getRunningHubPollTimeoutSeconds() { return runningHubPollTimeoutSeconds; }
    public void setRunningHubPollTimeoutSeconds(int value) { runningHubPollTimeoutSeconds = value; }
}
