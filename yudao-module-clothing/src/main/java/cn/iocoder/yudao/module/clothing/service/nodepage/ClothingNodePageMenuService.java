package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.module.bpm.framework.form.BpmFormSchemaUtils;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.bpm.service.task.BpmStyleAssignmentService;
import org.flowable.bpmn.model.UserTask;
import cn.iocoder.yudao.module.bpm.service.definition.BpmModelPublishExtension;
import cn.iocoder.yudao.module.clothing.service.task.ClothingTaskService;
import cn.iocoder.yudao.module.system.controller.admin.permission.vo.menu.MenuSaveVO;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import jakarta.annotation.Resource;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Model;
import org.flowable.engine.repository.ProcessDefinition;
import org.springframework.stereotype.Service;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.clothing.enums.ErrorCodeConstants.NODE_PAGE_NOT_AVAILABLE;
import static cn.iocoder.yudao.module.clothing.service.nodepage.ClothingNodePageConfig.invalid;

/** 新增资源，不接管旧菜单；稳定编码用于幂等发布和保留角色关联。 */
@Service
public class ClothingNodePageMenuService implements BpmModelPublishExtension {
    @Resource private MenuService menuService;
    @Resource private PermissionService permissionService;
    @Resource private TenantService tenantService;
    @Resource private RepositoryService repositoryService;
    @Resource private TaskService taskService;
    @Resource private BpmFormService formService;
    private final Cache<String, List<ClothingNodePageConfig.NodePage>> pageCache = CacheBuilder.newBuilder().maximumSize(200).expireAfterAccess(Duration.ofHours(2)).build();

