package cn.iocoder.yudao.module.ai.service.image.worker;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.time.Clock;
import java.time.Instant;

@Component
public class ImageWorkerGate {
    private static final Set<String> DATABASE_PROVIDERS = Set.of("gemini", "grok", "runninghub", "doubao");
    private static final Set<String> DATABASE_PROTOCOLS = Set.of("gemini", "xai", "runninghub", "ark");

    private final ImageWorkerProperties properties;
    private final Clock clock;
    private final ImageWorkerConnections connections;
    private ImageWorkerAuthorizationService authorization;
    private final Map<String, Ready> ready = new ConcurrentHashMap<>();
    private record Ready(long time, Set<String> references, Metadata metadata) { }

    public ImageWorkerGate(ImageWorkerProperties properties, ImageWorkerConnections connections) {
        this(properties, Clock.systemUTC(), connections);
    }

    @Autowired
    public ImageWorkerGate(ImageWorkerProperties properties, ImageWorkerConnections connections,
                           ImageWorkerAuthorizationService authorization) {
        this(properties, Clock.systemUTC(), connections);
        this.authorization = authorization;
    }

    public ImageWorkerGate(ImageWorkerProperties properties) { this(properties, Clock.systemUTC(), null); }

    public ImageWorkerGate(ImageWorkerProperties properties, Clock clock) {
        this(properties, clock, null);
    }

    public ImageWorkerGate(ImageWorkerProperties properties, Clock clock, ImageWorkerConnections connections) {
        this.properties = properties;
        this.clock = clock;
        this.connections = connections;
    }

    /** 可选、自报、非授权数据；集合为空表示未声明，不猜测扩展协议能力。 */
    public record Metadata(String version, String instanceId, Integer capacity, Integer executingCount,
                           Set<String> providers, Set<String> protocols, Set<Integer> schemaVersions,
                           Set<String> endpointRefs, String errorCode) { }

    /** 显式白名单 DTO，禁止直接序列化身份配置、数据库实体或异常对象。 */
    public record Monitor(String workerId, String status, Instant lastSeen, long onlineTimeoutSeconds,
                          String registryScope, boolean enabled, String channel, Long tenantId,
                          boolean tenantAuthorized, Set<Long> authorizedModelIds, Set<String> credentialRefs,
                          Metadata metadata, String executionCountSource, String errorMessage) { }

    private static final Map<String, String> ERRORS = Map.of(
            "NONE", "", "BEFORE_CALL", "调用前失败", "CALL_RESULT_UNCERTAIN", "调用结果不确定，需人工核查",
            "LEASE_EXPIRED_CALLING", "调用期间租约过期，需人工核查", "OTHER", "存在异常，原始信息已隐藏");

    private static boolean identifier(String value) {
        return value != null && value.matches("[A-Za-z0-9_.-]{1,128}");
    }

    private static Set<String> identifiers(Set<String> values) {
        if (values == null) return Set.of();
        if (values.size() > 100 || values.stream().anyMatch(value -> !identifier(value)))
            throw new IllegalArgumentException("观测能力集合无效");
        return Set.copyOf(values);
    }

    private static Metadata sanitize(Metadata value) {
        if (value == null) return null;
        if ((value.version() != null && !identifier(value.version()))
                || (value.instanceId() != null && !identifier(value.instanceId()))
                || (value.capacity() != null && (value.capacity() < 0 || value.capacity() > 100000))
                || (value.executingCount() != null && (value.executingCount() < 0 || value.executingCount() > 100000)))
            throw new IllegalArgumentException("观测元数据无效");
        Set<Integer> schemas = value.schemaVersions() == null ? Set.of() : value.schemaVersions();
        if (schemas.size() > 100 || schemas.stream().anyMatch(v -> v == null || v < 1 || v > 1000))
            throw new IllegalArgumentException("协议版本集合无效");
        String error = value.errorCode() == null ? "NONE" : ERRORS.containsKey(value.errorCode()) ? value.errorCode() : "OTHER";
        return new Metadata(value.version(), value.instanceId(), value.capacity(), value.executingCount(),
                identifiers(value.providers()), identifiers(value.protocols()), Set.copyOf(schemas),
                identifiers(value.endpointRefs()), error);
    }

