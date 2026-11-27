package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class ProviderRegistry {
    private final Map<String, ProviderAdapter> adapters;
    private final ObjectMapper json;
    public ProviderRegistry(List<ProviderAdapter> adapters, ObjectMapper json) {
        this.json = json;
        Map<String, ProviderAdapter> registered = new HashMap<>();
        for (ProviderAdapter adapter : adapters) {
            if (registered.putIfAbsent(adapter.provider(), adapter) != null)
                throw new IllegalArgumentException("供应商重复注册");
        }
        this.adapters = Map.copyOf(registered);
    }
    public Set<String> availableReferences() {
        Set<String> references = new HashSet<>();
        adapters.values().forEach(adapter -> references.addAll(adapter.availableReferences()));
        return Set.copyOf(references);
    }
    public Set<String> providers() { return adapters.keySet(); }
    public Set<Integer> schemaVersions() {
        Set<Integer> result = new HashSet<>();
        adapters.values().forEach(adapter -> result.addAll(adapter.schemaVersions()));
        return Set.copyOf(result);
    }
    public Set<String> protocols() {
        Set<String> result = new HashSet<>();
        adapters.values().forEach(adapter -> result.addAll(adapter.protocols()));
        return Set.copyOf(result);
    }
    /** 只声明本地存在、绑定已注册适配器且通过端点校验的引用，不上传 URL。 */
    public Set<String> endpointReferences(WorkerProperties properties) {
        Set<String> result = new HashSet<>();
        properties.getEndpoints().forEach((reference, endpoint) -> {
            if (reference == null || !reference.matches("[A-Za-z0-9._-]{1,128}") || endpoint == null) return;
            ProviderAdapter adapter = endpoint.getProvider() == null ? null : adapters.get(endpoint.getProvider());
            if (adapter == null || endpoint.getProtocol() == null || !adapter.protocols().contains(endpoint.getProtocol())) return;
            try {
                properties.resolveEndpoint(reference, adapter.provider(), endpoint.getProtocol(), null);
                result.add(reference);
            } catch (IllegalArgumentException ignored) { /* 无效端点不声明为可用能力。 */ }
        });
        return Set.copyOf(result);
    }
    public ProviderAdapter.PreparedGeneration prepare(PlatformClient.Claim claim) throws Exception {
        ProviderRoute route = ProviderRoute.parse(json, claim.route());
        ProviderAdapter adapter = adapters.get(route.provider());
        if (adapter == null) throw new IllegalArgumentException("供应商未注册");
        if (!adapter.schemaVersions().contains(route.schemaVersion())) throw new IllegalArgumentException("适配器不支持路由版本");
        String protocol = route.protocol() == null ? adapter.defaultProtocol() : route.protocol();
        if (!adapter.protocols().contains(protocol)) throw new IllegalArgumentException("供应商协议不支持");
        return adapter.prepare(claim, new ProviderRoute(route.provider(), protocol, route.endpointRef(),
            route.model(), route.credentialRef(), route.snapshot()));
    }
}