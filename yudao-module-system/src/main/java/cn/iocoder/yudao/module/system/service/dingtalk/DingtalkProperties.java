package cn.iocoder.yudao.module.system.service.dingtalk;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.Map;

@Data
@Component
@ConfigurationProperties(prefix = "yudao.dingtalk")
public class DingtalkProperties {
    /** 键为“租户编号:本地客户端编号”，凭据只从此处读取。 */
    @ToString.Exclude
    private Map<String, Client> clients = new HashMap<>();
    /** 手工通知、通讯录同步及映射使用的租户默认本地客户端。 */
    private Map<Long, Long> defaultClients = new HashMap<>();

    @Data
    @ToString(onlyExplicitlyIncluded = true)
    public static class Client {
        private String appKey;
        private String appSecret;
        private String agentId;
    }

    /** 键为“租户编号:社交客户端记录编号”，值为管理员确认的企业 corpId。 */
    private Map<String, String> clientCorpIds = new HashMap<>();
    /** BPM 通知开关：键为租户编号，值为本地社交客户端主键；未配置即关闭。 */
    private Map<Long, Long> bpmClients = new HashMap<>();
    /** 键为本地客户端主键；同时校验租户绑定，默认不启用。 */
    private Map<Long, InteractiveCard> interactiveCards = new HashMap<>();

    @Data
    public static class InteractiveCard {
        private boolean enabled;
        private Long tenantId;
        private String templateId = "81286a27-ada5-4518-b350-f54567124f28.schema";
        /** 按通知状态覆盖模板：键为 OaStatus 名称，值必须已发布；未配置的状态使用 templateId。 */
        private Map<String, String> templateIds = new HashMap<>();
        private String robotCode;
        /** 管理员确认当前应用机器人编码等于 AppKey 后才可省略 robotCode。 */
        private boolean appKeyAsRobotCode;
        /** 仅切换原通知收件人的通道，不产生群发。 */
        private boolean allUsers;
        private java.util.Set<Long> userIds = new java.util.HashSet<>();
    }

    private int connectTimeoutMillis = 5000;
    private int readTimeoutMillis = 15000;
    private int maxDepth = 64;
    private int maxDepartments = 10000;
    private int maxPagesPerDepartment = 10000;
}