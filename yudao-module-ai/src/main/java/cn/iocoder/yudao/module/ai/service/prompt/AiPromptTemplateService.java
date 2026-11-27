package cn.iocoder.yudao.module.ai.service.prompt;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.mybatis.core.util.MyBatisUtils;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.prompt.vo.*;
import cn.iocoder.yudao.module.ai.dal.dataobject.prompt.AiPromptTemplateDO;
import cn.iocoder.yudao.module.ai.dal.mysql.prompt.AiPromptTemplateMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

@Service
public class AiPromptTemplateService {
    @Resource
    private AiPromptTemplateMapper mapper;
    @Resource
    private SecurityFrameworkService security;

    public PageResult<AiPromptTemplateRespVO> page(AiPromptTemplatePageReqVO req) {
        Long userId = userId();
        if (req.isManagement() && !security.hasPermission("ai:prompt-template:query")) {
            throw error(403, "没有提示词管理页面权限");
        }
        var page = MyBatisUtils.<AiPromptTemplateRespVO>buildPage(req);
        var rows = mapper.selectAccessiblePage(page, req, userId, TenantContextHolder.getRequiredTenantId());
        boolean manager = security.hasPermission("ai:prompt-template:manage");
        rows.forEach(row -> row.setEditable(canEdit(row, userId, manager)));
        return new PageResult<>(rows, page.getTotal());
    }

    public Long create(AiPromptTemplateSaveReqVO req) {
        Long userId = userId();
        checkShared(req.getVisibility());
        var row = BeanUtils.toBean(req, AiPromptTemplateDO.class);
        row.setId(null);
        row.setOwnerId(userId);
        row.setTenantId(TenantContextHolder.getRequiredTenantId());
        row.setName(req.getName().trim());
        row.setVersion(1);
        row.setScene(req.getScene() == null ? "" : req.getScene());
        row.setTags(req.getTags() == null ? "" : req.getTags());
        row.setDescription(req.getDescription() == null ? "" : req.getDescription());
        mapper.insert(row);
        return row.getId();
    }

    public void update(AiPromptTemplateSaveReqVO req) {
        var row = readable(req.getId(), false);
        checkEdit(row);
        checkShared(req.getVisibility());
        if (!Objects.equals(req.getVersion(), row.getVersion())) {
            throw error(409, "提示词已被修改，请刷新后重新编辑");
        }
        // 带版本条件更新，防止同时编辑时静默覆盖。
        int count = mapper.update(null, new LambdaUpdateWrapper<AiPromptTemplateDO>()
                .eq(AiPromptTemplateDO::getId, row.getId())
                .eq(AiPromptTemplateDO::getTenantId, row.getTenantId())
                .eq(AiPromptTemplateDO::getVersion, row.getVersion())
                .set(AiPromptTemplateDO::getName, req.getName().trim())
                .set(AiPromptTemplateDO::getType, req.getType())
                .set(AiPromptTemplateDO::getScene, req.getScene() == null ? "" : req.getScene())
                .set(AiPromptTemplateDO::getTags, req.getTags() == null ? "" : req.getTags())
                .set(AiPromptTemplateDO::getContent, req.getContent())
                .set(AiPromptTemplateDO::getDescription, req.getDescription() == null ? "" : req.getDescription())
                .set(AiPromptTemplateDO::getVisibility, req.getVisibility())
                .set(AiPromptTemplateDO::getStatus, req.getStatus())
                .set(AiPromptTemplateDO::getVersion, row.getVersion() + 1)
                .set(AiPromptTemplateDO::getUpdateTime, LocalDateTime.now())
                .set(AiPromptTemplateDO::getUpdater, String.valueOf(userId())));
        if (count == 0) throw error(409, "提示词已被修改或删除，请刷新后重试");
    }

    public void delete(Long id) {
        var row = readable(id, false);
        checkEdit(row);
        // 逻辑删除，不清理任务中的提示词快照。
        if (mapper.delete(new LambdaQueryWrapperX<AiPromptTemplateDO>()
                .eq(AiPromptTemplateDO::getId, id)
                .eq(AiPromptTemplateDO::getTenantId, row.getTenantId())
                .eq(AiPromptTemplateDO::getVersion, row.getVersion())) == 0) {
            throw error(409, "提示词已被修改或删除，请刷新后重试");
        }
    }

    public void favorite(Long id, boolean favorite) {
        readable(id, true);
        mapper.saveFavorite(TenantContextHolder.getRequiredTenantId(), userId(), id, favorite);
    }

    @Transactional(rollbackFor = Exception.class)
    public AiPromptTemplateDO use(Long id, Integer version, String type) {
        var row = readable(id, true);
        if (!Objects.equals(row.getVersion(), version) || !Objects.equals(row.getType(), type)) {
            throw error(409, "提示词版本或类型已变化，请刷新列表后重新选择");
        }
        mapper.recordUsage(TenantContextHolder.getRequiredTenantId(), userId(), id);
        return row;
    }

    private AiPromptTemplateDO readable(Long id, boolean enabled) {
        Long userId = userId();
        AiPromptTemplateDO row = id == null ? null : mapper.selectById(id);
        // 再次校验租户，即使内部调用/拦截器配置变化，也不能越权读取。
        if (row == null || !Objects.equals(row.getTenantId(), TenantContextHolder.getRequiredTenantId())
                || !("SHARED".equals(row.getVisibility()) || Objects.equals(row.getOwnerId(), userId))) {
            throw error(404, "提示词不存在或无权访问");
        }
        if (enabled && !Integer.valueOf(0).equals(row.getStatus())) {
            throw error(409, "提示词已停用，请重新选择");
        }
        return row;
    }

    private void checkEdit(AiPromptTemplateDO row) {
        if (!canEdit(row, userId(), security.hasPermission("ai:prompt-template:manage"))) {
            throw error(403, "只能修改自己的私有模板；共享模板请另存为自己的模板");
        }
    }

    private static boolean canEdit(AiPromptTemplateDO row, Long userId, boolean manager) {
        return "SHARED".equals(row.getVisibility()) ? manager : Objects.equals(row.getOwnerId(), userId);
    }

    private void checkShared(String visibility) {
        if ("SHARED".equals(visibility) && !security.hasPermission("ai:prompt-template:manage")) {
            throw error(403, "没有共享提示词维护权限，请保存为私有模板");
        }
    }

    private static Long userId() {
        Long id = getLoginUserId();
        if (id == null) throw error(401, "请先登录");
        return id;
    }

    private static ServiceException error(int code, String message) {
        return new ServiceException(code, message);
    }
}
