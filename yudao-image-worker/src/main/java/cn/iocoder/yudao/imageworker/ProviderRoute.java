package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** v1 仅接受本地引用；v2 地址必须由适配器验证本地网络边界。 */
public record ProviderRoute(String provider, String protocol, String endpointRef, String model, String credentialRef,
                            ConnectionSnapshot snapshot) {
    public ProviderRoute(String provider, String protocol, String endpointRef, String model, String credentialRef) {
        this(provider, protocol, endpointRef, model, credentialRef, null);
    }
    public int schemaVersion() { return snapshot == null ? 1 : 2; }
    public static ProviderRoute parse(ObjectMapper json, String value) throws Exception {
        JsonNode node = json.readTree(value);
        if (node == null || !node.isObject()) throw new IllegalArgumentException("供应商路由无效");
        // 缺省为旧版 1；整数版本以外的值和未来版本绝不降级。
        if (node.has("schemaVersion") && (!node.get("schemaVersion").isIntegralNumber()
            || !node.get("schemaVersion").canConvertToInt()
            || !java.util.Set.of(1, 2).contains(node.get("schemaVersion").intValue())))
            throw new IllegalArgumentException("路由版本不支持");
        if (node.path("schemaVersion").intValue() == 2) {
            ConnectionSnapshot snapshot = ConnectionSnapshot.parse(node);
            return new ProviderRoute(snapshot.provider(), snapshot.protocol(), null, snapshot.model(), null, snapshot);
        }
        var fields = node.fieldNames();
        while (fields.hasNext()) {
            if (!java.util.Set.of("schemaVersion", "provider", "protocol", "endpointRef", "model", "credentialRef").contains(fields.next()))
                throw new IllegalArgumentException("路由包含不支持的字段");
        }
        return new ProviderRoute(text(node, "provider", "gemini"), text(node, "protocol", null),
                text(node, "endpointRef", null), text(node, "model", null), text(node, "credentialRef", null));
    }
    private static String text(JsonNode node, String field, String fallback) {
        if (!node.has(field)) return fallback;
        JsonNode value = node.get(field);
        if (!value.isTextual() || !value.asText().matches("[A-Za-z0-9._-]{1,128}"))
            throw new IllegalArgumentException("路由字段无效");
        return value.asText();
    }
}