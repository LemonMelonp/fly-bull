package cn.iocoder.yudao.module.clothing.service.nodepage;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormVersionDO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmStyleAssignmentBatchDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmStyleAssignmentBatchMapper;
import cn.iocoder.yudao.module.bpm.service.definition.BpmFormService;
import cn.iocoder.yudao.module.clothing.dal.dataobject.task.ClothingTaskDO;
import cn.iocoder.yudao.module.clothing.dal.mysql.task.ClothingTaskMapper;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.flowable.engine.*;
import org.flowable.task.api.*;
import org.junit.jupiter.api.*;
import org.mockito.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实 guard 校验两种款式标识，锁/引擎/数据库均为内存桩。 */
class ClothingWorkflowGenerationGuardTest {
    @InjectMocks ClothingWorkflowTransferGuard guard;
    @Mock ClothingTaskMapper businessMapper;
    @Mock BpmStyleAssignmentBatchMapper batchMapper;
    @Mock TaskService taskService;
    @Mock RepositoryService repositoryService;
    @Mock BpmFormService formService;
    @Mock ClothingNodePageService pageService;
    @Mock AdminUserApi userApi;
    @Mock PermissionApi permissionApi;
    @Mock ClothingTaskClaimService claimService;
    AutoCloseable mocks;
    Task task;
    BpmStyleAssignmentBatchDO batch;
    Map<String, Object> context;
    @BeforeEach void setup() {
        mocks = MockitoAnnotations.openMocks(this);
        TenantContextHolder.setTenantId(1L);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        task = mock(Task.class);
        when(task.getId()).thenReturn("t");
        when(task.getProcessInstanceId()).thenReturn("p");
        when(task.getProcessDefinitionId()).thenReturn("clothing_new_product:1:d");
        when(task.getTaskDefinitionKey()).thenReturn("model_image_generate");
        when(task.getAssignee()).thenReturn("7"); when(task.getFormKey()).thenReturn("12");
        TaskQuery query = mock(TaskQuery.class, RETURNS_SELF);
        when(taskService.createTaskQuery()).thenReturn(query); when(query.singleResult()).thenReturn(task);
        NativeTaskQuery locked = mock(NativeTaskQuery.class, RETURNS_SELF);
        when(taskService.createNativeTaskQuery()).thenReturn(locked); when(locked.singleResult()).thenReturn(task);
        when(taskService.getVariableLocal(eq("t"), anyString())).thenReturn(1);
        when(businessMapper.selectInstanceForUpdate("p")).thenReturn(new ClothingTaskDO()
                .setId(9L).setProcessInstanceId("p").setBusinessStatus("RUNNING").setFrozen(false));
        when(userApi.getUser(7L)).thenReturn(new AdminUserRespDTO().setId(7L).setStatus(0));
        when(permissionApi.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(true);
        when(formService.getFormVersion(12L)).thenReturn(new BpmFormVersionDO().setFields(List.of(
                JsonUtils.toJsonString(Map.of("type", "ClothingAiImageGenerator", "field", "workbench")))));
        batch = new BpmStyleAssignmentBatchDO().setStatus("ACTIVE")
                .setAssigneesJson(Map.of("source-1", 7L, "source-2", 8L))
                .setTaskIdsJson(Map.of("7", "t", "8", "other-task"));
        when(batchMapper.latest("p", "model_image_generate", true)).thenReturn(batch);
        context = new HashMap<>(Map.of("taskId", "t", "processInstanceId", "p", "businessId", 9,
                "field", "workbench", "styleId", "workbench-uuid", "sourceStyleId", "source-1"));
    }
    @AfterEach void cleanup() throws Exception {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TenantContextHolder.clear(); mocks.close();
    }
    @Test void internalStyleIdCanDifferFromAssignedSource() {
        assertTrue(guard.validate(7L, context));
        verify(claimService).requireClaimed(7L, task);
        verify(permissionApi, atLeastOnce()).hasAnyPermissions(eq(7L), any(String[].class));
    }
    @Test void anotherPersonsSourceIsDenied() {
        context.put("sourceStyleId", "source-2");
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void explicitInvalidSourceCannotFallbackToValidInternalId() {
        context.put("sourceStyleId", "foreign"); context.put("styleId", "source-1");
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void legacySourceIdIsStillSupportedButOpaqueInternalIdIsDenied() {
        context.remove("sourceStyleId");
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
        context.put("styleId", "source-1"); assertTrue(guard.validate(7L, context));
    }
    @Test void invalidAndMissingBatchRemainDenied() {
        batch.setStatus("INVALID"); assertThrows(ServiceException.class, () -> guard.validate(7L, context));
        when(batchMapper.latest("p", "model_image_generate", true)).thenReturn(null);
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void oldTaskCannotUseNewRoundsSourceAssignment() {
        batch.setTaskIdsJson(Map.of("7", "new-task"));
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void unrelatedFieldOrBusinessStillDenied() {
        context.put("field", "other"); assertThrows(ServiceException.class, () -> guard.validate(7L, context));
        context.put("field", "workbench"); context.put("businessId", 99);
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void claimAndPagePermissionCannotBeBypassed() {
        doThrow(new ServiceException(123, "请先领取")).when(claimService).requireClaimed(7L, task);
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
        reset(claimService);
        when(permissionApi.hasAnyPermissions(eq(7L), any(String[].class))).thenReturn(false);
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
    @Test void formerOwnerStillDenied() {
        when(task.getAssignee()).thenReturn("8");
        assertThrows(ServiceException.class, () -> guard.validate(7L, context));
    }
}