    @Override
    public void validate(Long userId, Model model, BpmnModel bpmnModel) {
        List<ClothingNodePageConfig.NodePage> pages = ClothingNodePageConfig.read(bpmnModel);
        List<MenuDO> owned = ownedMenus(model.getId());
        if (pages.isEmpty() && owned.isEmpty()) return;
        // system_menu 为全局资源，第一版只允许系统租户的菜单管理员生成。
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId != null) {
            TenantDO tenant = tenantService.getTenant(tenantId);
            if (tenant == null || !Objects.equals(tenant.getPackageId(), TenantDO.PACKAGE_ID_SYSTEM))
                invalid("自动生成菜单仅对系统租户开放，普通租户不能修改全局菜单");
        }
        if (userId == null || !permissionService.hasAnyPermissions(userId, "system:menu:create")
                || !permissionService.hasAnyPermissions(userId, "system:menu:update"))
            invalid("发布节点页面需要菜单新增和修改权限；仅流程管理员身份不足以生成菜单");
        if (!ClothingTaskService.PROCESS_DEFINITION_KEY.equals(model.getKey()) || bpmnModel == null
                || bpmnModel.getMainProcess() == null || !model.getKey().equals(bpmnModel.getMainProcess().getId()))
            invalid("第一版节点列表绑定 clothing_new_product 上新业务流程；可在该流程新增任意用户任务节点");
        Set<String> codes = new HashSet<>();
        List<MenuDO> menus = menuService.getMenuList();
        for (var page : pages) {
            var config = page.config();
            config.validate(page.nodeKey());
            validateClaimNode(bpmnModel, page.nodeKey(), config);
            ClothingNodePageReturnPolicy.validateModel(bpmnModel, page.nodeKey(), config);
            if ("DIRECT".equals(config.getHandleMode()))
                ClothingNodePageDirectHandleValidator.validate(bpmnModel, page.nodeKey(), formService);
            ClothingNodePageDownloadService.validateSource(bpmnModel, page.nodeKey(), config);
            validateDownloadField(bpmnModel, config);
            if (!codes.add(config.getPageCode())) invalid("同一模型的页面编码不能重复");
            MenuDO parent = menuService.getMenu(config.getParentMenuId());
            if (parent == null || !Objects.equals(parent.getType(), 1) || !Objects.equals(parent.getStatus(), 0))
                invalid("上级菜单必须为已开启的目录");
            MenuDO same = findByPermission(menus, queryPermission(model.getId(), config.getPageCode()));
            if (same != null && (!component(model.getId(), config.getPageCode()).equals(same.getComponent())
                    || !Objects.equals(same.getType(), 2))) invalid("生成的权限标识已被其他菜单占用，不会覆盖手工菜单");
            // 有运行中待办时，页面编码不可换绑节点，避免已有授权意外授予另一个节点。
            if (same != null && model.getDeploymentId() != null) {
                var previous = publishedPage(model, config.getPageCode());
                if (previous != null && !previous.nodeKey().equals(page.nodeKey()) && active(previous.nodeKey()))
                    invalid("原页面节点仍有待办，不能将同一页面编码换绑到新节点");
            }
        }
        for (MenuDO menu : owned) {
            String code = codeOf(menu);
            if (!codes.contains(code) && Objects.equals(menu.getStatus(), 0) && model.getDeploymentId() != null) {
                var previous = publishedPage(model, code);
                if (previous != null && active(previous.nodeKey())) invalid("待关闭页面仍有待办，请先处理完再关闭/删除配置");
            }
        }
    }

    static void validateClaimNode(BpmnModel model, String nodeKey, ClothingNodePageConfig config) {
        if (!Boolean.TRUE.equals(config.getRequireClaim())) return;
        var node = cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.getFlowElementById(model, nodeKey);
        Integer type = cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.parseApproveType(node);
        if (type != null && !Objects.equals(type,
                cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskApproveTypeEnum.USER.getType()))
            invalid("领取节点必须使用人工办理，不能配置自动通过或自动拒绝");
        Integer empty = cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.parseAssignEmptyHandlerType(node);
        if (Objects.equals(empty, cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskAssignEmptyHandlerTypeEnum.APPROVE.getType())
                || Objects.equals(empty, cn.iocoder.yudao.module.bpm.enums.definition.BpmUserTaskAssignEmptyHandlerTypeEnum.REJECT.getType()))
            invalid("领取节点须配置实际处理人，人员为空时不能自动通过或自动拒绝");
    }

    /** 发布时校验来源节点绑定的准确版本，不能用同一表单的最新版本替代。 */
    private void validateDownloadField(BpmnModel model, ClothingNodePageConfig config) {
        if (!Boolean.TRUE.equals(config.getShowDownload())) return;
        UserTask source = (UserTask) cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils
                .getFlowElementById(model, config.getDownloadNodeKey());
        Long versionId;
        try {
            versionId = Long.valueOf(source.getFormKey());
            if (versionId <= 0) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            invalid("下载来源节点必须绑定已发布的流程表单版本，请重新选择来源节点");
            return;
        }
        var form = formService.validatePublishedFormVersion(versionId);
        if (form == null) invalid("下载来源节点绑定的表单版本不存在");
        var rule = BpmFormSchemaUtils.extractFieldRules(form.getFields()).get(config.getDownloadField());
        if (rule == null || !ClothingNodePageDownloadService.isSupportedComponent(rule.get("type")))
            invalid("下载来源成果在节点绑定的表单版本中不存在或不支持；请选择任务分配、AI生图审核或成果提交组件");
        if ("ClothingTaskAssignment".equalsIgnoreCase(Objects.toString(rule.get("type"), ""))) {
            if ("TASK".equals(config.getDownloadScope()))
                invalid("整单指派不能选择其他阶段的任务分配作为下载来源，请选择上游成果提交或AI生图审核组件");
            BpmStyleAssignmentService.validateDispatchLoop(source.getLoopCharacteristics());
            Map<?, ?> props = rule.get("props") instanceof Map<?, ?> map ? map : Map.of();
            String field = Objects.toString(props.get("styleSourceField"), "");
            if (field.isBlank() || !BpmFormSchemaUtils.extractInputSlotFields(form.getFields()).contains(field))
                invalid("下载来源任务分配必须配置本表单的款式来源输入槽位");
        }
    }

    @Override
    public void published(Long userId, Model model, BpmnModel bpmnModel, String definitionId) {
        List<ClothingNodePageConfig.NodePage> pages = ClothingNodePageConfig.read(bpmnModel);
        if (definitionId != null && !pages.isEmpty()) pageCache.put(definitionId, pages);
        List<MenuDO> owned = ownedMenus(model.getId());
        if (pages.isEmpty() && owned.isEmpty()) return;
        List<MenuDO> menus = new ArrayList<>(menuService.getMenuList());
        retireLegacyDirectories(model.getId(), owned, pages, menus);
        Set<String> codes = new HashSet<>();
        for (var page : pages) {
            var config = page.config();
            String code = config.getPageCode(); codes.add(code);
            Long parent = config.getParentMenuId();
            String permission = queryPermission(model.getId(), code);
            MenuDO existing = findByPermission(menus, permission);
            MenuSaveVO save = new MenuSaveVO();
            save.setName(config.getTitle()); save.setType(2); save.setParentId(parent); save.setSort(config.getSort());
            save.setIcon(config.getIcon()); save.setPermission(permission);
            save.setPath("node-page-" + token(model.getId()) + "-" + code);
            save.setComponent(component(model.getId(), code));
            save.setComponentName("ClothingNodePage" + token(model.getId()) + code.replace("-", "_"));
            save.setStatus(CommonStatusEnum.ENABLE.getStatus()); save.setVisible(!Boolean.FALSE.equals(config.getVisible()));
            save.setKeepAlive(false); save.setAlwaysShow(true);
            Long menuId;
            if (existing == null) {
                menuId = menuService.createMenu(save);
                menus.add(BeanUtils.toBean(save, MenuDO.class).setId(menuId));
            } else {
                save.setId(existing.getId()); menuService.updateMenu(save); menuId = existing.getId();
            }
            syncButton(menus, menuId, handlePermission(model.getId(), code), config.getActionLabel(), 1, !Boolean.FALSE.equals(config.getShowHandle()));
            syncButton(menus, menuId, actionPermission(model.getId(), code, "download"), "下载图片", 2, Boolean.TRUE.equals(config.getShowDownload()));
            syncButton(menus, menuId, actionPermission(model.getId(), code, "freeze"), "冻结", 3, Boolean.TRUE.equals(config.getShowFreeze()));
            syncButton(menus, menuId, actionPermission(model.getId(), code, "unfreeze"), "解冻", 4, Boolean.TRUE.equals(config.getShowUnfreeze()));
        }
        // 不删除菜单/角色关联。关闭没有待办的配置只禁用自身生成的资源。
        for (MenuDO menu : owned) {
            if (codes.contains(codeOf(menu))) continue;
            disable(menu);
            menus.stream().filter(item -> Objects.equals(item.getParentId(), menu.getId())
                    && Set.of("handle", "download", "freeze", "unfreeze").stream().anyMatch(action ->
                        actionPermission(model.getId(), codeOf(menu), action).equals(item.getPermission()))).forEach(this::disable);
        }
    }

    private void syncButton(List<MenuDO> menus, Long menuId, String permission, String name, int sort, boolean enabled) {
        MenuDO existing = findByPermission(menus, permission);
        if (existing == null && !enabled) return;
        if (existing != null && (!Objects.equals(existing.getParentId(), menuId) || !Objects.equals(existing.getType(), 3)))
            invalid("生成的按钮权限被其他资源占用，不会覆盖");
        MenuSaveVO action = new MenuSaveVO();
        action.setName(name); action.setType(3); action.setParentId(menuId); action.setSort(sort);
        action.setPermission(permission); action.setStatus(enabled ? 0 : 1);
        action.setVisible(false); action.setKeepAlive(false); action.setAlwaysShow(false);
        if (existing == null) menus.add(BeanUtils.toBean(action, MenuDO.class).setId(menuService.createMenu(action)));
        else { action.setId(existing.getId()); menuService.updateMenu(action); }
    }
    private boolean active(String nodeKey) {
        return taskService.createTaskQuery().taskTenantId(FlowableUtils.getTenantId()).taskDefinitionKey(nodeKey).count() > 0;
    }
    private void disable(MenuDO menu) {
        if (Objects.equals(menu.getStatus(), 1)) return;
        MenuSaveVO save = BeanUtils.toBean(menu, MenuSaveVO.class); save.setStatus(1); menuService.updateMenu(save);
    }
    /** 旧自动目录只有在全部子菜单将移出时才停用，保留其他模型/手工菜单及所有角色关联。 */
    private void retireLegacyDirectories(String modelId, List<MenuDO> owned,
            List<ClothingNodePageConfig.NodePage> pages, List<MenuDO> menus) {
        Map<Long, Long> destinations = new HashMap<>();
        for (var page : pages) {
            MenuDO existing = findByPermission(menus, queryPermission(modelId, page.config().getPageCode()));
            if (existing != null) destinations.put(existing.getId(), page.config().getParentMenuId());
        }
        Set<Long> oldParents = new HashSet<>();
        owned.forEach(menu -> oldParents.add(menu.getParentId()));
        for (MenuDO directory : menus) {
            if (!oldParents.contains(directory.getId()) || !Objects.equals(directory.getType(), 1)
                    || !"clothing-node-page-test".equals(directory.getPath())
                    || !"动态页面测试".equals(directory.getName())) continue;
            boolean willBeEmpty = menus.stream().filter(menu -> Objects.equals(menu.getParentId(), directory.getId()))
                    .allMatch(menu -> destinations.containsKey(menu.getId())
                            && !Objects.equals(destinations.get(menu.getId()), directory.getId()));
            if (!willBeEmpty) continue;
            // 先退役并改名，避免页面也叫“动态页面测试”时与旧目录触发同级菜单重名校验。
            MenuSaveVO save = BeanUtils.toBean(directory, MenuSaveVO.class);
            save.setName("动态页面测试（旧目录-" + directory.getId() + "）");
            save.setStatus(CommonStatusEnum.DISABLE.getStatus());
            menuService.updateMenu(save);
        }
    }
    public Model publishedModel(String modelId) {
        Model model = repositoryService.getModel(modelId);
        if (model == null || !Objects.equals(model.getTenantId(), FlowableUtils.getTenantId())
                || !ClothingTaskService.PROCESS_DEFINITION_KEY.equals(model.getKey()) || model.getDeploymentId() == null)
            throw exception(NODE_PAGE_NOT_AVAILABLE);
        return model;
    }
    public ClothingNodePageConfig.NodePage publishedPage(Model model, String pageCode) {
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .deploymentId(model.getDeploymentId()).processDefinitionKey(model.getKey())
                .processDefinitionTenantId(FlowableUtils.getTenantId()).singleResult();
        if (definition == null) return null;
        List<ClothingNodePageConfig.NodePage> pages = pageCache.getIfPresent(definition.getId());
        if (pages == null) {
            pages = ClothingNodePageConfig.read(repositoryService.getBpmnModel(definition.getId()));
            pageCache.put(definition.getId(), pages);
        }
        return pages.stream()
                .filter(page -> page.config().getPageCode().equals(pageCode)).findFirst().orElse(null);
    }
    public MenuDO pageMenu(String modelId, String code) {
        return menuService.filterDisableMenus(menuService.getMenuList()).stream()
                .filter(menu -> queryPermission(modelId, code).equals(menu.getPermission())
                        && Objects.equals(menu.getType(), 2) && component(modelId, code).equals(menu.getComponent()))
                .findFirst().orElse(null);
    }
    private List<MenuDO> ownedMenus(String modelId) {
        String prefix = ClothingNodePageConfig.COMPONENT + "?modelId=" + modelId + "&pageCode=";
        return menuService.getMenuList().stream().filter(menu -> menu.getComponent() != null && menu.getComponent().startsWith(prefix)
                && Objects.equals(menu.getType(), 2) && queryPermission(modelId, codeOf(menu)).equals(menu.getPermission())).toList();
    }
    private String codeOf(MenuDO menu) { return menu.getComponent().substring(menu.getComponent().lastIndexOf("&pageCode=") + 10); }
    private MenuDO findByPermission(List<MenuDO> menus, String permission) {
        List<MenuDO> matches = menus.stream().filter(menu -> permission.equals(menu.getPermission())).toList();
        if (matches.size() > 1) invalid("权限标识被多个菜单占用：" + permission);
        return matches.isEmpty() ? null : matches.get(0);
    }
    public static String component(String modelId, String code) { return ClothingNodePageConfig.COMPONENT + "?modelId=" + modelId + "&pageCode=" + code; }
    private static String token(String modelId) { return UUID.nameUUIDFromBytes(modelId.getBytes(StandardCharsets.UTF_8)).toString().replace("-", ""); }
    public static String queryPermission(String modelId, String code) { return "clothing:node-page:" + token(modelId) + ":" + code + ":query"; }
    public static String actionPermission(String modelId, String code, String action) { return "clothing:node-page:" + token(modelId) + ":" + code + ":" + action; }
    public static String handlePermission(String modelId, String code) { return "clothing:node-page:" + token(modelId) + ":" + code + ":handle"; }
    public void clearCache() { pageCache.invalidateAll(); }
}
