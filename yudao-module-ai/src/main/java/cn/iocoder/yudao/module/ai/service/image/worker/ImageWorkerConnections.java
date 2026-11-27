package cn.iocoder.yudao.module.ai.service.image.worker;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai.dal.dataobject.model.*;
import cn.iocoder.yudao.module.ai.dal.mysql.model.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.*;

/** 复用已有页面和模型绑定；任何异常均不带数据库实体、地址或密钥。 */
@Component
@RequiredArgsConstructor
public class ImageWorkerConnections {
    private static final Set<String> SUPPORTED_PLATFORMS = Set.of("Gemini", "Grok", "RunningHub", "DouBao");
    /** 允许受控明文 HTTP 的已知第三方中转域名（如 aiec 中的 ZCH 渠道），其余一律强制 HTTPS。 */
    private static final Set<String> ALLOWED_HTTP_PROVIDER_HOSTS = Set.of("www.zchmy.top", "zchmy.top");

    private final AiChatMapper models;
    private final AiApiKeyMapper keys;

    public record Snapshot(int schemaVersion, Long modelId, String model, String provider, String protocol,
                           Long apiKeyId, String baseUrl, String modelRevision, String apiKeyRevision,
                           String connectionFingerprint) { }
    public record Resolved(String model, String baseUrl, String apiKey, String provider, String protocol) {
        @Override public String toString() { return "任务连接凭据[已隐藏]"; }
    }

    private record Binding(AiModelDO model, AiApiKeyDO key) { }

    private Binding binding(Long id) {
        // 模型与连接是既有全局表；机器调用不应依赖外部 tenant-id 或部署的 ignore-tables 列表。
        // 仅这两个只读查询忽略租户，任务读写仍由 TenantUtils.execute 恢复到受信租户。
        Boolean previous = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.isIgnore();
        try {
            cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.setIgnore(true);
            return globalBinding(id);
        } finally {
            cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.setIgnore(previous);
        }
    }

    private Binding globalBinding(Long id) {
        AiModelDO model = id == null ? null : models.selectById(id);
        if (model == null || !Integer.valueOf(0).equals(model.getStatus())
            || !Set.of(2, 4).contains(model.getType())
            || !SUPPORTED_PLATFORMS.contains(model.getPlatform())
                || model.getModel() == null || model.getModel().isBlank() || model.getKeyId() == null
                || model.getUpdateTime() == null) throw invalid();
        AiApiKeyDO key = keys.selectById(model.getKeyId());
        if (key == null || !Integer.valueOf(0).equals(key.getStatus()) || !model.getPlatform().equals(key.getPlatform())
                || key.getApiKey() == null || key.getApiKey().isBlank() || key.getUpdateTime() == null) throw invalid();
        try {
            URI uri = URI.create(key.getUrl());
            String host = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            boolean trustedHttp = "http".equalsIgnoreCase(uri.getScheme())
                    && host != null && ALLOWED_HTTP_PROVIDER_HOSTS.contains(host);
            if ((!https && !trustedHttp) || host == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) throw invalid();
        } catch (RuntimeException ignored) { throw invalid(); }
        return new Binding(model, key);
    }

    private Snapshot snapshot(Binding binding) {
        AiModelDO model = binding.model();
        AiApiKeyDO key = binding.key();
        // 摘要只覆盖公开配置绑定，不对 secret 做哈希或返回可离线验证的密钥派生值。
        String fingerprint = DigestUtil.sha256Hex(JsonUtils.toJsonString(List.of(
                model.getId(), model.getModel(), model.getPlatform(), key.getId(), key.getPlatform(), key.getUrl())));
        String provider = providerOf(model.getPlatform());
        String protocol = protocolOf(provider);
        return new Snapshot(2, model.getId(), model.getModel(), provider, protocol, key.getId(), key.getUrl(),
                model.getUpdateTime().toString(), key.getUpdateTime().toString(), fingerprint);
    }

    public static String providerOf(String platform) {
        if (platform == null) throw invalid();
        return switch (platform) {
            case "Gemini" -> "gemini";
            case "Grok" -> "grok";
            case "RunningHub" -> "runninghub";
            case "DouBao" -> "doubao";
            default -> throw invalid();
        };
    }

    public static String protocolOf(String provider) {
        return switch (provider) {
            case "gemini" -> "gemini";
            case "grok" -> "xai";
            case "runninghub" -> "runninghub";
            case "doubao" -> "ark";
            default -> throw invalid();
        };
    }

    public Snapshot snapshot(Long model) { return snapshot(binding(model)); }

    public void validate(Snapshot expected, Long model) {
        if (expected == null || expected.schemaVersion() != 2 || !Objects.equals(model, expected.modelId())
                || !snapshot(model).equals(expected)) throw invalid();
    }

    public Resolved resolve(Snapshot expected, Long model) {
        Binding binding = binding(model);
        if (expected == null || expected.schemaVersion() != 2 || !Objects.equals(model, expected.modelId())
                || !snapshot(binding).equals(expected)) throw invalid();
        return new Resolved(expected.model(), expected.baseUrl(), binding.key().getApiKey(),
            expected.provider(), expected.protocol());
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("模型连接不可用或快照版本已变化");
    }
}
