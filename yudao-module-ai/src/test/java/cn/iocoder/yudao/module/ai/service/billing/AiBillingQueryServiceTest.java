package cn.iocoder.yudao.module.ai.service.billing;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingRecordPageReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingReconciliationRespVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingItemDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingLedgerDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingOrderDO;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingAccountMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingItemMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingLedgerMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 纯内存单元测试，不启动 Spring、不访问数据库；每次测试清理租户线程上下文。 */
class AiBillingQueryServiceTest {

    private static final Long ORIGINAL_TENANT = 1L;
    private static final Long TARGET_TENANT = 2L;
    private static final Long ACCOUNT_ID = 11L;
    private static final Long ORDER_ID = 101L;
    private static final LocalDateTime BEGIN = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime END = BEGIN.plusDays(1);
    private static final Pattern CONDITION = Pattern.compile(
            "(tenant_id|create_time)\\s*(>=|<=|=|<|>)\\s*#\\{ew\\.paramNameValuePairs\\.(\\w+)\\}",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LIMIT = Pattern.compile("\\bLIMIT\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

    private AiBillingQueryService service;
    private AiBillingAccountMapper accountMapper;
    private AiBillingOrderMapper orderMapper;
    private AiBillingItemMapper itemMapper;
    private AiBillingLedgerMapper ledgerMapper;
    private SecurityFrameworkService securityFrameworkService;
    private List<AiBillingLedgerDO> ledgers;

    @BeforeAll
    static void initializeLambdaMetadata() {
        // Lambda 排序和 SQL 渲染需要实体元数据，但不需要真实 SqlSession 或数据库连接。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(),
                "AiBillingQueryServiceTest");
        TableInfoHelper.initTableInfo(assistant, AiBillingAccountDO.class);
        TableInfoHelper.initTableInfo(assistant, AiBillingOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, AiBillingItemDO.class);
        TableInfoHelper.initTableInfo(assistant, AiBillingLedgerDO.class);
    }

    @BeforeEach
    void setUp() {
        TenantContextHolder.clear();
        TenantContextHolder.setTenantId(ORIGINAL_TENANT);
        service = new AiBillingQueryService();
        accountMapper = mock(AiBillingAccountMapper.class);
        orderMapper = mock(AiBillingOrderMapper.class);
        itemMapper = mock(AiBillingItemMapper.class);
        ledgerMapper = mock(AiBillingLedgerMapper.class);
        securityFrameworkService = mock(SecurityFrameworkService.class);
        ReflectionTestUtils.setField(service, "accountMapper", accountMapper);
        ReflectionTestUtils.setField(service, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(service, "itemMapper", itemMapper);
        ReflectionTestUtils.setField(service, "ledgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "securityFrameworkService", securityFrameworkService);
        when(securityFrameworkService.hasPermission(anyString())).thenReturn(true);
        ledgers = new ArrayList<>();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("订单分页显式切换目标租户，成功后恢复原租户及忽略标志")
    void orderPageUsesExplicitTenantAndRestoresContext() {
        TenantContextHolder.setIgnore(true);
        AiBillingRecordPageReqVO req = request();
        PageResult<AiBillingOrderDO> page = new PageResult<>(List.of(order(BEGIN)), 1L);
        when(orderMapper.selectPage(same(req), org.mockito.ArgumentMatchers.<Wrapper<AiBillingOrderDO>>any()))
                .thenAnswer(invocation -> {
                    assertTargetTenant(invocation.getArgument(1));
                    return page;
                });

        assertSame(page, service.getOrderPage(req));

        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
        verify(securityFrameworkService).hasPermission("ai:billing:order-query");
        verify(securityFrameworkService).hasPermission("system:tenant:query");
    }

    @Test
    @DisplayName("流水分页使用显式租户，Mapper 抛出异常后仍恢复租户上下文")
    void ledgerPageRestoresContextWhenMapperThrows() {
        AiBillingRecordPageReqVO req = request();
        IllegalStateException failure = new IllegalStateException("模拟查询失败");
        when(ledgerMapper.selectPage(same(req), org.mockito.ArgumentMatchers.<Wrapper<AiBillingLedgerDO>>any()))
                .thenAnswer(invocation -> {
                    assertTargetTenant(invocation.getArgument(1));
                    throw failure;
                });

        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.getLedgerPage(req)));

        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
    }

    @Test
    @DisplayName("订单和流水分页以及对账均禁止 pageSize=-1 绕过分页")
    void rejectsUnpagedRequests() {
        AiBillingRecordPageReqVO req = request();
        req.setPageSize(-1);

        assertThrows(ServiceException.class, () -> service.getOrderPage(req));
        assertThrows(ServiceException.class, () -> service.getLedgerPage(req));
        assertThrows(ServiceException.class, () -> service.reconcile(req));

        verifyNoInteractions(accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("已有业务查询权限但没有系统租户权限时，拒绝全部跨租户查询")
    void rejectsCrossTenantWithoutSystemPermission() {
        when(securityFrameworkService.hasPermission("system:tenant:query")).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> service.getOrderPage(request()));
        assertThrows(AccessDeniedException.class, () -> service.getLedgerPage(request()));
        assertThrows(AccessDeniedException.class, () -> service.reconcile(request()));

        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
        verifyNoInteractions(accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("同租户有业务权限时不需要系统租户权限")
    void sameTenantDoesNotRequireSystemPermission() {
        TenantContextHolder.setTenantId(TARGET_TENANT);
        when(securityFrameworkService.hasPermission("system:tenant:query")).thenReturn(false);
        AiBillingRecordPageReqVO req = request();
        PageResult<AiBillingLedgerDO> page = new PageResult<>(List.of(), 0L);
        when(ledgerMapper.selectPage(same(req), org.mockito.ArgumentMatchers.<Wrapper<AiBillingLedgerDO>>any()))
                .thenReturn(page);

        assertSame(page, service.getLedgerPage(req));

        verify(securityFrameworkService, never()).hasPermission("system:tenant:query");
    }

    @Test
    @DisplayName("相等或倒置的时间区间拒绝查询")
    void rejectsEqualAndReversedTimeRanges() {
        for (LocalDateTime end : List.of(BEGIN, BEGIN.minusSeconds(1))) {
            AiBillingRecordPageReqVO req = request();
            req.setEndTime(end);
            assertThrows(ServiceException.class, () -> service.getOrderPage(req));
            assertThrows(ServiceException.class, () -> service.getLedgerPage(req));
            assertThrows(ServiceException.class, () -> service.reconcile(req));
        }
        verifyNoInteractions(accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("对账区间超过366天时拒绝")
    void rejectsReconciliationLongerThan366Days() {
        AiBillingRecordPageReqVO req = request();
        req.setEndTime(BEGIN.plusDays(366).plusSeconds(1));

        assertThrows(ServiceException.class, () -> service.reconcile(req));

        verifyNoInteractions(accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("发放100、预占60、结算40、释放20的金额及余额均正确且对账平衡")
    void reconcilesGrantReserveSettleAndRelease() {
        prepareNormalSnapshot();

        AiBillingReconciliationRespVO result = service.reconcile(request());

        assertAll(
                () -> assertEquals(BEGIN, result.getBeginTime()),
                () -> assertEquals(END, result.getEndTime()),
                () -> assertEquals(0, result.getOpeningAvailable()),
                () -> assertEquals(0, result.getOpeningFrozen()),
                () -> assertEquals(100, result.getGrantedPoints()),
                () -> assertEquals(60, result.getReservedPoints()),
                () -> assertEquals(40, result.getSettledPoints()),
                () -> assertEquals(20, result.getReleasedPoints()),
                () -> assertEquals(60, result.getExpectedAvailable()),
                () -> assertEquals(0, result.getExpectedFrozen()),
                () -> assertEquals(60, result.getClosingAvailable()),
                () -> assertEquals(0, result.getClosingFrozen()),
                () -> assertEquals(60, result.getCurrentAvailable()),
                () -> assertEquals(0, result.getCurrentFrozen()),
                () -> assertEquals(0, result.getAvailableDifference()),
                () -> assertEquals(0, result.getFrozenDifference()),
                () -> assertEquals(0, result.getPendingItemPoints()),
                () -> assertEquals(0, result.getPendingDifference()),
                () -> assertEquals(0, result.getMissingOrderCount()),
                () -> assertEquals(0, result.getBrokenLedgerCount()),
                () -> assertTrue(result.isBalanced()));
        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("区间开始前的历史订单缺少预占流水，即使金额平衡也必须报异常")
    void detectsHistoricalOrderWithoutReserveLedger() {
        prepareNormalSnapshot();
        when(orderMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingOrderDO>>any()))
                .thenReturn(List.of(order(BEGIN.minusDays(10))));
        ledgers.removeIf(ledger -> ledger.getType() != 10);
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(List.of());
        when(accountMapper.selectOne(org.mockito.ArgumentMatchers.<Wrapper<AiBillingAccountDO>>any()))
                .thenReturn(account(100, 0));

        AiBillingReconciliationRespVO result = service.reconcile(request());

        assertEquals(0, result.getAvailableDifference());
        assertEquals(0, result.getFrozenDifference());
        assertEquals(0, result.getBrokenLedgerCount());
        assertEquals(1, result.getMissingOrderCount());
        assertFalse(result.isBalanced());
    }

    @Test
    @DisplayName("流水前后断链即使期末金额一致也不能判为平衡")
    void detectsBrokenLedgerChainDespiteMatchingTotals() {
        prepareNormalSnapshot();
        // 保持本笔增量及最后余额不变，仅破坏与上一笔的衔接。
        ledgers.get(2).setAvailableBefore(41);
        ledgers.get(2).setAvailableAfter(41);

        AiBillingReconciliationRespVO result = service.reconcile(request());

        assertEquals(0, result.getAvailableDifference());
        assertEquals(0, result.getFrozenDifference());
        assertTrue(result.getBrokenLedgerCount() > 0);
        assertEquals(0, result.getMissingOrderCount());
        assertFalse(result.isBalanced());
    }

    @Test
    @DisplayName("当前冻结60与待处理子项合计50不符时返回正向差额10")
    void detectsPendingItemDifference() {
        prepareNormalSnapshot();
        ledgers.removeIf(ledger -> ledger.getType() == 30 || ledger.getType() == 40);
        when(accountMapper.selectOne(org.mockito.ArgumentMatchers.<Wrapper<AiBillingAccountDO>>any()))
                .thenReturn(account(40, 60));
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(List.of(item(201L, 50, 10)));
        when(itemMapper.selectMaps(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(List.of(Map.<String, Object>of("pending_points", 50L)));

        AiBillingReconciliationRespVO result = service.reconcile(request());

        assertEquals(60, result.getCurrentFrozen());
        assertEquals(50, result.getPendingItemPoints());
        assertEquals(10, result.getPendingDifference());
        assertEquals(0, result.getAvailableDifference());
        assertEquals(0, result.getFrozenDifference());
        assertEquals(0, result.getBrokenLedgerCount());
        assertFalse(result.isBalanced());
    }

    @Test
    @DisplayName("租户没有账户时拒绝对账，且不创建账户或查询历史")
    void rejectsMissingAccount() {
        ServiceException error = assertThrows(ServiceException.class, () -> service.reconcile(request()));

        assertTrue(error.getMessage().contains("账户"));
        verify(accountMapper, never()).insert(any(AiBillingAccountDO.class));
        verifyNoInteractions(orderMapper, itemMapper, ledgerMapper);
        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("历史流水20001条时整体拒绝，不截断为平衡结果")
    void rejectsMoreThan20000HistoricalLedgers() {
        prepareNormalSnapshot();
        ledgers = new ArrayList<>(Collections.nCopies(20_001, ledgers.get(0)));

        assertHistoryLimitRejected("历史流水");
    }

    @Test
    @DisplayName("历史订单20001条时整体拒绝")
    void rejectsMoreThan20000HistoricalOrders() {
        prepareNormalSnapshot();
        when(orderMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingOrderDO>>any()))
                .thenReturn(Collections.nCopies(20_001, order(BEGIN)));

        assertHistoryLimitRejected("历史订单");
    }

    @Test
    @DisplayName("历史子项20001条时整体拒绝")
    void rejectsMoreThan20000HistoricalItems() {
        prepareNormalSnapshot();
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(Collections.nCopies(20_001, item(201L, 40, 20)));

        assertHistoryLimitRejected("历史子项");
    }

    private void assertHistoryLimitRejected(String name) {
        ServiceException error = assertThrows(ServiceException.class, () -> service.reconcile(request()));
        assertTrue(error.getMessage().contains(name));
        assertTrue(error.getMessage().contains("20000"));
        assertEquals(ORIGINAL_TENANT, TenantContextHolder.getTenantId());
    }

    private AiBillingRecordPageReqVO request() {
        AiBillingRecordPageReqVO req = new AiBillingRecordPageReqVO();
        req.setTenantId(TARGET_TENANT);
        req.setPageNo(1);
        req.setPageSize(20);
        req.setBeginTime(BEGIN);
        req.setEndTime(END);
        return req;
    }

    private void prepareNormalSnapshot() {
        when(accountMapper.selectOne(org.mockito.ArgumentMatchers.<Wrapper<AiBillingAccountDO>>any()))
                .thenReturn(account(60, 0));
        when(orderMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingOrderDO>>any()))
                .thenReturn(List.of(order(BEGIN.plusMinutes(1))));
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(List.of(item(201L, 40, 20), item(202L, 20, 30)));
        when(itemMapper.selectMaps(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(List.of(Map.<String, Object>of("pending_points", 0L)));
        ledgers.add(ledger(301L, 10, 100, null, 0, 100, 0, 0, BEGIN));
        ledgers.add(ledger(302L, 20, 60, null, 100, 40, 0, 60, BEGIN.plusMinutes(1)));
        ledgers.add(ledger(303L, 30, 40, 201L, 40, 40, 60, 20, BEGIN.plusMinutes(3)));
        ledgers.add(ledger(304L, 40, 20, 202L, 40, 60, 20, 0, BEGIN.plusMinutes(4)));
        // 不按调用次数串联返回值：边界、历史及可能新增的全量最新流水查询共享同一份数据。
        when(ledgerMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingLedgerDO>>any()))
                .thenAnswer(invocation -> selectLedgers(invocation.getArgument(0)));
    }

    private void assertTargetTenant(Wrapper<?> wrapper) {
        assertEquals(TARGET_TENANT, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
        assertTrue(wrapper instanceof LambdaQueryWrapper<?>);
        LambdaQueryWrapper<?> query = (LambdaQueryWrapper<?>) wrapper;
        Matcher matcher = CONDITION.matcher(query.getSqlSegment());
        boolean found = false;
        while (matcher.find()) {
            if ("tenant_id".equalsIgnoreCase(matcher.group(1)) && "=".equals(matcher.group(2))) {
                assertEquals(TARGET_TENANT, query.getParamNameValuePairs().get(matcher.group(3)));
                found = true;
            }
        }
        assertTrue(found, "查询必须显式约束 tenant_id，不能仅依赖线程上下文");
    }

    private List<AiBillingLedgerDO> selectLedgers(Wrapper<AiBillingLedgerDO> wrapper) {
        assertTargetTenant(wrapper);
        LambdaQueryWrapper<?> query = (LambdaQueryWrapper<?>) wrapper;
        String sql = query.getSqlSegment();
        List<AiBillingLedgerDO> rows = new ArrayList<>(ledgers);
        Matcher condition = CONDITION.matcher(sql);
        while (condition.find()) {
            Object value = query.getParamNameValuePairs().get(condition.group(3));
            String operator = condition.group(2);
            if ("tenant_id".equalsIgnoreCase(condition.group(1))) {
                rows.removeIf(row -> !row.getTenantId().equals(value));
            } else {
                LocalDateTime time = (LocalDateTime) value;
                rows.removeIf(row -> !matches(row.getCreateTime().compareTo(time), operator));
            }
        }
        Comparator<AiBillingLedgerDO> comparator = Comparator.comparing(AiBillingLedgerDO::getCreateTime)
                .thenComparing(AiBillingLedgerDO::getId);
        String upperSql = sql.toUpperCase(Locale.ROOT);
        if (upperSql.contains("ORDER BY") && upperSql.contains(" DESC")) {
            comparator = comparator.reversed();
        }
        rows.sort(comparator);
        Matcher limit = LIMIT.matcher(sql);
        int count = limit.find() ? Integer.parseInt(limit.group(1)) : rows.size();
        return rows.stream().limit(count).collect(Collectors.toList());
    }

    private boolean matches(int comparison, String operator) {
        switch (operator) {
            case "<": return comparison < 0;
            case "<=": return comparison <= 0;
            case ">": return comparison > 0;
            case ">=": return comparison >= 0;
            case "=": return comparison == 0;
            default: throw new AssertionError("未支持的时间比较符：" + operator);
        }
    }

    private AiBillingAccountDO account(int available, int frozen) {
        AiBillingAccountDO account = new AiBillingAccountDO();
        account.setId(ACCOUNT_ID);
        account.setTenantId(TARGET_TENANT);
        account.setAvailablePoints(available);
        account.setFrozenPoints(frozen);
        return account;
    }

    private AiBillingOrderDO order(LocalDateTime createTime) {
        AiBillingOrderDO order = new AiBillingOrderDO();
        order.setId(ORDER_ID);
        order.setTenantId(TARGET_TENANT);
        order.setReservedPoints(60);
        order.setCreateTime(createTime);
        return order;
    }

    private AiBillingItemDO item(Long id, int points, int status) {
        AiBillingItemDO item = new AiBillingItemDO();
        item.setId(id);
        item.setTenantId(TARGET_TENANT);
        item.setOrderId(ORDER_ID);
        item.setPoints(points);
        item.setStatus(status);
        item.setCreateTime(BEGIN.plusMinutes(1));
        item.setUpdateTime(BEGIN.plusMinutes(5));
        return item;
    }

    private AiBillingLedgerDO ledger(Long id, int type, int points, Long itemId,
                                     int availableBefore, int availableAfter,
                                     int frozenBefore, int frozenAfter, LocalDateTime createTime) {
        AiBillingLedgerDO ledger = new AiBillingLedgerDO();
        ledger.setId(id);
        ledger.setTenantId(TARGET_TENANT);
        ledger.setAccountId(ACCOUNT_ID);
        ledger.setOrderId(type == 10 ? null : ORDER_ID);
        ledger.setItemId(itemId);
        ledger.setType(type);
        ledger.setPoints(points);
        ledger.setAvailableBefore(availableBefore);
        ledger.setAvailableAfter(availableAfter);
        ledger.setFrozenBefore(frozenBefore);
        ledger.setFrozenAfter(frozenAfter);
        ledger.setCreateTime(createTime);
        return ledger;
    }
}