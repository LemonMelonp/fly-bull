package cn.iocoder.yudao.module.ai.service.image;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.AiImageGenerationTaskDO;
import cn.iocoder.yudao.module.ai.dal.mysql.image.AiImageGenerationTaskMapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai.enums.ErrorCodeConstants.IMAGE_REQUEST_KEY_CONFLICT;

/** 幂等竞争协调必须位于失败事务之外，不能在已回滚事务中查询或再次预占。 */
@Service
public class AiImageGenerationSubmissionService {
    @Resource
    private AiImageGenerationTaskMapper taskMapper;
    @Resource
    private AiImageGenerationSubmitTransaction submitTransaction;

    public record Submission(Long imageId, Long billingOrderId, boolean created, boolean worker) {
        public Submission(Long imageId, Long billingOrderId, boolean created) {
            this(imageId, billingOrderId, created, false);
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Submission submit(AiImageDO image, AiImageGenerationRequest request) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        if (request.requestKey() != null) {
            AiImageGenerationTaskDO existing = taskMapper.selectIdentity(tenantId, image.getUserId(), request.requestKey());
            if (existing != null) {
                return existing(existing, request);
            }
        }
        try {
            AiImageGenerationTaskDO task = submitTransaction.create(image, request);
            return new Submission(task.getImageId(), task.getBillingOrderId(), true, "WORKER".equals(task.getExecutorType()));
        } catch (DuplicateKeyException duplicate) {
            // create 的 REQUIRES_NEW 代理已经回滚退出；本次读取没有旧事务快照。
            if (request.requestKey() != null) {
                AiImageGenerationTaskDO winner = taskMapper.selectIdentity(tenantId, image.getUserId(), request.requestKey());
                if (winner != null) {
                    return existing(winner, request);
                }
            }
            // 不能把其他唯一键错误误判为幂等成功。
            throw duplicate;
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException rejected) {
            // 本次创建前校验失败期间，同键并发请求可能已经受理。必须重新核对，
            // 不能将其标为“未受理”后允许前端换 key 重复生成。
            if (rejected.getCode().equals(cn.iocoder.yudao.module.ai.enums.ErrorCodeConstants.IMAGE_WORKFLOW_SUBMISSION_REJECTED.getCode())
                    && request.requestKey() != null) {
                AiImageGenerationTaskDO winner = taskMapper.selectIdentity(tenantId, image.getUserId(), request.requestKey());
                if (winner != null) return existing(winner, request);
            }
            throw rejected;
        }
    }

    private Submission existing(AiImageGenerationTaskDO task, AiImageGenerationRequest request) {
        if (!request.hash().equals(task.getRequestHash())) {
            throw exception(IMAGE_REQUEST_KEY_CONFLICT);
        }
        // 外层 NOT_SUPPORTED；创建失败事务已退出，绝不持锁调用另一个 REQUIRES_NEW。
        if (cn.iocoder.yudao.framework.common.util.json.JsonUtils.parseObject(request.snapshot(), java.util.Map.class)
                .get("notificationContext") != null) {
            submitTransaction.validateExisting(task.getUserId(), request);
        }
        return new Submission(task.getImageId(), task.getBillingOrderId(), false);
    }
}
