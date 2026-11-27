package cn.iocoder.yudao.module.system.api.dingtalk.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** 单个本地员工的工作通知，不接收钉钉用户编号或群发参数。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DingtalkMessageSendReqDTO {
    private Long userId;
    private String title;
    private String content;
    private String url;
    private String businessKey;
    private OaCard oaCard;

    /** 保留旧调用方的五参数构造方式。 */
    public DingtalkMessageSendReqDTO(Long userId, String title, String content, String url, String businessKey) {
        this(userId, title, content, url, businessKey, null);
    }

    /** 仅包含不可变值；不得从正文或业务编号推断审批状态。 */
    public record OaCard(OaStatus status, String processName, String taskName, String submitter, String reason,
                         Instant dueTime, String returner, Long returnCount,
                         String transferActor, String transferTarget, String transferReason) {
        public OaCard(OaStatus status, String processName, String taskName, String submitter, String reason,
                      Instant dueTime, String returner, Long returnCount) {
            this(status, processName, taskName, submitter, reason, dueTime, returner, returnCount, null, null, null);
        }

        public boolean transferred() { return transferActor != null; }

        public String transferSummary() {
            return transferred() ? plainText(transferActor, 48) + " → " + plainText(transferTarget, 48)
                    + "；说明：" + plainText(transferReason, 96) : "";
        }

        public String transferText() {
            return transferred() ? "转办：" + transferSummary() : "";
        }

        public String statusText() {
            return status == OaStatus.PENDING && transferred() ? "转办待处理" : status.getText();
        }
        private static final DateTimeFormatter DUE_TIME_FORMATTER = DateTimeFormatter
                .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));

        /** 兼容既有五参数调用方。 */
        public OaCard(OaStatus status, String processName, String taskName, String submitter, String reason) {
            this(status, processName, taskName, submitter, reason, null);
        }

        /** 兼容既有包含到期时间的调用方。 */
        public OaCard(OaStatus status, String processName, String taskName, String submitter, String reason,
                      Instant dueTime) {
            this(status, processName, taskName, submitter, reason, dueTime, null);
        }

        /** 兼容旧退回通知构造；未知次数不默认成第一次。 */
        public OaCard(OaStatus status, String processName, String taskName, String submitter, String reason,
                      Instant dueTime, String returner) {
            this(status, processName, taskName, submitter, reason, dueTime, returner, null);
        }

        public String returnCountText() {
            return returnCount == null || returnCount <= 0 ? "累计退回次数：未记录"
                : "累计退回 " + returnCount + " 次";
        }

        public String returnedTitle() {
            String name = taskName == null || taskName.isBlank() ? processName : taskName;
            return "🟠【" + (returnCount == null || returnCount <= 0 ? "退回" : "第" + returnCount + "次退回")
                + "·待修改】" + plainText(name, 128);
        }

        /** 到期时间统一按北京时间显示，不依赖服务器默认时区。 */
        public String dueTimeText() {
            return dueTime == null ? "未设置" : DUE_TIME_FORMATTER.format(dueTime);
        }

        /** 到期时间及剩余/超时倒计时高亮文案（统一按北京时间展示）。 */
        public String dueTimeHighlightText(Instant now) {
            if (dueTime == null) {
                return "未设置";
            }
            String formatted = dueTimeText();
            if (now == null) {
                return formatted;
            }
            if (dueTime.isAfter(now)) {
                Duration remaining = Duration.between(now, dueTime);
                long days = remaining.toDays();
                if (days >= 1) {
                    return formatted + " 仅剩" + days + "天";
                }
                long hours = remaining.toHours();
                if (hours >= 1) {
                    return formatted + " 仅剩" + hours + "小时";
                }
                long minutes = Math.max(1L, (remaining.getSeconds() + 59) / 60);
                return formatted + " 仅剩" + minutes + "分钟";
            }
            Duration overdue = Duration.between(dueTime, now);
            long days = overdue.toDays();
            if (days >= 1) {
                return formatted + " 已超时" + days + "天";
            }
            long hours = overdue.toHours();
            if (hours >= 1) {
                return formatted + " 已超时" + hours + "小时";
            }
            long minutes = Math.max(1L, (overdue.getSeconds() + 59) / 60);
            return formatted + " 已超时" + minutes + "分钟";
        }
    }

    /** 富文本只提取可见文字，去除脚本、控制符、双向覆盖；按码点限制 UTF-8 字节。 */
    public static String plainText(String value, int maxBytes) {
        if (value == null) return "";
        var document = org.jsoup.Jsoup.parse(value);
        document.select("script,style,iframe,object,embed,template").remove();
        StringBuilder clean = new StringBuilder();
        document.text().codePoints().filter(c -> !Character.isISOControl(c)
                && Character.getType(c) != Character.FORMAT).forEach(clean::appendCodePoint);
        String text = clean.toString();
        if (text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= maxBytes) return text;
        int end = 0, bytes = 0;
        while (end < text.length()) {
            int point = text.codePointAt(end);
            int size = new String(Character.toChars(point)).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes + size > maxBytes - 3) break;
            bytes += size;
            end += Character.charCount(point);
        }
        return text.substring(0, end) + "…";
    }

    public enum OaStatus {
        PENDING("待处理", "1677FF", "请及时处理待办任务。", "🔵"),
        TIMEOUT("已超时", "FAAD14", "任务已超时，请尽快处理。", "🟡"),
        RETURNED("退回待修改", "FA8C16", "任务已退回，请根据退回原因修改后重新提交。", "🟠"),
        APPROVED("已通过", "52C41A", "流程已审批通过，可查看审批详情。", "🟢"),
        REJECTED("已拒绝", "F5222D", "请查看拒绝原因及审批详情。", "🔴");

        private final String text;
        private final String color;
        private final String hint;
        private final String marker;

        OaStatus(String text, String color, String hint, String marker) {
            this.text = text;
            this.color = color;
            this.hint = hint;
            this.marker = marker;
        }

        public String getText() { return text; }
        public String getMarker() { return marker; }
        public String getDisplayText() { return marker + " " + text; }
        public String getColor() { return color; }
        public String getHint() { return hint; }
    }
}
