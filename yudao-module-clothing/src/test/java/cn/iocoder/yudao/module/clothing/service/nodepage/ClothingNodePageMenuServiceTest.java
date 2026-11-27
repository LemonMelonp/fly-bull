package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.permission.vo.menu.MenuSaveVO;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Model;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClothingNodePageMenuServiceTest {
    @InjectMocks private ClothingNodePageMenuService service;
    @Mock private MenuService menuService;
    @Mock private PermissionService permissionService;
    @Mock private TenantService tenantService;
    @Mock private RepositoryService repositoryService;
    @Mock private TaskService taskService;
    private AutoCloseable mocks;
    private List<MenuDO> menus;
    private Model model;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this); TenantContextHolder.setTenantId(1L);
        model = mock(Model.class); when(model.getId()).thenReturn("model-1"); when(model.getKey()).thenReturn("clothing_new_product");
        menus = new ArrayList<>(List.of(new MenuDO().setId(1L).setParentId(0L).setType(1).setName("上新管理").setPath("clothing").setStatus(0),
                new MenuDO().setId(2L).setParentId(1L).setType(2).setName("旧页面").setPermission("clothing:ai-matching-output:query").setComponent("clothing/aiMatchingOutput/index").setStatus(0)));
        when(menuService.getMenuList()).thenAnswer(call -> new ArrayList<>(menus));
        when(menuService.getMenu(anyLong())).thenAnswer(call -> menus.stream().filter(item -> item.getId().equals(call.getArgument(0))).findFirst().orElse(null));
        when(tenantService.getTenant(1L)).thenReturn(new TenantDO().setId(1L).setPackageId(TenantDO.PACKAGE_ID_SYSTEM));
        when(permissionService.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(true);
        when(menuService.createMenu(any())).thenAnswer(call -> { MenuSaveVO vo = call.getArgument(0); Long id = (long) menus.size() + 1; menus.add(BeanUtils.toBean(vo, MenuDO.class).setId(id)); return id; });
        doAnswer(call -> { MenuSaveVO vo = call.getArgument(0); menus.removeIf(item -> item.getId().equals(vo.getId())); menus.add(BeanUtils.toBean(vo, MenuDO.class)); return null; }).when(menuService).updateMenu(any());
    }
    @AfterEach void cleanup() throws Exception { TenantContextHolder.clear(); mocks.close(); }
    @Test void publishingAndRepublishingPreservesOldMenuAndGeneratedIds() {
        var bpmn = ClothingNodePageConfigTest.model("BrandNewNode", ClothingNodePageConfigTest.config("new-review"));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-1");
        assertEquals(4, menus.size()); MenuDO legacy = menuService.getMenu(2L);
        assertEquals("clothing/aiMatchingOutput/index", legacy.getComponent());
        assertEquals(1L, legacy.getParentId());
        assertFalse(menus.stream().anyMatch(menu -> "clothing-node-page-test".equals(menu.getPath())));
        String query = ClothingNodePageMenuService.queryPermission("model-1", "new-review");
        MenuDO generated = menus.stream().filter(item -> query.equals(item.getPermission())).findFirst().orElseThrow();
        assertEquals(1L, generated.getParentId());
        Long id = generated.getId();
        MenuDO button = menus.stream().filter(item -> ClothingNodePageMenuService.handlePermission("model-1", "new-review").equals(item.getPermission())).findFirst().orElseThrow();
        assertEquals(id, button.getParentId());
        assertEquals(3, button.getType());
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-2");
        assertEquals(4, menus.size()); assertEquals(id, menus.stream().filter(item -> query.equals(item.getPermission())).findFirst().orElseThrow().getId());
        verify(permissionService, never()).assignRoleMenu(anyLong(), anySet());
    }
    @Test void optionalButtonsPreserveIdsWhenDisabledAndReenabled() {
        var config=ClothingNodePageConfigTest.config("actions").setShowFreeze(true).setShowUnfreeze(true);
        service.published(7L,model,ClothingNodePageConfigTest.model("NewNode",config),"def1");
        String permission=ClothingNodePageMenuService.actionPermission("model-1","actions","freeze");
        var button=menus.stream().filter(menu->permission.equals(menu.getPermission())).findFirst().orElseThrow();
        Long id=button.getId(); assertEquals(0,button.getStatus()); assertEquals(3,button.getType());
        config.setShowFreeze(false).setShowUnfreeze(false);
        service.published(7L,model,ClothingNodePageConfigTest.model("NewNode",config),"def2");
        assertEquals(1,menuService.getMenu(id).getStatus());
        config.setShowFreeze(true);
        service.published(7L,model,ClothingNodePageConfigTest.model("NewNode",config),"def3");
        assertEquals(0,menuService.getMenu(id).getStatus());
        verify(menuService,never()).deleteMenu(anyLong());
        verify(permissionService,never()).assignRoleMenu(anyLong(),anySet());
    }
    @Test void publishingLegacySingleFlagCreatesBothButtonsWithoutGrantingPermissions() {
        for (boolean freezeOnly : List.of(true, false)) {
            String code = freezeOnly ? "freeze-only" : "unfreeze-only";
            var config = ClothingNodePageConfigTest.config(code).setShowFreeze(freezeOnly).setShowUnfreeze(!freezeOnly);
            service.published(7L, model, ClothingNodePageConfigTest.model("NewNode", config), "def1");
            for (String action : List.of("freeze", "unfreeze")) {
                String permission = ClothingNodePageMenuService.actionPermission("model-1", code, action);
                var button = menus.stream().filter(menu -> permission.equals(menu.getPermission())).findFirst().orElseThrow();
                assertEquals(0, button.getStatus());
                assertEquals(3, button.getType());
            }
        }
        verify(permissionService, never()).assignRoleMenu(anyLong(), anySet());
    }
    private void seedLegacyDirectory() {
        menus.add(new MenuDO().setId(10L).setParentId(1L).setType(1).setName("动态页面测试")
                .setPath("clothing-node-page-test").setStatus(0));
        menus.add(new MenuDO().setId(11L).setParentId(10L).setType(2).setName("动态页面测试")
                .setComponent(ClothingNodePageMenuService.component("model-1", "test"))
                .setPermission(ClothingNodePageMenuService.queryPermission("model-1", "test")).setStatus(0));
        menus.add(new MenuDO().setId(12L).setParentId(11L).setType(3).setName("办理")
                .setPermission(ClothingNodePageMenuService.handlePermission("model-1", "test")).setStatus(0));
    }
    @Test void republishingMovesExistingPageAndPreservesMenuButtonIdsAndRoleAssociations() {
        seedLegacyDirectory();
        // 与真实 MenuService 一致：关闭目录仍参与同级菜单名称校验，必须先改名再迁移。
        doAnswer(call -> {
            MenuSaveVO vo = call.getArgument(0);
            assertFalse(menus.stream().anyMatch(menu -> !Objects.equals(menu.getId(), vo.getId())
                    && Objects.equals(menu.getParentId(), vo.getParentId()) && Objects.equals(menu.getName(), vo.getName())));
            menus.removeIf(menu -> Objects.equals(menu.getId(), vo.getId()));
            menus.add(BeanUtils.toBean(vo, MenuDO.class));
            return null;
        }).when(menuService).updateMenu(any());
        var bpmn = ClothingNodePageConfigTest.model("BrandNewNode", ClothingNodePageConfigTest.config("test").setTitle("动态页面测试"));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-2");
        assertEquals(5, menus.size());
        MenuDO page = menuService.getMenu(11L);
        assertEquals(1L, page.getParentId()); assertEquals("动态页面测试", page.getName());
        assertEquals(ClothingNodePageMenuService.queryPermission("model-1", "test"), page.getPermission());
        assertEquals(11L, menuService.getMenu(12L).getParentId());
        assertEquals(ClothingNodePageMenuService.handlePermission("model-1", "test"), menuService.getMenu(12L).getPermission());
        assertEquals(1, menuService.getMenu(10L).getStatus());
        assertEquals("动态页面测试（旧目录-10）", menuService.getMenu(10L).getName());
        assertEquals("clothing/aiMatchingOutput/index", menuService.getMenu(2L).getComponent());
        verify(menuService, never()).createMenu(any());
        verify(menuService, never()).deleteMenu(anyLong());
        verify(permissionService, never()).assignRoleMenu(anyLong(), anySet());
        verify(permissionService, never()).processMenuDeleted(anyLong());
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-3");
        assertEquals(5, menus.size()); assertEquals(1L, menuService.getMenu(11L).getParentId());
    }
    @Test void sharedLegacyDirectoryWithOtherModelPageIsNotDisabled() {
        seedLegacyDirectory();
        menus.add(new MenuDO().setId(13L).setParentId(10L).setType(2).setName("另一个模型的页面")
                .setComponent(ClothingNodePageMenuService.component("model-2", "other"))
                .setPermission(ClothingNodePageMenuService.queryPermission("model-2", "other")).setStatus(0));
        var bpmn = ClothingNodePageConfigTest.model("BrandNewNode", ClothingNodePageConfigTest.config("test"));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-2");
        assertEquals(1L, menuService.getMenu(11L).getParentId());
        assertEquals(0, menuService.getMenu(10L).getStatus());
        assertEquals("动态页面测试", menuService.getMenu(10L).getName());
        assertEquals(10L, menuService.getMenu(13L).getParentId());
    }
    @Test void unrelatedEmptyTestDirectoryIsNotChanged() {
        menus.add(new MenuDO().setId(10L).setParentId(1L).setType(1).setName("动态页面测试")
                .setPath("clothing-node-page-test").setStatus(0));
        var bpmn = ClothingNodePageConfigTest.model("BrandNewNode", ClothingNodePageConfigTest.config("test"));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-1");
        assertEquals(0, menuService.getMenu(10L).getStatus());
        assertEquals("动态页面测试", menuService.getMenu(10L).getName());
        assertEquals(1L, menus.stream().filter(menu -> ClothingNodePageMenuService.queryPermission("model-1", "test")
                .equals(menu.getPermission())).findFirst().orElseThrow().getParentId());
    }
    @Test void explicitlySelectedDirectoryRemainsThePageParent() {
        seedLegacyDirectory();
        var bpmn = ClothingNodePageConfigTest.model("BrandNewNode", ClothingNodePageConfigTest.config("test").setParentMenuId(10L));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition-2");
        assertEquals(10L, menuService.getMenu(11L).getParentId());
        assertEquals(0, menuService.getMenu(10L).getStatus());
    }
    @Test void rejectsPublicationWithoutMenuManagementPermission() {
        when(permissionService.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(false);
        assertThrows(ServiceException.class, () -> service.validate(7L, model, ClothingNodePageConfigTest.model("NewNode", ClothingNodePageConfigTest.config("test"))));
        verify(menuService, never()).createMenu(any());
    }
    @Test void ordinaryTenantCannotGenerateGlobalMenus() {
        when(tenantService.getTenant(1L)).thenReturn(new TenantDO().setId(1L).setPackageId(9L));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, ClothingNodePageConfigTest.model("NewNode", ClothingNodePageConfigTest.config("test"))));
    }
    @Test void unrelatedWorkflowWithoutPageConfigurationIsUnchanged() {
        when(model.getKey()).thenReturn("other_process");
        var bpmn = ClothingNodePageConfigTest.model("OtherNode", ClothingNodePageConfigTest.config("test").setEnabled(false));
        service.validate(7L, model, bpmn); service.published(7L, model, bpmn, "definition");
        assertEquals(2, menus.size()); verify(permissionService, never()).hasAnyPermissions(anyLong(), any(String[].class));
    }
    @Test void neverOverwritesHandManagedPermissionConflict() {
        menus.add(new MenuDO().setId(99L).setType(2).setPermission(ClothingNodePageMenuService.queryPermission("model-1", "test")).setComponent("some/other/page"));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, ClothingNodePageConfigTest.model("NewNode", ClothingNodePageConfigTest.config("test"))));
    }
    @Test void publishingValidatesDirectModeWithoutAffectingFormMode() {
        var config = ClothingNodePageConfigTest.config("direct").setHandleMode("DIRECT");
        var bpmn = ClothingNodePageConfigTest.model("direct", config);
        assertDoesNotThrow(() -> service.validate(7L, model, bpmn));
        cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.addReasonRequire(true, bpmn.getFlowElement("direct"));
        assertThrows(ServiceException.class, () -> service.validate(7L, model, bpmn));
        var regular = ClothingNodePageConfigTest.model("regular", ClothingNodePageConfigTest.config("regular"));
        cn.iocoder.yudao.module.bpm.framework.flowable.core.util.BpmnModelUtils.addReasonRequire(true, regular.getFlowElement("regular"));
        assertDoesNotThrow(() -> service.validate(7L, model, regular));
    }

}
