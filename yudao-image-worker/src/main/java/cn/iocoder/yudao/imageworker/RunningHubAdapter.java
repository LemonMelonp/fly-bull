package cn.iocoder.yudao.imageworker;

import org.springframework.stereotype.Component;
import java.util.Set;

/** RunningHub OpenAPI v2 适配器。 */
@Component
public class RunningHubAdapter implements ProviderAdapter {
    private final RunningHubClient client;
    private final PlatformClient platform;
    private final WorkerProperties properties;

    public RunningHubAdapter(RunningHubClient client, PlatformClient platform, WorkerProperties properties) {
        this.client = client;
        this.platform = platform;
        this.properties = properties;
    }

    @Override public String provider() { return "runninghub"; }
    @Override public String defaultProtocol() { return "runninghub"; }
    @Override public Set<String> protocols() { return Set.of("runninghub"); }
    @Override public Set<String> availableReferences() { return client.availableReferences(); }

    @Override
    public Set<Integer> schemaVersions() {
        return properties.getConnectionSource() == WorkerProperties.ConnectionSource.PLATFORM
                ? Set.of(1, 2)
                : Set.of(1);
    }

    @Override
    public PreparedGeneration prepare(PlatformClient.Claim claim, ProviderRoute route) throws Exception {
        RunningHubClient.Prepared prepared;
        if (route.snapshot() == null) {
            prepared = client.prepare(claim);
        } else {
            if (properties.getConnectionSource() != WorkerProperties.ConnectionSource.PLATFORM) {
                throw new IllegalArgumentException("未启用平台连接源");
            }
            properties.validateProviderUrl(route.snapshot().baseUrl());
            prepared = client.prepare(claim, platform.resolve(claim, route.snapshot()));
        }
        return () -> client.generate(prepared);
    }
}
