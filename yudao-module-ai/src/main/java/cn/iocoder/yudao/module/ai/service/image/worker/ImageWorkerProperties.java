package cn.iocoder.yudao.module.ai.service.image.worker;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.*;

/** 所有白名单缺省为空；机器令牌只配置 SHA-256 摘要。 */
@Data
@Component
@ConfigurationProperties(prefix = "yudao.ai.image-worker")
public class ImageWorkerProperties {
    private boolean enabled;
    private String channel = "LEGACY";
    /** 缺省继续使用旧 routes；仅显式 DATABASE 使用已有模型与连接配置。 */
    private String configurationSource = "CONFIG";
    /** 身份与授权来源，与连接来源相互独立；DATABASE 禁止回退配置。 */
    private String authorizationSource = "CONFIG";
    private int leaseSeconds = 120;
    /** UNKNOWN 子项超过该分钟数自动核查（有资产则结算，无资产则释放）；0 表示关闭。 */
    private int unknownAutoResolveMinutes = 30;
    private long maxAssetBytes = 20 * 1024 * 1024;
    private Set<Long> tenants = new HashSet<>();
    private Map<Long, Route> routes = new HashMap<>();
    private Map<String, Identity> identities = new HashMap<>();
    @Data
    public static class Route {
        private String model;
        private String credentialRef;
        private Integer schemaVersion = 1;
        private String provider = "gemini";
        private String protocol = "gemini";
        private String endpointRef;
    }
    @Data
    public static class Identity {
        @lombok.ToString.Exclude
        private String tokenSha256;
        private Set<Long> tenants = new HashSet<>();
        private Set<Long> models = new HashSet<>();
    }
}