package cn.iocoder.yudao.module.system.service.dingtalk;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dingtalk.vo.DingtalkSyncRespVO;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.UserPostDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkDeptBindDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dingtalk.DingtalkUserBindDO;
import cn.iocoder.yudao.module.system.dal.dataobject.social.SocialClientDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.dept.DeptMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dept.UserPostMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.DingtalkDeptBindMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dingtalk.DingtalkUserBindMapper;
import cn.iocoder.yudao.module.system.dal.mysql.social.SocialClientMapper;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 无网络、无真实凭据的同步行为与入口安全边界测试。 */
class DingtalkSyncServiceTest {
    private SocialClientMapper clients;
    private DingtalkUserBindMapper userBinds;
    private DingtalkDeptBindMapper deptBinds;
    private DeptMapper depts;
    private UserPostMapper userPosts;
    private AdminUserService users;
    private DeptService departments;
    private PlatformTransactionManager transactions;
    private TransactionStatus transactionStatus;
    private DingtalkApiClient.Session session;
    private DingtalkApiClient api;
    private DingtalkProperties properties;
    private DingtalkSyncService service;
    private RLock lock;
    private DingtalkReqVO.BindUser req;
    private SocialClientDO client;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(1L);
        clients = mock(SocialClientMapper.class);
        api = mock(DingtalkApiClient.class);
        userBinds = mock(DingtalkUserBindMapper.class);
        deptBinds = mock(DingtalkDeptBindMapper.class);
        depts = mock(DeptMapper.class);
        userPosts = mock(UserPostMapper.class);
        users = mock(AdminUserService.class);
        departments = mock(DeptService.class);
        transactions = mock(PlatformTransactionManager.class);
        transactionStatus = mock(TransactionStatus.class);
        when(transactions.getTransaction(any(TransactionDefinition.class))).thenReturn(transactionStatus);
        session = mock(DingtalkApiClient.Session.class);
        properties = new DingtalkProperties();
        properties.getDefaultClients().put(1L, 7L);
        DingtalkProperties.Client configured = new DingtalkProperties.Client();
        configured.setAppKey("配置测试应用");
        configured.setAppSecret("配置测试密钥");
        configured.setAgentId("123");
        properties.getClients().put("1:7", configured);
        RedissonClient redis = mock(RedissonClient.class);
        lock = mock(RLock.class);
        when(redis.getLock("system:dingtalk:sync:1")).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        Validator validator = mock(Validator.class);
        when(validator.validate(any())).thenReturn(Collections.emptySet());
        service = new DingtalkSyncService(clients, userBinds, deptBinds, depts, userPosts,
            users, departments, api, properties, validator, transactions, redis);
        req = new DingtalkReqVO.BindUser();
        req.setClientId(7L);
        req.setCorpId("ding-test");
        req.setLocalUserId(10L);
        req.setDingtalkUserId("test-user");
        client = new SocialClientDO();
        client.setTenantId(1L);
        client.setSocialType(20);
        client.setUserType(2);
        client.setStatus(0);
        client.setClientId("测试应用");
        client.setClientSecret("测试密钥");
        when(clients.selectById(7L)).thenReturn(client);
    }

    @AfterEach
    void cleanUp() {
        TenantContextHolder.clear();
    }

    @Test
    void missingCorpConfigurationMustRejectBeforeApi() {
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verifyNoInteractions(api);
        verify(lock).unlock();
    }

    @Test
    void syncWithoutApplicationParametersUsesConfiguredCorpForAllWrites() {
        DingtalkReqVO.Sync sync = prepareRootSync();
        sync.setClientId(null);
        sync.setCorpId(null);
        stubUserPage(remoteUser());
        when(users.createUser(any())).thenReturn(10L);
        client.setClientId(null);
        client.setClientSecret(null);
        assertSuccessfulSync(service.sync(sync), 1);
        assertEquals(7L, sync.getClientId());
        assertEquals("ding-test", sync.getCorpId());
        ArgumentCaptor<SocialClientDO> memory = ArgumentCaptor.forClass(SocialClientDO.class);
        verify(api).open(memory.capture(), eq("ding-test"));
        assertEquals("配置测试密钥", memory.getValue().getClientSecret());
        assertNull(client.getClientSecret());
    }

    @Test
    void bothMappingOperationsResolveCorpBeforeReadingOrWritingMappings() {
        prepareRootSync();
        req.setClientId(null);
        req.setCorpId(null);
        AdminUserDO user = new AdminUserDO();
        user.setTenantId(1L);
        when(users.getUser(10L)).thenReturn(user);
        when(session.user("test-user")).thenReturn(remoteUser());
        service.bindUser(req);
        ArgumentCaptor<DingtalkUserBindDO> userBind = ArgumentCaptor.forClass(DingtalkUserBindDO.class);
        verify(userBinds).insert(userBind.capture());
        assertEquals("ding-test", userBind.getValue().getCorpId());
        DingtalkReqVO.BindDept dept = new DingtalkReqVO.BindDept();
        dept.setLocalDeptId(100L);
        dept.setDingtalkDeptId(1L);
        service.bindDept(dept);
        ArgumentCaptor<DingtalkDeptBindDO> deptBind = ArgumentCaptor.forClass(DingtalkDeptBindDO.class);
        verify(deptBinds).insert(deptBind.capture());
        assertEquals("ding-test", deptBind.getValue().getCorpId());
    }

    @Test
    void mismatchedLegacyParametersAndMissingCredentialsRejectBeforeRemoteCall() {
        prepareRootSync();
        req.setClientId(8L);
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        req.setClientId(7L);
        req.setCorpId("other");
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        req.setCorpId(null);
        properties.getClients().clear();
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verifyNoInteractions(api);
    }

    @Test
    void otherTenantClientMustReject() {
        client.setTenantId(2L);
        properties.getClientCorpIds().put("1:7", "ding-test");
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verifyNoInteractions(api);
    }

    @Test
    void disabledClientMustReject() {
        client.setStatus(1);
        properties.getClientCorpIds().put("1:7", "ding-test");
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verifyNoInteractions(api);
    }

    @Test
    void wrongUserTypeMustReject() {
        client.setUserType(1);
        properties.getClientCorpIds().put("1:7", "ding-test");
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verifyNoInteractions(api);
    }

    @Test
    void concurrentOperationMustRejectWithoutUnlockingOtherOwner() {
        when(lock.tryLock()).thenReturn(false);
        assertThrows(DingtalkApiClient.SafeFailure.class, () -> service.bindUser(req));
        verify(lock, never()).unlock();
        verifyNoInteractions(api);
    }

    @Test
    void unexpectedFailureMustNotExposeOriginalMessage() {
        properties.getClientCorpIds().put("1:7", "ding-test");
        when(api.open(any(SocialClientDO.class), eq("ding-test"))).thenThrow(new RuntimeException("敏感异常内容"));
        DingtalkApiClient.SafeFailure failure = assertThrows(DingtalkApiClient.SafeFailure.class,
                () -> service.bindUser(req));
        assertFalse(failure.getMessage().contains("敏感异常内容"));
        assertNull(failure.getCause());
        verify(lock).unlock();
    }

    @Test
    void rootSyncMustKeepLocalDepartmentAndCreateUserWithBinding() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser().set("name", "  测试员工  "));
        when(users.createUser(any(UserSaveReqVO.class))).thenReturn(10L);

        DingtalkSyncRespVO result = service.sync(syncReq);

        assertSuccessfulSync(result, 1);
        ArgumentCaptor<DingtalkDeptBindDO> deptBind = ArgumentCaptor.forClass(DingtalkDeptBindDO.class);
        verify(deptBinds).insert(deptBind.capture());
        assertEquals("ding-test", deptBind.getValue().getCorpId());
        assertEquals(1L, deptBind.getValue().getDingtalkDeptId());
        assertEquals(100L, deptBind.getValue().getDeptId());
        assertNotNull(deptBind.getValue().getLastSyncTime());
        verify(departments, never()).createDept(any());
        verify(departments, never()).updateDept(any());
        verifyNoInteractions(depts);

        ArgumentCaptor<UserSaveReqVO> saved = ArgumentCaptor.forClass(UserSaveReqVO.class);
        verify(users).createUser(saved.capture());
        UserSaveReqVO user = saved.getValue();
        assertEquals(100L, user.getDeptId());
        assertEquals("测试员工", user.getNickname());
        assertEquals("13800000000", user.getMobile());
        assertEquals("test@example.com", user.getEmail());
        assertEquals("https://example.com/avatar.png", user.getAvatar());
        assertEquals("测试员工", user.getUsername());
        assertEquals("123456", user.getPassword());
        verify(users).getUserByUsername("测试员工");
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        assertEquals(Collections.emptySet(), user.getPostIds());
        verify(users, never()).updateUser(any());
        verifyNoInteractions(userPosts);

        ArgumentCaptor<DingtalkUserBindDO> userBind = ArgumentCaptor.forClass(DingtalkUserBindDO.class);
        verify(userBinds).insert(userBind.capture());
        assertEquals("ding-test", userBind.getValue().getCorpId());
        assertEquals("test-user", userBind.getValue().getDingtalkUserid());
        assertEquals(10L, userBind.getValue().getUserId());
        assertEquals("test-union", userBind.getValue().getUnionId());
        assertEquals(List.of(1L), JSONUtil.parseArray(userBind.getValue().getDeptIds()).toList(Long.class));
        assertNotNull(userBind.getValue().getLastSyncTime());
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions, times(2)).getTransaction(definition.capture());
        definition.getAllValues().forEach(value ->
                assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, value.getPropagationBehavior()));
        verify(transactions, times(2)).commit(transactionStatus);
        verify(transactions, never()).rollback(any());
        verify(lock).unlock();
    }

    @Test
    void updatingUserMustPreservePostsFromRelationInsteadOfStaleUserRecord() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser());
        DingtalkUserBindDO bind = existingUserBinding();
        AdminUserDO old = new AdminUserDO();
        old.setId(10L);
        old.setTenantId(1L);
        old.setUsername("local-user");
        old.setPassword("原密码摘要");
        old.setPostIds(Set.of(999L));
        when(users.getUser(10L)).thenReturn(old);
        UserPostDO first = new UserPostDO();
        first.setUserId(10L);
        first.setPostId(21L);
        UserPostDO second = new UserPostDO();
        second.setUserId(10L);
        second.setPostId(22L);
        when(userPosts.selectListByUserId(10L)).thenReturn(List.of(first, second));

        DingtalkSyncRespVO result = service.sync(syncReq);

        assertSuccessfulSync(result, 1);
        ArgumentCaptor<UserSaveReqVO> saved = ArgumentCaptor.forClass(UserSaveReqVO.class);
        verify(users).updateUser(saved.capture());
        assertEquals(10L, saved.getValue().getId());
        assertEquals("local-user", saved.getValue().getUsername());
        assertNull(saved.getValue().getPassword());
        assertEquals(Set.of(21L, 22L), saved.getValue().getPostIds());
        assertEquals(100L, saved.getValue().getDeptId());
        assertEquals("测试员工", saved.getValue().getNickname());
        verify(userPosts).selectListByUserId(10L);
        verify(users, never()).createUser(any());
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        verify(users, never()).getUserByUsername(anyString());
        verify(userBinds).updateById(bind);
        verify(userBinds, never()).insert(any(DingtalkUserBindDO.class));
        assertNotNull(bind.getLastSyncTime());
        verify(transactions, times(2)).commit(transactionStatus);
        verify(transactions, never()).rollback(any());
        verify(lock).unlock();
    }

    @Test
    void legacyDtAccountMustMigrateOnceAndPreservePosts() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser().set("name", "  测试员工  "));
        existingUserBinding();
        AdminUserDO old = mappedUser("dt" + "a".repeat(28));
        UserPostDO post = new UserPostDO();
        post.setUserId(10L);
        post.setPostId(21L);
        when(userPosts.selectListByUserId(10L)).thenReturn(List.of(post));

        assertSuccessfulSync(service.sync(syncReq), 1);

        ArgumentCaptor<UserSaveReqVO> saved = ArgumentCaptor.forClass(UserSaveReqVO.class);
        verify(users).updateUser(saved.capture());
        assertEquals("测试员工", saved.getValue().getUsername());
        assertEquals("测试员工", saved.getValue().getNickname());
        assertNull(saved.getValue().getPassword());
        assertEquals(Set.of(21L), saved.getValue().getPostIds());
        verify(users).updateUserPassword(10L, "123456");
        verify(transactions, times(2)).commit(transactionStatus);
        verify(transactions, never()).rollback(any());
        verify(users, never()).createUser(any());

        // 模拟第一轮已提交改名，员工改过密码，下一轮姓名变更也不重置账号密码。
        old.setUsername("测试员工");
        old.setPassword("员工自改密码摘要");
        stubUserPage(remoteUser().set("name", "新姓名"));
        assertSuccessfulSync(service.sync(syncReq), 1);
        verify(users, times(1)).updateUserPassword(anyLong(), anyString());
        verify(users, never()).getUserByUsername("新姓名");
        verify(users, times(2)).updateUser(saved.capture());
        UserSaveReqVO latest = saved.getValue();
        assertEquals("测试员工", latest.getUsername());
        assertEquals("新姓名", latest.getNickname());
        assertNull(latest.getPassword());
        assertEquals(Set.of(21L), latest.getPostIds());
    }

    @Test
    void newUserNameConflictMustFailWithoutMerging() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser());
        AdminUserDO conflict = new AdminUserDO();
        conflict.setId(99L);
        when(users.getUserByUsername("测试员工")).thenReturn(conflict);

        assertNameFailure(service.sync(syncReq), "人工修改账号");

        verify(users, never()).createUser(any());
        verify(users, never()).updateUser(any());
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        verify(userBinds, never()).insert(any(DingtalkUserBindDO.class));
        verify(transactions).rollback(transactionStatus);
    }

    @Test
    void legacyDtNameConflictMustNotRenameOrResetPassword() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser());
        DingtalkUserBindDO bind = existingUserBinding();
        mappedUser("dt" + "b".repeat(28));
        AdminUserDO conflict = new AdminUserDO();
        conflict.setId(99L);
        when(users.getUserByUsername("测试员工")).thenReturn(conflict);

        assertNameFailure(service.sync(syncReq), "不自动合并");

        verify(users, never()).updateUser(any());
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        verify(userBinds, never()).updateById(bind);
        assertNull(bind.getLastSyncTime());
        verify(transactions).rollback(transactionStatus);
    }

    @Test
    void blankNameMustRejectNewAndLegacyAccounts() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser().set("name", "   "));
        assertNameFailure(service.sync(syncReq), "姓名为空");
        existingUserBinding();
        mappedUser("dt" + "c".repeat(28));
        assertNameFailure(service.sync(syncReq), "姓名为空");
        verify(users, never()).createUser(any());
        verify(users, never()).updateUser(any());
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        verify(transactions, times(2)).rollback(transactionStatus);
    }

    @Test
    void legacyPasswordUpdateFailureMustRollbackUserTransaction() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser());
        DingtalkUserBindDO bind = existingUserBinding();
        mappedUser("dt" + "d".repeat(28));
        doThrow(new IllegalStateException("敏感密码服务异常")).when(users).updateUserPassword(10L, "123456");

        DingtalkSyncRespVO result = service.sync(syncReq);
        assertNameFailure(result, "保存失败");
        assertFalse(result.getUserFailures().get(0).getMessage().contains("敏感"));
        verify(users).updateUser(any());
        verify(transactions).commit(transactionStatus);
        verify(transactions).rollback(transactionStatus);
        verify(userBinds, never()).updateById(bind);
    }

    @Test
    void existingNameAccountMustNotRenameOrResetPassword() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser().set("name", "新的员工姓名"));
        existingUserBinding();
        mappedUser("原员工姓名");

        assertSuccessfulSync(service.sync(syncReq), 1);
        ArgumentCaptor<UserSaveReqVO> saved = ArgumentCaptor.forClass(UserSaveReqVO.class);
        verify(users).updateUser(saved.capture());
        assertEquals("原员工姓名", saved.getValue().getUsername());
        assertEquals("新的员工姓名", saved.getValue().getNickname());
        assertNull(saved.getValue().getPassword());
        verify(users, never()).updateUserPassword(anyLong(), anyString());
        verify(users, never()).getUserByUsername(anyString());
    }

    @Test
    void realValidatorMustAcceptChineseNamesAndEnforceUsernameConstraints() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            UserSaveReqVO vo = new UserSaveReqVO();
            vo.setNickname("中文员工");
            vo.setPassword("123456");
            for (String name : List.of("张", "测试员工", "阿·布._ 甲-９", "Élodie", "张".repeat(30))) {
                vo.setUsername(name);
                assertTrue(validator.validate(vo).isEmpty(), "合法姓名应通过真实校验：" + name);
            }
            for (String name : List.of("", " ", "张".repeat(31), "员工@", "员工/", "员工\n甲")) {
                vo.setUsername(name);
                assertFalse(validator.validate(vo).isEmpty(), "非法账号应被真实校验拒绝：" + name);
            }
        }
    }

    @Test
    void realLoginValidatorMustAcceptTwoCharacterChineseUsername() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            AuthLoginReqVO vo = new AuthLoginReqVO();
            // 仅验证账号属性，避免验证码、密码及社交绑定字段干扰。
            for (String name : List.of("张三", "张", "阿·布._ 甲-９", "Élodie", "张".repeat(30))) {
                vo.setUsername(name);
                assertTrue(validator.validateProperty(vo, "username").isEmpty(),
                        "合法登录账号应通过真实校验：" + name);
            }
            for (String name : List.of("", "张".repeat(31), "员工@", "员工/", "员工\n甲")) {
                vo.setUsername(name);
                assertFalse(validator.validateProperty(vo, "username").isEmpty(),
                        "非法登录账号应被真实校验拒绝：" + name);
            }
            vo.setUsername(null);
            assertFalse(validator.validateProperty(vo, "username").isEmpty(), "空登录账号应被拒绝");
        }
    }

    private AdminUserDO mappedUser(String username) {
        AdminUserDO old = new AdminUserDO();
        old.setId(10L);
        old.setTenantId(1L);
        old.setUsername(username);
        old.setPassword("原密码摘要");
        when(users.getUser(10L)).thenReturn(old);
        return old;
    }

    private void assertNameFailure(DingtalkSyncRespVO result, String reason) {
        assertEquals(0, result.getUserSuccessCount());
        assertEquals(1, result.getUserFailures().size());
        assertEquals("test-user", result.getUserFailures().get(0).getId());
        assertTrue(result.getUserFailures().get(0).getMessage().contains(reason));
    }

    @Test
    void incompleteDepartmentMappingMustNotUpdateEvenWhenPrimaryDepartmentIsMapped() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        stubUserPage(remoteUser().set("dept_id_list", JSONUtil.createArray().set(1L).set(999L)));
        DingtalkUserBindDO bind = existingUserBinding();

        DingtalkSyncRespVO result = service.sync(syncReq);

        assertEquals(1, result.getDeptSuccessCount());
        assertEquals(0, result.getUserSuccessCount());
        assertTrue(result.getDeptFailures().isEmpty());
        assertEquals(1, result.getUserFailures().size());
        assertEquals("test-user", result.getUserFailures().get(0).getId());
        verifyNoInteractions(users, userPosts);
        verify(userBinds, never()).insert(any(DingtalkUserBindDO.class));
        verify(userBinds, never()).updateById(any(DingtalkUserBindDO.class));
        assertNull(bind.getLastSyncTime());
        verify(transactions).commit(transactionStatus);
        verify(transactions).rollback(transactionStatus);
        verify(lock).unlock();
    }

    @Test
    void departmentCorpMismatchMustAbortWholeSync() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        DingtalkApiClient.CorpMismatchFailure original = new DingtalkApiClient.CorpMismatchFailure();
        when(session.department(1L)).thenThrow(original);

        assertSame(original, assertThrows(DingtalkApiClient.CorpMismatchFailure.class,
                () -> service.sync(syncReq)));

        verify(session, never()).call(anyString(), any(JSONObject.class));
        verifyNoInteractions(transactions, deptBinds, userBinds, users);
        verify(lock).unlock();
    }

    @Test
    void childDepartmentListCorpMismatchMustAbortWholeSync() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        DingtalkApiClient.CorpMismatchFailure original = new DingtalkApiClient.CorpMismatchFailure();
        when(session.call(eq("/topapi/v2/department/listsub"), any(JSONObject.class))).thenThrow(original);

        assertSame(original, assertThrows(DingtalkApiClient.CorpMismatchFailure.class,
                () -> service.sync(syncReq)));

        verify(session, never()).call(eq("/topapi/v2/user/list"), any(JSONObject.class));
        verifyNoInteractions(userBinds, users);
        verify(transactions).commit(transactionStatus);
        verify(lock).unlock();
    }

    @Test
    void laterUserPageCorpMismatchMustAbortInsteadOfReturningPartialSuccess() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        when(users.createUser(any(UserSaveReqVO.class))).thenReturn(10L);
        DingtalkApiClient.CorpMismatchFailure original = new DingtalkApiClient.CorpMismatchFailure();
        JSONObject firstPage = JSONUtil.createObj().set("result", JSONUtil.createObj()
                .set("list", JSONUtil.createArray().set(remoteUser()))
                .set("has_more", true).set("next_cursor", 100L));
        when(session.call(eq("/topapi/v2/user/list"), any(JSONObject.class)))
                .thenReturn(firstPage).thenThrow(original);

        assertSame(original, assertThrows(DingtalkApiClient.CorpMismatchFailure.class,
                () -> service.sync(syncReq)));

        ArgumentCaptor<JSONObject> pages = ArgumentCaptor.forClass(JSONObject.class);
        verify(session, times(2)).call(eq("/topapi/v2/user/list"), pages.capture());
        assertEquals(0L, pages.getAllValues().get(0).getLong("cursor"));
        assertEquals(100L, pages.getAllValues().get(1).getLong("cursor"));
        verify(users).createUser(any(UserSaveReqVO.class));
        verify(transactions, times(2)).commit(transactionStatus);
        verify(lock).unlock();
    }

    @Test
    void unlockFailureMustNotReplaceOriginalCorpMismatch() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        DingtalkApiClient.CorpMismatchFailure original = new DingtalkApiClient.CorpMismatchFailure();
        when(session.department(1L)).thenThrow(original);
        doThrow(new IllegalStateException("解锁敏感异常内容")).when(lock).unlock();

        assertSame(original, assertThrows(DingtalkApiClient.CorpMismatchFailure.class,
                () -> service.sync(syncReq)));

        verify(lock).unlock();
        verifyNoInteractions(transactions, users, userBinds);
    }

        @Test
        void remoteDepartmentFailureMustExposeSafeReasonWithoutSavingMappings() {
        DingtalkReqVO.Sync syncReq = prepareRootSync();
        when(session.department(1L)).thenThrow(new DingtalkApiClient.SafeFailure(
            "钉钉接口 /topapi/v2/department/get 拒绝请求，errcode=60011"));
        DingtalkSyncRespVO result = service.sync(syncReq);
        assertEquals(0, result.getDeptSuccessCount());
        assertTrue(result.getDeptFailures().get(0).getMessage().contains("60011"));
        verifyNoInteractions(transactions, deptBinds, users);
        }

        @Test
        void remoteErrorMustRetainNumericCodeButNotRemoteMessage() {
        JSONObject response = JSONUtil.createObj().set("errcode", 60011)
            .set("errmsg", "敏感远端正文和令牌");
        DingtalkApiClient.SafeFailure failure = assertThrows(DingtalkApiClient.SafeFailure.class,
            () -> DingtalkApiClient.validateResponse(response, "/topapi/v2/department/get"));
        assertTrue(failure.getMessage().contains("60011"));
        assertFalse(failure.getMessage().contains("敏感"));
        assertNull(failure.getCause());
        assertDoesNotThrow(() -> DingtalkApiClient.validateResponse(
            JSONUtil.createObj().set("errcode", 0), "/topapi/v2/department/get"));
        }

        private DingtalkReqVO.Sync prepareRootSync() {
        properties.getClientCorpIds().put("1:7", "ding-test");
        when(api.open(any(SocialClientDO.class), eq("ding-test"))).thenReturn(session);
        when(session.verification()).thenReturn("测试企业身份已验证");
        DeptDO root = new DeptDO();
        root.setId(100L);
        root.setTenantId(1L);
        root.setStatus(0);
        root.setName("本地根部门");
        root.setParentId(0L);
        when(departments.getDept(100L)).thenReturn(root);
        when(session.department(1L)).thenReturn(JSONUtil.createObj().set("dept_id", 1L).set("name", "远端根部门"));
        when(session.call(eq("/topapi/v2/department/listsub"), any(JSONObject.class)))
                .thenReturn(JSONUtil.createObj().set("result", JSONUtil.createArray()));
        DingtalkReqVO.Sync syncReq = new DingtalkReqVO.Sync();
        syncReq.setClientId(7L);
        syncReq.setCorpId("ding-test");
        syncReq.setRootDeptId(100L);
        return syncReq;
    }

    private JSONObject remoteUser() {
        return JSONUtil.createObj().set("userid", "test-user").set("unionid", "test-union")
                .set("dept_id_list", JSONUtil.createArray().set(1L)).set("name", "测试员工")
                .set("mobile", "13800000000").set("email", "test@example.com")
                .set("avatar", "https://example.com/avatar.png");
    }

    private void stubUserPage(JSONObject user) {
        when(session.call(eq("/topapi/v2/user/list"), any(JSONObject.class)))
                .thenReturn(JSONUtil.createObj().set("result", JSONUtil.createObj()
                        .set("list", JSONUtil.createArray().set(user)).set("has_more", false)));
    }

    private DingtalkUserBindDO existingUserBinding() {
        DingtalkUserBindDO bind = new DingtalkUserBindDO();
        bind.setId(30L);
        bind.setCorpId("ding-test");
        bind.setDingtalkUserid("test-user");
        bind.setUserId(10L);
        when(userBinds.findRemote("ding-test", "test-user")).thenReturn(bind);
        return bind;
    }

    private void assertSuccessfulSync(DingtalkSyncRespVO result, int expectedUsers) {
        assertEquals(1, result.getDeptSuccessCount());
        assertEquals(expectedUsers, result.getUserSuccessCount());
        assertTrue(result.getDeptFailures().isEmpty());
        assertTrue(result.getUserFailures().isEmpty());
        assertEquals("测试企业身份已验证", result.getCorpVerification());
    }
}