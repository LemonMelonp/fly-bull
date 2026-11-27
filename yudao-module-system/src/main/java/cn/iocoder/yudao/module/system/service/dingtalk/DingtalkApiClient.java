package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.system.dal.dataobject.social.SocialClientDO;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** 不记录请求地址、请求正文、令牌、凭据或远端错误正文。 */
@Component
@RequiredArgsConstructor
public class DingtalkApiClient {
    private static final String BASE = "https://oapi.dingtalk.com";
    private static final Logger log = LoggerFactory.getLogger(DingtalkApiClient.class);
    private final DingtalkProperties properties;

    public Session open(SocialClientDO client, String corpId) {
        JSONObject response = request(HttpRequest.get(BASE + "/gettoken?appkey=" + encode(client.getClientId())
                + "&appsecret=" + encode(client.getClientSecret())), "获取应用令牌");
        String token = response.getStr("access_token");
        if (StrUtil.isBlank(token)) {
            throw new ApiFailure(ApiFailure.Code.TOKEN_MISSING, null);
        }
        Session session = new Session(token, corpId);
        session.checkCorp(response);
        return session;
    }

    public final class Session {
        private final String token;
        private final String corpId;
        private boolean remotelyVerified;

        private Session(String token, String corpId) {
            this.token = token;
            this.corpId = corpId;
        }

        public JSONObject call(String path, JSONObject body) {
            JSONObject response = request(HttpRequest.post(BASE + path + "?access_token=" + encode(token))
                        .header("Content-Type", "application/json").body(body.toString()), path);
            checkCorp(response);
                    // 子部门接口的 result 是数组，不能强制转换成 JSONObject。
                    if (response.get("result") instanceof JSONObject result) {
                checkCorp(result);
            }
            return response;
        }

        private void checkCorp(JSONObject data) {
            String actual = data.getStr("corp_id", data.getStr("corpid"));
            if (StrUtil.isNotBlank(actual)) {
                if (!corpId.equals(actual)) {
                    throw new CorpMismatchFailure();
                }
                remotelyVerified = true;
            }
        }

        public String verification() {
            return remotelyVerified ? "钉钉返回企业编号与服务端配置、请求一致"
                    : "仅校验服务端配置与请求企业编号一致；旧版接口未返回企业编号，未完成远端企业身份验证";
        }

        /** 单次请求，不重试、不降级；超时可能已经投放，禁止盲目补发。 */
        public void createAndDeliverCard(JSONObject body) {
            try (HttpResponse response = HttpRequest.post("https://api.dingtalk.com/v1.0/card/instances/createAndDeliver")
                    .header("x-acs-dingtalk-access-token", token).header("Content-Type", "application/json")
                    .body(body.toString()).setFollowRedirects(false)
                    .setConnectionTimeout(properties.getConnectTimeoutMillis())
                    .setReadTimeout(properties.getReadTimeoutMillis()).execute()) {
                if (!response.isOk()) {
                    // 仅记录白名单字符的错误码，不记录响应正文或凭据。
                    log.warn("[DINGTALK_CARD] status={} code={}", response.getStatus(), remoteCode(response.body()));
                    throw new ApiFailure(ApiFailure.Code.HTTP_STATUS, response.getStatus());
                }
                JSONObject data = JSONUtil.parseObj(response.body());
                checkCorp(data);
                validateCardResponse(data, body.getStr("outTrackId"),
                        body.getStr("openSpaceId").substring("dtv1.card//IM_ROBOT.".length()));
            } catch (SafeFailure ex) {
                throw ex;
            } catch (Exception ignored) {
                throw new ApiFailure(ApiFailure.Code.CONNECTION_OR_RESPONSE, null);
            }
        }

        public JSONObject department(long id) {
            JSONObject result = call("/topapi/v2/department/get", JSONUtil.createObj().set("dept_id", id))
                    .getJSONObject("result");
            if (result == null || !Long.valueOf(id).equals(result.getLong("dept_id"))) {
                throw new SafeFailure("钉钉部门身份校验失败");
            }
            return result;
        }

        public JSONObject user(String id) {
            JSONObject result = call("/topapi/v2/user/get", JSONUtil.createObj().set("userid", id))
                    .getJSONObject("result");
            if (result == null || !id.equals(result.getStr("userid"))) {
                throw new SafeFailure("钉钉用户身份校验失败");
            }
            return result;
        }
    }

