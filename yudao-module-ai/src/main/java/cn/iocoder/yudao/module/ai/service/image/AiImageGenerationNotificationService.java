package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 站内信入库和已通知标记在同一事务，行锁保证多实例扫描不重复发送。 */
@Service
public class AiImageGenerationNotificationService {
    public static final String TEMPLATE_CODE = "ai_image_generation_finished";
    @Resource private AiImageGenerationTaskMapper taskMapper;
    @Resource private AiImageMapper imageMapper;
    @Resource private NotifyMessageSendApi notifyApi;

    @Transactional(rollbackFor = Exception.class)
    public void send(Long taskId) {
        AiImageGenerationTaskDO task = taskMapper.lockForNotification(taskId);
        if (task == null || !"PENDING".equals(task.getNotificationStatus())
                || !Objects.equals(task.getTenantId(), TenantContextHolder.getTenantId())) return;
        AiImageDO image = imageMapper.selectById(task.getImageId());
        if (image == null || !Objects.equals(image.getUserId(), task.getUserId())
                || !Set.of(20, 30).contains(image.getStatus() == null ? 0 : image.getStatus())) return;
        Object context = JsonUtils.parseObject(task.getRequestSnapshot(), Map.class).get("notificationContext");
        if (!(context instanceof Map<?, ?> source)) return;
        Map<String, Object> params = new LinkedHashMap<>();
        // 不拷贝任意请求参数，更不能把提示词、供应商错误或图片 URL 放进通知。
        for (String key : List.of("taskId", "businessId", "processInstanceId", "modelId", "pageCode",
                "field", "styleId", "styleName", "batchId", "batchNo")) {
            Object value = source.get(key);
            if (value instanceof String || value instanceof Number) params.put(key, value);
        }
        long count = image.getPicUrls() == null ? 0 : image.getPicUrls().stream()
                .filter(Objects::nonNull).filter(url -> !url.isBlank()).distinct().count();
        if (count == 0 && image.getPicUrl() != null && !image.getPicUrl().isBlank()) count = 1;
        long planned = task.getPlannedCount() == null ? count : task.getPlannedCount();
        boolean partial = count < planned || Objects.equals(image.getStatus(), 30)
                || (image.getErrorMessage() != null && !image.getErrorMessage().isBlank());
        params.put("imageId", image.getId());
        params.put("count", count);
        params.put("result", count == 0 ? "生成失败" : partial ? "部分生成成功" : "生成完成");
        if (!(params.get("styleName") instanceof String name) || name.isBlank()) params.put("styleName", "当前款式");
        params.putIfAbsent("batchNo", 1);
        Long messageId = notifyApi.sendSingleMessageToAdmin(new NotifySendSingleToUserReqDTO()
                .setUserId(task.getUserId()).setTemplateCode(TEMPLATE_CODE).setTemplateParams(params));
        // 模板停用时 API 返回 null，保留待发送，启用后可补发。
        if (messageId != null) {
            int updated = taskMapper.updateById(new AiImageGenerationTaskDO()
                    .setId(task.getId()).setNotificationStatus("SENT"));
            if (updated != 1) throw new IllegalStateException("生成通知状态更新失败，回滚本次通知");
            task.setNotificationStatus("SENT");
        }
    }
}
