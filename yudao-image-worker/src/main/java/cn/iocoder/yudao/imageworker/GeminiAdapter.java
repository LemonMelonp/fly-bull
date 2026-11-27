package cn.iocoder.yudao.imageworker;

import org.springframework.stereotype.Component;
import java.util.Set;

/** 当前唯一生产适配器，保留 Gemini 原有请求和响应处理。 */
@Component
public class GeminiAdapter implements ProviderAdapter {
    private final GeminiClient client;
    private final PlatformClient platform;
    private final WorkerProperties properties;
    public GeminiAdapter(GeminiClient client, PlatformClient platform, WorkerProperties properties) {
        this.client = client; this.platform = platform; this.properties = properties;
    }
    @Override public String provider() { return "gemini"; }
    @Override public String defaultProtocol() { return "gemini"; }
    @Override public Set<String> protocols() { return Set.of("gemini"); }
    @Override public Set<String> availableReferences() { return client.availableReferences(); }
    @Override public Set<Integer> schemaVersions() {
        return properties.getConnectionSource() == WorkerProperties.ConnectionSource.PLATFORM ? Set.of(1, 2) : Set.of(1);
    }
    @Override public PreparedGeneration prepare(PlatformClient.Claim claim, ProviderRoute route) throws Exception {
        GeminiClient.Prepared prepared;
        if (route.snapshot() == null) {
            prepared = client.prepare(claim);
        } else {
            if (properties.getConnectionSource() != WorkerProperties.ConnectionSource.PLATFORM)
                throw new IllegalArgumentException("未启用平台连接源");
            // 在发出 resolve 前先验证供应商域名，平台响应也必须再次校验。
            properties.validateProviderUrl(route.snapshot().baseUrl());
            prepared = client.prepare(claim, platform.resolve(claim, route.snapshot()));
        }
        return new PreparedGeneration() {
            public java.util.List<GeneratedAsset> generate() throws Exception {
                return client.generate(prepared);
            }
            public java.util.List<GeneratedAsset> generate(Runnable beforeCall) throws Exception {
                return client.generate(prepared, beforeCall, "子项 " + claim.itemId());
            }
        };
    }
}