package cn.iocoder.yudao.imageworker;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** 非秘密 v2 快照；保留原对象用于 resolve，不重算指纹或替换 revision。 */
public final class ConnectionSnapshot {
    private final JsonNode value;
    private ConnectionSnapshot(JsonNode value) { this.value = value.deepCopy(); }
    public JsonNode value() { return value.deepCopy(); }
    public String model() { return value.path("model").textValue(); }
    public String provider() { return value.path("provider").textValue(); }
    public String protocol() { return value.path("protocol").textValue(); }
    public String baseUrl() { return value.path("baseUrl").textValue(); }
    static ConnectionSnapshot parse(JsonNode node) {
        Set<String> fields = Set.of("schemaVersion", "modelId", "model", "provider", "protocol", "apiKeyId",
                "baseUrl", "modelRevision", "apiKeyRevision", "connectionFingerprint");
        if (node.size() != fields.size()) throw invalid();
        node.fieldNames().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
        for (String field : Set.of("modelId", "apiKeyId")) {
            JsonNode id = node.path(field);
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) throw invalid();
        }
        for (String field : Set.of("model", "provider", "protocol", "baseUrl", "modelRevision", "apiKeyRevision", "connectionFingerprint")) {
            JsonNode text = node.path(field);
            if (!text.isTextual() || text.textValue().isBlank()) throw invalid();
        }
        if (!node.path("model").textValue().matches("[A-Za-z0-9._-]{1,128}")
                || !node.path("connectionFingerprint").textValue().matches("[a-f0-9]{64}")) throw invalid();
        return new ConnectionSnapshot(node);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("平台连接快照无效"); }
    @Override public String toString() { return "平台连接快照"; }
}