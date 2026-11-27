package cn.iocoder.yudao.module.bpm.framework.web;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmApprovalDetailRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmProcessInstanceRespVO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.task.BpmTaskRespVO;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import jakarta.annotation.Resource;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import java.util.*;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/** 通用 BPM 的详情、历史、分页不能绕过款式隔离。业务详情显式复用同一个过滤器。 */
@RestControllerAdvice(basePackages = "cn.iocoder.yudao.module.bpm.controller.admin.task")
public class BpmStyleAssignmentResponseAdvice implements ResponseBodyAdvice<Object> {
    @Resource private BpmStyleAssignmentService assignmentService;
    @Override
    public boolean supports(MethodParameter parameter, Class<? extends HttpMessageConverter<?>> converter) { return true; }
    @Override
    public Object beforeBodyWrite(Object body, MethodParameter parameter, MediaType type,
                                  Class<? extends HttpMessageConverter<?>> converter,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        mask(body, getLoginUserId());
        return body;
    }
    public void mask(Object value, Long userId) { mask(value, userId, new HashMap<>()); }
    private Set<String> scope(String id, Long userId, Map<String, Set<String>> cache) {
        if (!cache.containsKey(id)) cache.put(id, assignmentService.viewerStyleIds(id, userId));
        return cache.get(id);
    }
    private void mask(Object value, Long userId, Map<String, Set<String>> cache) {
        if (value instanceof CommonResult<?> result) mask(result.getData(), userId, cache);
        else if (value instanceof PageResult<?> page) mask(page.getList(), userId, cache);
        else if (value instanceof Collection<?> list) list.forEach(item -> mask(item, userId, cache));
        else if (value instanceof BpmApprovalDetailRespVO detail) {
            mask(detail.getProcessInstance(), userId, cache);
            mask(detail.getTodoTask(), userId, cache);
            if (detail.getProcessInstance() != null
                    && scope(detail.getProcessInstance().getId(), userId, cache) != null
                    && detail.getActivityNodes() != null) {
                detail.getActivityNodes().forEach(node -> {
                    if (node.getTasks() != null) node.getTasks().forEach(task -> {
                        if (!Objects.equals(task.getAssignee(), userId)) task.setAttachments(Collections.emptyList());
                    });
                });
            }
        } else if (value instanceof BpmProcessInstanceRespVO instance) {
            instance.setFormVariables(BpmStyleAssignmentService.maskVariables(instance.getFormVariables(), scope(instance.getId(), userId, cache)));
        } else if (value instanceof BpmTaskRespVO task) {
            Set<String> ids = scope(task.getProcessInstanceId(), userId, cache);
            task.setFormVariables(BpmStyleAssignmentService.maskVariables(task.getFormVariables(), ids));
            task.setInputSlotValues(BpmStyleAssignmentService.maskVariables(task.getInputSlotValues(), ids));
            if (ids != null && !Objects.equals(task.getAssignee(), userId)) task.setAttachments(Collections.emptyList());
            mask(task.getChildren(), userId, cache);
        }
    }
}
