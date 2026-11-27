package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.List;

/** 同时覆盖旧异步执行器和 Worker；以图片终态为准，不把提交成功误当生成完成。 */
@Component
@Slf4j
public class AiImageGenerationNotificationScanner {
    @Resource private AiImageGenerationTaskMapper taskMapper;
    @Resource private AiImageGenerationNotificationService notificationService;
    private long afterId;

    @Scheduled(fixedDelayString = "${yudao.ai.image-notification.scan-delay-ms:10000}")
    public void scan() {
        List<AiImageGenerationTaskDO> tasks = taskMapper.notificationCandidates(afterId);
        for (AiImageGenerationTaskDO task : tasks) {
            try {
                TenantUtils.execute(task.getTenantId(), () -> notificationService.send(task.getId()));
            } catch (Exception exception) {
                log.warn("[scan][生成任务 {} 完成通知失败，下轮重试]", task.getId(), exception);
            }
            afterId = task.getId();
        }
        // 游标轮转，避免停用模板/单条异常饿死后面的已完成任务。
        if (tasks.size() < 100) afterId = 0;
    }
}
