package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 内部服务：调用方须先完成业务数据范围授权，并提供真实当前办理任务及已发布表单字段。 */
@Service
public class AiImageWorkflowStatusService {
    public record Scope(String taskId, Long userId, String processInstanceId, Long businessId, Set<String> fields) { }
    @Resource private AiImageGenerationTaskMapper taskMapper;
    @Resource private AiImageMapper imageMapper;

    public Map<String, AiImageWorkflowStatus> summarize(List<Scope> scopes) {
        if (scopes.isEmpty()) return Map.of();
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        Map<String, Scope> scopeMap = scopes.stream().collect(Collectors.toMap(Scope::taskId, Function.identity()));
        Map<String, List<AiImageGenerationTaskDO>> grouped = new HashMap<>();
        var ids = new ArrayList<>(scopeMap.keySet());
        for (int start = 0; start < ids.size(); start += 200) {
            for (var job : taskMapper.selectWorkflowTasks(tenantId, ids.subList(start, Math.min(start + 200, ids.size())))) {
                Scope scope = scopeMap.get(job.getWorkflowTaskId());
                if (!Objects.equals(tenantId, job.getTenantId()) || scope == null || scope.userId() == null
                    || !Objects.equals(scope.userId(), job.getUserId()) && !serverValidated(job)) continue;
                Map<?, ?> context = context(job);
                if (context == null || !Objects.equals(scope.taskId(), context.get("taskId"))
                        || !Objects.equals(scope.processInstanceId(), context.get("processInstanceId"))
                        || !Objects.equals(String.valueOf(scope.businessId()), String.valueOf(context.get("businessId")))
                        || !scope.fields().contains(context.get("field"))) continue;
                grouped.computeIfAbsent(scope.taskId(), key -> new ArrayList<>()).add(job);
            }
        }
        Set<Long> imageIds = grouped.values().stream().flatMap(Collection::stream)
                .map(AiImageGenerationTaskDO::getImageId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, AiImageDO> images = new HashMap<>();
        var imageIdList = new ArrayList<>(imageIds);
        for (int start = 0; start < imageIdList.size(); start += 200) {
            for (var image : imageMapper.selectBatchIds(imageIdList.subList(start, Math.min(start + 200, imageIdList.size()))))
                images.put(image.getId(), image);
        }
        Map<String, AiImageWorkflowStatus> result = new HashMap<>();
        scopes.forEach(scope -> result.put(scope.taskId(), aggregate(grouped.getOrDefault(scope.taskId(), List.of()), images, scope.fields())));
        return result;
    }

    private static Map<?, ?> context(AiImageGenerationTaskDO job) {
        try {
            Object value = JsonUtils.parseObject(job.getRequestSnapshot(), Map.class).get("notificationContext");
            return value instanceof Map<?, ?> map ? map : null;
        } catch (RuntimeException ignored) { return null; }
    }
    private static boolean serverValidated(AiImageGenerationTaskDO job) {
        try {
            return Objects.equals(JsonUtils.parseObject(job.getRequestSnapshot(), Map.class).get("serverWorkflowValidated"), 1);
        } catch (RuntimeException ignored) { return false; }
    }
    private static boolean matches(AiImageGenerationTaskDO job, AiImageDO image) {
        return image != null && Objects.equals(job.getUserId(), image.getUserId());
    }
    private static boolean active(AiImageGenerationTaskDO job, AiImageDO image) {
        return matches(job, image) && Objects.equals(image.getStatus(), 10);
    }
    private static AiImageWorkflowStatus aggregate(List<AiImageGenerationTaskDO> jobs, Map<Long, AiImageDO> images, Set<String> fields) {
        if (jobs.isEmpty()) return AiImageWorkflowStatus.of("NO_RECORDS");
        // 一款可多批次重试；旧失败不污染最新成功。不同组件字段和款式分别汇总。
        Map<List<String>, AiImageGenerationTaskDO> latest = new HashMap<>();
        int active = 0; boolean allWaiting = true;
        for (var job : jobs) {
            var ctx = context(job);
            var key = Arrays.asList(String.valueOf(ctx.get("field")), String.valueOf(ctx.get("styleId")));
            latest.merge(key, job, (a, b) -> a.getId() > b.getId() ? a : b);
            if (active(job, images.get(job.getImageId()))) {
                active++;
                allWaiting &= "WAITING".equals(job.getStatus());
            }
        }
        var result = AiImageWorkflowStatus.of("SUCCESS").setBatchCount(latest.size()).setActiveCount(active);
        boolean unknown = false, incomplete = false;
        for (var job : latest.values()) {
            var image = images.get(job.getImageId());
            int planned = job.getPlannedCount() == null ? 0 : Math.max(0, job.getPlannedCount());
            result.setPlannedCount(result.getPlannedCount() + planned);
            if (!matches(job, image) || image.getStatus() == null || !List.of(10, 20, 30).contains(image.getStatus())) { unknown = true; continue; }
            int count = image.getPicUrls() == null ? 0 : (int) image.getPicUrls().stream()
                    .filter(Objects::nonNull).filter(url -> !url.isBlank()).distinct().count();
            if (count == 0 && image.getPicUrl() != null && !image.getPicUrl().isBlank()) count = 1;
            result.setSuccessCount(result.getSuccessCount() + count);
            incomplete |= count < planned || Objects.equals(image.getStatus(), 30)
                    || image.getErrorMessage() != null && !image.getErrorMessage().isBlank();
        }
        if (active > 0) result.setStatus(allWaiting ? "QUEUED" : "GENERATING");
        else if (unknown) result.setStatus("UNKNOWN");
        else if (result.getSuccessCount() == 0) result.setStatus("FAILED");
        else if (incomplete) result.setStatus("PARTIAL");
        if (active == 0 && !unknown && latest.keySet().stream().map(key -> key.get(0)).distinct().count() < fields.size())
            result.setStatus("INCOMPLETE");
        return result;
    }

    public static AiImageWorkflowStatus combine(Collection<AiImageWorkflowStatus> statuses) {
        if (statuses.isEmpty()) return AiImageWorkflowStatus.of("NOT_APPLICABLE");
        var result = AiImageWorkflowStatus.of("NO_RECORDS");
        boolean unknown = false, missing = false, partial = false, generating = false;
        for (var status : statuses) {
            result.setBatchCount(result.getBatchCount() + status.getBatchCount())
                    .setActiveCount(result.getActiveCount() + status.getActiveCount())
                    .setSuccessCount(result.getSuccessCount() + status.getSuccessCount())
                    .setPlannedCount(result.getPlannedCount() + status.getPlannedCount());
            unknown |= "UNKNOWN".equals(status.getStatus());
            missing |= List.of("NO_RECORDS", "INCOMPLETE").contains(status.getStatus());
            partial |= List.of("PARTIAL", "FAILED").contains(status.getStatus());
            generating |= "GENERATING".equals(status.getStatus());
        }
        if (result.getActiveCount() > 0) result.setStatus(generating ? "GENERATING" : "QUEUED");
        else if (unknown) result.setStatus("UNKNOWN");
        else if (result.getBatchCount() == 0) result.setStatus("NO_RECORDS");
        else if (missing) result.setStatus("INCOMPLETE");
        else if (result.getSuccessCount() == 0) result.setStatus("FAILED");
        else result.setStatus(partial ? "PARTIAL" : "SUCCESS");
        return result;
    }
}