    public ImageWorkerProperties.Identity authenticate(String id, String token) {
        ImageWorkerProperties.Identity identity = identity(id);
        String expected = identity == null ? null : identity.getTokenSha256();
        if (!properties.isEnabled() || token == null || token.length() < 32 || token.length() > 512
                || expected == null || !expected.matches("[a-fA-F0-9]{64}")
                || !MessageDigest.isEqual(expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                    DigestUtil.sha256Hex(token).getBytes(StandardCharsets.US_ASCII))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "机器身份无效");
        }
        return identity;
    }

    public boolean databaseAuthorization() {
        if (!Set.of("CONFIG", "DATABASE").contains(properties.getAuthorizationSource()))
            throw new IllegalStateException("Worker 授权源无效");
        return "DATABASE".equals(properties.getAuthorizationSource());
    }

    private ImageWorkerProperties.Identity identity(String id) {
        if (!databaseAuthorization()) return id == null ? null : properties.getIdentities().get(id);
        var credential = authorization.credential(id);
        if (credential == null || !credential.enabled()) return null;
        var result = new ImageWorkerProperties.Identity();
        result.setTokenSha256(credential.tokenHash());
        return result;
    }

    public void ready(String id, Set<String> references) {
        ready(id, references, null);
    }

    public void ready(String id, Set<String> references, Metadata metadata) {
        if (databaseMode() && references == null) references = Set.of();
        if (!properties.isEnabled() || identity(id) == null
            || references == null || references.size() > 100
            || references.stream().anyMatch(ref -> ref == null || !ref.matches("[A-Za-z0-9_-]{1,128}")))
            throw new IllegalArgumentException("能力集合或身份无效");
        Metadata safe = sanitize(metadata);
        // 全量替换，旧进程复用身份时不能继承新进程声明的扩展路由能力。
        ready.put(id, new Ready(clock.millis(), Set.copyOf(references), safe));
    }

    public boolean databaseMode() {
        if (!Set.of("CONFIG", "DATABASE").contains(properties.getConfigurationSource()))
            throw new IllegalStateException("Worker 配置源无效");
        return "DATABASE".equals(properties.getConfigurationSource());
    }

    public boolean authorized(String id, Long tenant, Long model) {
        if (!properties.isEnabled() || !"WORKER".equals(properties.getChannel())) return false;
        return granted(id, tenant, model);
    }

    /** 共用精确授权检查；旧配置模式仍保留原有集合语义。 */
    public boolean granted(String id, Long tenant, Long model) {
        if (!properties.isEnabled()) return false;
        if (databaseAuthorization()) return authorization.authorized(id, tenant, model);
        ImageWorkerProperties.Identity identity = properties.getIdentities().get(id);
        return identity != null
                && properties.getTenants().contains(tenant) && identity.getTenants().contains(tenant)
                && identity.getModels().contains(model);
    }

    public boolean supportsDatabase(String id, Long tenant, Long model) {
        Ready entry = ready.get(id);
        Metadata metadata = entry == null ? null : entry.metadata();
        if (!authorized(id, tenant, model) || entry == null || clock.millis() - entry.time() >= 60000
                || metadata == null || !metadata.schemaVersions().contains(2)) {
            return false;
        }
        if (connections != null) {
            try {
                ImageWorkerConnections.Snapshot snapshot = connections.snapshot(model);
                return metadata.providers().contains(snapshot.provider())
                        && metadata.protocols().contains(snapshot.protocol());
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return metadata.providers().stream().anyMatch(DATABASE_PROVIDERS::contains)
                && metadata.protocols().stream().anyMatch(DATABASE_PROTOCOLS::contains);
    }

    public boolean supportsSnapshot(String id, Long tenant, Long model, String json) {
        if (databaseMode()) {
            if (!supportsDatabase(id, tenant, model)) return false;
            try {
                ImageWorkerConnections.Snapshot snapshot = JsonUtils.parseObject(json, ImageWorkerConnections.Snapshot.class);
                connections.validate(snapshot, model);
                Ready entry = ready.get(id);
                Metadata metadata = entry == null ? null : entry.metadata();
                return metadata != null && metadata.providers().contains(snapshot.provider())
                        && metadata.protocols().contains(snapshot.protocol());
            } catch (RuntimeException ignored) { return false; }
        }
        ImageWorkerProperties.Route route = JsonUtils.parseObject(json, ImageWorkerProperties.Route.class);
        return route != null && (route.getSchemaVersion() == null || route.getSchemaVersion() == 1)
                && supports(id, tenant, model, route);
    }

    /** 查询只返回身份允许的元数据；没有按客户端传入 keyId 任意读取连接的入口。 */
    public List<ImageWorkerConnections.Snapshot> queryConnections(String id, Long tenant, Set<Long> modelIds) {
        if (!databaseMode() || tenant == null || modelIds == null || modelIds.isEmpty() || modelIds.size() > 100
                || modelIds.stream().anyMatch(model -> !authorized(id, tenant, model)))
            throw new IllegalArgumentException("连接查询未授权或参数无效");
        List<ImageWorkerConnections.Snapshot> result = new ArrayList<>();
        for (Long model : new TreeSet<>(modelIds)) {
            try { result.add(connections.snapshot(model)); }
            catch (IllegalArgumentException ignored) { /* 禁用或无效连接不对机器公布。 */ }
        }
        return List.copyOf(result);
    }

    public ImageWorkerConnections.Resolved resolveConnection(String id, Long tenant, Long model,
                                                             ImageWorkerConnections.Snapshot snapshot) {
        if (!databaseMode() || !authorized(id, tenant, model)) throw new IllegalArgumentException("连接解析未授权");
        return connections.resolve(snapshot, model);
    }

    public boolean supports(String id, Long tenant, Long model, String reference) {
        Ready entry = ready.get(id);
        return granted(id, tenant, model) && entry != null
            && clock.millis() - entry.time() < 60000 && entry.references().contains(reference);
    }

        public boolean supports(String id, Long tenant, Long model, ImageWorkerProperties.Route route) {
        if (!validRoute(route) || !supports(id, tenant, model, route.getCredentialRef())) return false;
        Metadata metadata = ready.get(id).metadata();
        String provider = route.getProvider() == null ? "gemini" : route.getProvider();
        String protocol = route.getProtocol() == null ? "gemini" : route.getProtocol();
        int schema = route.getSchemaVersion() == null ? 1 : route.getSchemaVersion();
        return (metadata == null || metadata.providers().isEmpty() ? "gemini".equals(provider) : metadata.providers().contains(provider))
            && (metadata == null || metadata.protocols().isEmpty() ? "gemini".equals(protocol) : metadata.protocols().contains(protocol))
            && (metadata == null || metadata.schemaVersions().isEmpty() ? schema == 1 : metadata.schemaVersions().contains(schema))
            && (route.getEndpointRef() == null || metadata != null && metadata.endpointRefs().contains(route.getEndpointRef()));
        }

        private static boolean validRoute(ImageWorkerProperties.Route route) {
        return route != null && route.getModel() != null && !route.getModel().isBlank()
            && route.getCredentialRef() != null && route.getCredentialRef().matches("[A-Za-z0-9_-]{1,128}")
            && (route.getProvider() == null || identifier(route.getProvider()))
            && (route.getProtocol() == null || identifier(route.getProtocol()))
            && (route.getSchemaVersion() == null || route.getSchemaVersion() >= 1 && route.getSchemaVersion() <= 1000)
            && (route.getEndpointRef() == null || identifier(route.getEndpointRef()));
        }

        /** 仅当前节点、当前租户可见；重启清空，离线身份来自配置，不伪装成集群注册中心。 */
        public List<Monitor> monitors(Long tenant) {
        if (databaseAuthorization()) {
            return authorization.registry().stream().filter(w -> tenant != null && w.grants().stream()
                .anyMatch(g -> Objects.equals(g.tenantId(), tenant) && authorization.authorized(w.workerId(), tenant, g.modelId())))
                .map(w -> {
                    Ready state = ready.get(w.workerId());
                    Metadata metadata = state == null ? null : state.metadata();
                    Set<Long> models = new TreeSet<>();
                    w.grants().stream().filter(g -> Objects.equals(g.tenantId(), tenant)
                        && granted(w.workerId(), tenant, g.modelId())).forEach(g -> models.add(g.modelId()));
                    return new Monitor(w.workerId(), state != null && clock.millis() - state.time() < 60000 ? "ONLINE" : "OFFLINE",
                        state == null ? null : Instant.ofEpochMilli(state.time()), 60, "SINGLE_NODE_MEMORY",
                        properties.isEnabled() && w.enabled(), properties.getChannel(), tenant, !models.isEmpty(), Set.copyOf(models),
                        state == null ? Set.of() : state.references(), metadata, "WORKER_REPORTED",
                        metadata == null ? null : ERRORS.get(metadata.errorCode()));
                }).toList();
        }
        return properties.getIdentities().entrySet().stream()
            .filter(entry -> tenant != null && entry.getValue().getTenants().contains(tenant))
            .sorted(Map.Entry.comparingByKey()).map(entry -> {
                Ready state = ready.get(entry.getKey());
                Metadata metadata = state == null ? null : state.metadata();
                return new Monitor(entry.getKey(), state != null && clock.millis() - state.time() < 60000 ? "ONLINE" : "OFFLINE",
                    state == null ? null : Instant.ofEpochMilli(state.time()), 60, "SINGLE_NODE_MEMORY",
                    properties.isEnabled(), properties.getChannel(), tenant, properties.getTenants().contains(tenant),
                    Set.copyOf(entry.getValue().getModels()), state == null ? Set.of() : state.references(), metadata,
                    "WORKER_REPORTED", metadata == null ? null : ERRORS.get(metadata.errorCode()));
            }).toList();
        }

        public Monitor monitor(Long tenant, String workerId) {
        return monitors(tenant).stream().filter(value -> value.workerId().equals(workerId)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Worker 不存在或不可见"));
        }

    /** 在预占前校验；旧无键提交在 LEGACY 配置下完全保持兼容。 */
    public String route(Long model, String key) {
        if ("LEGACY".equals(properties.getChannel())) return null;
        if (!"WORKER".equals(properties.getChannel()) || !properties.isEnabled())
            throw new IllegalStateException("Worker 通道未启用或配置无效");
        Long tenant = TenantContextHolder.getRequiredTenantId();
        if (databaseMode()) {
            if (key == null || ready.keySet().stream().noneMatch(id -> supportsDatabase(id, tenant, model)))
                throw new IllegalStateException("Worker 数据库连接未就绪、未授权或缺少 requestKey");
            return JsonUtils.toJsonString(connections.snapshot(model));
        }
        ImageWorkerProperties.Route route = properties.getRoutes().get(model);
        if (key == null || !validRoute(route)
            || ready.keySet().stream().noneMatch(id -> supports(id, tenant, model, route))) {
            throw new IllegalStateException("Worker 路由未就绪、租户未授权或缺少 requestKey");
        }
        return JsonUtils.toJsonString(route);
    }
}
