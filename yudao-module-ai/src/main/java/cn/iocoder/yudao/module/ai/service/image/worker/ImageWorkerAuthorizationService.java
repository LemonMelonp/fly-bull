package cn.iocoder.yudao.module.ai.service.image.worker;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.mysql.image.ImageWorkerAuthorizationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 机器凭证不出管理服务；授权始终是精确元组，不能拆分成两个集合。 */
@Service
@RequiredArgsConstructor
public class ImageWorkerAuthorizationService {
    private final ImageWorkerAuthorizationMapper mapper;
    private final SecurityFrameworkService security;
    private final ImageWorkerAuthorizationReader reader;
    public record Credential(String workerId, boolean enabled, String tokenHash) {
        @Override public String toString() { return "机器凭证[已隐藏]"; }
    }
    public record Grant(Long tenantId, Long modelId) { }
    public record IdentityView(String workerId, boolean enabled, boolean hasCredential) { }
    public record Authorization(String workerId, boolean enabled, boolean hasCredential, List<Grant> grants) { }
    public record Save(String workerId, Boolean enabled, List<Grant> grants, String token) {
        @Override public String toString() { return "机器授权保存[凭证已隐藏]"; }
    }
    public record TenantOption(Long id, String name) { }
    public record ModelOption(Long id, String name, String model, String platform) { }
    public record Options(List<TenantOption> tenants, List<ModelOption> models) { }

    public Credential credential(String worker) { return reader.credential(worker); }
    public boolean authorized(String worker, Long tenant, Long model) {
        return reader.authorized(worker, tenant, model);
    }
    public List<Authorization> registry() {
        return reader.registry();
    }
    private void manage() {
        Long tenant = TenantContextHolder.getTenantId();
        if (tenant == null || !security.hasPermission("ai:image-worker:manage") || mapper.systemTenant(tenant) != 1)
            throw new AccessDeniedException("仅系统租户可管理 Worker 授权");
    }
    public List<Authorization> list() { manage(); return registry(); }
    public Options options() { manage(); return new Options(mapper.tenants(), mapper.models()); }

    @Transactional(rollbackFor = Exception.class)
    public boolean save(Save request) {
        manage();
        if (request == null || request.workerId() == null || !request.workerId().matches("[A-Za-z0-9_.-]{1,128}")
                || request.enabled() == null || request.grants() == null || request.grants().size() > 1000)
            throw new IllegalArgumentException("机器授权参数无效");
        Credential existing = reader.credential(request.workerId());
        String token = request.token();
        if (token == null && existing == null || token != null && (token.length() < 32 || token.length() > 512))
            throw new IllegalArgumentException("新建必须提供32至512字符机器令牌；编辑省略则保留");
        Set<Grant> unique = new HashSet<>(request.grants());
        if (unique.size() != request.grants().size() || unique.stream().anyMatch(g -> g == null
                || g.tenantId() == null || g.modelId() == null || g.tenantId() < 1 || g.modelId() < 1))
            throw new IllegalArgumentException("授权元组无效或重复");
        Set<Long> tenants = new HashSet<>(); mapper.tenants().forEach(t -> tenants.add(t.id()));
        Set<Long> models = new HashSet<>(); mapper.models().forEach(m -> models.add(m.id()));
        if (unique.stream().anyMatch(g -> !tenants.contains(g.tenantId()) || !models.contains(g.modelId())))
            throw new IllegalArgumentException("授权租户或绘图模型不可用");
        if (token == null) mapper.setEnabled(request.workerId(), request.enabled());
        else mapper.save(request.workerId(), request.enabled(), DigestUtil.sha256Hex(token));
        mapper.deleteGrants(request.workerId());
        request.grants().forEach(g -> mapper.insertGrant(request.workerId(), g.tenantId(), g.modelId()));
        return true;
    }
}