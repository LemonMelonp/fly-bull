package cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo;

import lombok.Data;
import lombok.AllArgsConstructor;
import java.util.ArrayList;
import java.util.List;

@Data
public class DingtalkSyncRespVO {
    private int deptSuccessCount;
    private int userSuccessCount;
    /** 仅声明企业身份的实际校验边界，不把配置校验当作远端验证。 */
    private String corpVerification;
    private List<Failure> deptFailures = new ArrayList<>();
    private List<Failure> userFailures = new ArrayList<>();

    @Data
    @AllArgsConstructor
    public static class Failure {
        private String id;
        private String message;
    }
}