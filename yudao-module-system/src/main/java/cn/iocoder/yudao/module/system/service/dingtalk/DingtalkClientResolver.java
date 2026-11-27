package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.dal.dataobject.social.SocialClientDO;
import cn.iocoder.yudao.module.system.dal.mysql.social.SocialClientMapper;

/** 公共解析入口；数据库仅提供启用元数据，绝不作为应用凭据的后备来源。 */
public final class DingtalkClientResolver {
    private DingtalkClientResolver() {
    }

    public static Long defaultClient(DingtalkProperties properties, Long requested) {
        Long id = properties.getDefaultClients().get(tenant());
        require(id != null && id > 0, "租户默认钉钉客户端未配置");
        require(requested == null || id.equals(requested), "请求客户端与租户默认配置不匹配");
        return id;
    }

    public static String corp(DingtalkProperties properties, Long id, String requested) {
        String corp = properties.getClientCorpIds().get(tenant() + ":" + id);
        require(corp != null && corp.matches("[A-Za-z0-9_-]{1,128}"), "企业配置不匹配");
        require(requested == null || corp.equals(requested), "企业配置不匹配");
        return corp;
    }

    public static SocialClientDO client(DingtalkProperties properties, SocialClientMapper mapper, Long id) {
        Long tenant = tenant();
        require(id != null && id > 0, "客户端编号无效");
        SocialClientDO metadata = mapper.selectById(id);
        require(metadata != null && tenant.equals(metadata.getTenantId())
                && Integer.valueOf(20).equals(metadata.getSocialType())
                && Integer.valueOf(2).equals(metadata.getUserType())
                && Integer.valueOf(0).equals(metadata.getStatus()), "客户端无效或未启用");
        DingtalkProperties.Client config = properties.getClients().get(tenant + ":" + id);
        require(config != null && config.getAppKey() != null && !config.getAppKey().isBlank()
                && config.getAppSecret() != null && !config.getAppSecret().isBlank(), "客户端凭据未配置");
        // 不修改 Mapper 返回实体，不持久化，不允许此副本进入日志、事件或响应。
        SocialClientDO memory = new SocialClientDO();
        memory.setId(id);
        memory.setTenantId(tenant);
        memory.setClientId(config.getAppKey());
        memory.setClientSecret(config.getAppSecret());
        memory.setAgentId(config.getAgentId());
        return memory;
    }

    private static Long tenant() {
        Long id = TenantContextHolder.getTenantId();
        require(id != null && !TenantContextHolder.isIgnore(), "当前租户无效");
        return id;
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new DingtalkApiClient.SafeFailure(message);
        }
    }
}