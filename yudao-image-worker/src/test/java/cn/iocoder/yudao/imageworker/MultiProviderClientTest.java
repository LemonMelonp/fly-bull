package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MultiProviderClientTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void workerPropertiesEnforceHttpsAndExplicitHttpWhitelistAndProxyRouting() {
        WorkerProperties properties = new WorkerProperties();
        properties.setTrustedProviderHosts(Set.of(
                "generativelanguage.googleapis.com",
                "api.vectorengine.ai",
                "www.linkaihub.com",
                "www.zchmy.top",
                "www.runninghub.ai",
                "ark.cn-beijing.volces.com"));
        properties.setTrustedHttpProviderHosts(Set.of("www.zchmy.top"));
        properties.setProxiedProviderHosts(Set.of("generativelanguage.googleapis.com"));

        assertEquals("www.runninghub.ai",
                properties.validateProviderUrl("https://www.runninghub.ai").getHost());
        assertEquals("www.zchmy.top",
                properties.validateProviderUrl("http://www.zchmy.top/v1").getHost());
        assertThrows(IllegalArgumentException.class,
                () -> properties.validateProviderUrl("http://www.linkaihub.com"));
        assertThrows(IllegalArgumentException.class,
                () -> properties.validateProviderUrl("https://untrusted.example.com"));

        assertTrue(properties.shouldProxyProvider(URI.create("https://generativelanguage.googleapis.com")));
        assertFalse(properties.shouldProxyProvider(URI.create("https://api.vectorengine.ai")));
        assertFalse(properties.shouldProxyProvider(URI.create("https://www.linkaihub.com")));
        assertFalse(properties.shouldProxyProvider(URI.create("https://www.runninghub.ai")));
        assertFalse(properties.shouldProxyProvider(URI.create("https://ark.cn-beijing.volces.com")));
    }

    @Test
    void geminiClientDistinguishesOfficialHostAndRelayEndpoints() {
        assertTrue(GeminiClient.isGoogleOfficialHost(URI.create("https://generativelanguage.googleapis.com/v1beta")));
        assertFalse(GeminiClient.isGoogleOfficialHost(URI.create("https://www.linkaihub.com/v1beta")));
        assertFalse(GeminiClient.isGoogleOfficialHost(URI.create("http://www.zchmy.top/v1")));
        assertFalse(GeminiClient.isGoogleOfficialHost(URI.create("https://api.vectorengine.ai")));

        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-nano-banana-2.1:generateContent",
                GeminiClient.buildGenerateUri(URI.create("https://generativelanguage.googleapis.com"),
                        "gemini-nano-banana-2.1").toString());
        assertEquals("https://www.linkaihub.com/v1beta/models/gemini-3-pro-image-preview:generateContent",
                GeminiClient.buildGenerateUri(URI.create("https://www.linkaihub.com/v1beta/"),
                        "gemini-3-pro-image-preview").toString());
        assertEquals("http://www.zchmy.top/v1/models/gemini-3.1-flash-image-preview-token:generateContent",
                GeminiClient.buildGenerateUri(URI.create("http://www.zchmy.top"),
                        "gemini-3.1-flash-image-preview-token").toString());
        assertEquals("http://www.zchmy.top/v1/models/gemini-3.1-flash-image-preview-token:generateContent",
                GeminiClient.buildGenerateUri(URI.create("http://www.zchmy.top/v1"),
                        "gemini-3.1-flash-image-preview-token").toString());
    }

    @Test
    void runningHubClientResolvesSlugAndExtractsResults() throws Exception {
        assertEquals("rhart-image-n-g31-flash-official", RunningHubClient.resolveEndpointSlug("rh-nano-banana-2"));
        assertEquals("rhart-image-n-g31-flash-official",
                RunningHubClient.resolveEndpointSlug("rhart-image-n-g31-flash-official"));
        assertEquals("https://www.runninghub.ai/openapi/v2",
                RunningHubClient.buildOpenApiV2Base(URI.create("https://www.runninghub.ai/")));
        assertEquals("https://www.runninghub.ai/openapi/v2",
                RunningHubClient.buildOpenApiV2Base(URI.create("https://www.runninghub.ai/openapi/v2")));

        var wrapped = json.readTree("{\"code\":0,\"data\":{\"taskId\":\"t-1\",\"status\":\"SUCCESS\","
                + "\"results\":[{\"outputType\":\"png\",\"url\":\"https://cdn.example.com/a.png\"}]}}");
        var unwrapped = RunningHubClient.unwrapResponse(wrapped);
        assertEquals("t-1", unwrapped.path("taskId").asText());
        assertEquals(List.of("https://cdn.example.com/a.png"), RunningHubClient.extractResultUrls(unwrapped));
    }

    @Test
    void doubaoClientEnforcesPixelBoundsAndBuildsArkEndpoint() {
        assertEquals("https://ark.cn-beijing.volces.com/api/v3/images/generations",
                DoubaoClient.buildGenerationsUri(URI.create("https://ark.cn-beijing.volces.com")).toString());
        assertEquals("https://ark.cn-beijing.volces.com/api/v3/images/generations",
                DoubaoClient.buildGenerationsUri(URI.create("https://ark.cn-beijing.volces.com/api/v3/")).toString());

        assertEquals("2304x3072", DoubaoClient.toDoubaoSize("3:4", "2K"));
        assertEquals("2048x2048", DoubaoClient.toDoubaoSize("1:1", "2K"));
        assertEquals("3072x3072", DoubaoClient.toDoubaoSize("1:1", "4K"));

        for (String ratio : List.of("1:1", "3:4", "4:3", "9:16", "16:9", "4:5", "5:4", "21:9")) {
            for (String level : List.of("1K", "2K", "4K")) {
                String[] parts = DoubaoClient.toDoubaoSize(ratio, level).split("x");
                long pixels = Long.parseLong(parts[0]) * Long.parseLong(parts[1]);
                assertTrue(pixels >= DoubaoClient.MIN_PIXELS && pixels <= DoubaoClient.MAX_PIXELS,
                        ratio + "@" + level + " -> " + parts[0] + "x" + parts[1]);
            }
        }
    }

    @Test
    void providerRegistryRegistersAllFourProvidersForPlatformV2() {
        WorkerProperties properties = new WorkerProperties();
        PlatformClient platform = new PlatformClient(properties, json);
        GeminiClient gemini = new GeminiClient(properties, json);
        RunningHubClient runningHub = new RunningHubClient(properties, json, gemini);
        DoubaoClient doubao = new DoubaoClient(properties, json, gemini);
        GrokClient grok = new GrokClient(properties, json);

        ProviderRegistry registry = new ProviderRegistry(List.of(
                new GeminiAdapter(gemini, platform, properties),
                new RunningHubAdapter(runningHub, platform, properties),
                new DoubaoAdapter(doubao, platform, properties),
                new GrokAdapter(grok)), json);

        assertEquals(Set.of("gemini", "runninghub", "doubao", "grok"), registry.providers());
        assertEquals(Set.of("gemini", "runninghub", "ark", "xai"), registry.protocols());
        assertEquals(Set.of(1, 2), registry.schemaVersions());
    }
}
