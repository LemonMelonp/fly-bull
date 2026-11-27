package cn.iocoder.yudao.imageworker;

import org.springframework.stereotype.Component;
import java.util.Set;

@Component
public class GrokAdapter implements ProviderAdapter {
    private final GrokClient client;
    public GrokAdapter(GrokClient client) { this.client = client; }
    @Override public String provider() { return "grok"; }
    @Override public String defaultProtocol() { return "xai"; }
    @Override public Set<String> protocols() { return Set.of("xai"); }
    @Override public Set<String> availableReferences() { return client.availableReferences(); }
    @Override public PreparedGeneration prepare(PlatformClient.Claim claim, ProviderRoute route) throws Exception {
        GrokClient.Prepared prepared = client.prepare(claim, route);
        return () -> client.generate(prepared);
    }
}