    private JSONObject request(HttpRequest request, String stage) {
        try (HttpResponse response = request.setConnectionTimeout(properties.getConnectTimeoutMillis())
                .setReadTimeout(properties.getReadTimeoutMillis()).execute()) {
            if (!response.isOk()) {
                throw new ApiFailure(ApiFailure.Code.HTTP_STATUS, response.getStatus());
            }
            JSONObject data = JSONUtil.parseObj(response.body());
            validateResponse(data, stage);
            return data;
        } catch (SafeFailure ex) {
            throw ex;
        } catch (Exception ex) {
            // 不保留原异常 cause，防止全局异常处理输出带凭据的 URL。
            throw new ApiFailure(ApiFailure.Code.CONNECTION_OR_RESPONSE, null);
        }
    }

    /** 仅输出数值错误码和本地固定提示，不输出远端 errmsg 或完整响应。 */
    static void validateResponse(JSONObject data, String stage) {
        Integer code = data.getInt("errcode");
        if (!Integer.valueOf(0).equals(code)) {
                throw new ApiFailure(code == null ? ApiFailure.Code.ERRCODE_MISSING : ApiFailure.Code.REMOTE_ERROR, code);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 只接受白名单字符的错误码，避免把响应正文写入日志。 */
    private static String remoteCode(String body) {
        try {
            JSONObject data = JSONUtil.parseObj(body);
            Object code = data.get("code");
            if (code == null) code = data.get("errorCode");
            String text = code == null ? "" : code.toString();
            return text.matches("[A-Za-z0-9._-]{1,64}") ? text : "UNKNOWN";
        } catch (Exception ignored) {
            return "UNKNOWN";
        }
    }

    static void validateCardResponse(JSONObject data, String trackId, String userId) {
        try {
            JSONObject result = data.getJSONObject("result");
            if (!Boolean.TRUE.equals(data.get("success")) || result == null
                    || !trackId.equals(result.get("outTrackId"))) {
                throw new IllegalArgumentException();
            }
            var deliveries = result.getJSONArray("deliverResults");
            if (deliveries == null || deliveries.size() != 1) throw new IllegalArgumentException();
            JSONObject delivery = deliveries.getJSONObject(0);
            if (!Boolean.TRUE.equals(delivery.get("success")) || !"IM_ROBOT".equals(delivery.get("spaceType"))
                    || !userId.equals(delivery.get("spaceId"))) throw new IllegalArgumentException();
        } catch (Exception ignored) {
            throw new ApiFailure(ApiFailure.Code.CARD_RESULT_INVALID, null);
        }
    }

    /** 企业身份冲突必须中止整个操作，不降级为单条失败。 */
    public static final class CorpMismatchFailure extends SafeFailure {
        public CorpMismatchFailure() {
            super("钉钉返回的企业编号不匹配，已停止同步");
        }
    }

    /** 只有该封闭类型提供可持久化提示，禁止接受任意文本或远端 errmsg。 */
    public static final class ApiFailure extends SafeFailure {
        public enum Code { HTTP_STATUS, REMOTE_ERROR, ERRCODE_MISSING, TOKEN_MISSING, CONNECTION_OR_RESPONSE, CARD_RESULT_INVALID }

        private final String safePublicMessage;

        public ApiFailure(Code code, Integer number) {
            super(safeMessage(code, number));
            this.safePublicMessage = safeMessage(code, number);
        }

        public String getSafePublicMessage() {
            return safePublicMessage;
        }

        private static String safeMessage(Code code, Integer number) {
            return switch (code) {
                case HTTP_STATUS -> "钉钉接口请求失败，HTTP状态码=" + number;
                case REMOTE_ERROR -> "钉钉接口拒绝请求，errcode=" + number;
                case ERRCODE_MISSING -> "钉钉响应缺少数值 errcode";
                case TOKEN_MISSING -> "钉钉响应缺少应用令牌";
                case CONNECTION_OR_RESPONSE -> "钉钉接口连接或响应解析失败";
                case CARD_RESULT_INVALID -> "互动卡片投放结果未确认，请核查原实例，勿直接补发";
            };
        }
    }

    public static class SafeFailure extends RuntimeException {
        public SafeFailure(String message) {
            super(message);
        }
    }
}