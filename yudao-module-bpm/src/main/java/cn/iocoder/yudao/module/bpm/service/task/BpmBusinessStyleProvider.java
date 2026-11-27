package cn.iocoder.yudao.module.bpm.service.task;

import java.util.Set;

/** 由业务模块提供当前租户、当前流程关联的独立款号，不读取客户端表单变量。 */
public interface BpmBusinessStyleProvider {
    Set<String> styleNumbers(String processInstanceId);
}