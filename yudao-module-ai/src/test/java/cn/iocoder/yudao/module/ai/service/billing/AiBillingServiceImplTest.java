package cn.iocoder.yudao.module.ai.service.billing;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingAccountDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingItemDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingLedgerDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingOrderDO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.AiBillingPriceDO;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingAccountMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingItemMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingLedgerMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingOrderMapper;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.AiBillingPriceMapper;
import cn.iocoder.yudao.module.ai.enums.billing.AiBillingItemStatusEnum;
import cn.iocoder.yudao.module.ai.enums.billing.AiBillingOrderStatusEnum;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 不启动 Spring、不连接数据库；仅验证服务层计算和 Mapper 调用契约。 */
class AiBillingServiceImplTest {

    private static final Long TENANT_ID = 1L;
    private static final Long ACCOUNT_ID = 11L;
    private static final Long ORDER_ID = 101L;
    private static final int RESERVED = AiBillingItemStatusEnum.RESERVED.getStatus();
    private static final int SETTLED = AiBillingItemStatusEnum.SETTLED.getStatus();
    private static final int RELEASED = AiBillingItemStatusEnum.RELEASED.getStatus();

    private AiBillingServiceImpl service;
    private AiBillingAccountMapper accountMapper;
    private AiBillingOrderMapper orderMapper;
    private AiBillingItemMapper itemMapper;
    private AiBillingLedgerMapper ledgerMapper;
    private AiBillingPriceMapper priceMapper;
    private List<AiBillingItemDO> items;

    @BeforeAll
    static void initializeLambdaMetadata() {
        // orderByAsc 会立即解析 Lambda 列名，仅初始化内存元数据，不建立数据库连接。
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(),
                "AiBillingServiceImplTest"), AiBillingItemDO.class);
    }

    @BeforeEach
    void setUp() {
        TenantContextHolder.clear();
        TenantContextHolder.setTenantId(TENANT_ID);
        service = new AiBillingServiceImpl();
        accountMapper = mock(AiBillingAccountMapper.class);
        orderMapper = mock(AiBillingOrderMapper.class);
        itemMapper = mock(AiBillingItemMapper.class);
        ledgerMapper = mock(AiBillingLedgerMapper.class);
        priceMapper = mock(AiBillingPriceMapper.class);
        ReflectionTestUtils.setField(service, "accountMapper", accountMapper);
        ReflectionTestUtils.setField(service, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(service, "itemMapper", itemMapper);
        ReflectionTestUtils.setField(service, "ledgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "priceMapper", priceMapper);
        items = new ArrayList<>();
        AtomicLong orderIds = new AtomicLong(ORDER_ID);
        AtomicLong itemIds = new AtomicLong(201L);
        AtomicLong ledgerIds = new AtomicLong(301L);
        // 模拟数据库生成主键，确保流水和子项确实关联到已插入的订单。
        when(orderMapper.insert(any(AiBillingOrderDO.class))).thenAnswer(invocation -> {
            invocation.<AiBillingOrderDO>getArgument(0).setId(orderIds.getAndIncrement());
            return 1;
        });
        when(itemMapper.insert(any(AiBillingItemDO.class))).thenAnswer(invocation -> {
            AiBillingItemDO item = invocation.getArgument(0);
            item.setId(itemIds.getAndIncrement());
            items.add(item);
            return 1;
        });
        when(ledgerMapper.insert(any(AiBillingLedgerDO.class))).thenAnswer(invocation -> {
            invocation.<AiBillingLedgerDO>getArgument(0).setId(ledgerIds.getAndIncrement());
            return 1;
        });
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("预占只读取一次单价，订单总额等于全部子项价格快照之和")
    void reserveUsesOnePriceSnapshot() {
        prepareReserve(7);
        when(priceMapper.selectByImageSize("2K")).thenReturn(price(7), price(99));

        Long orderId = service.reserve(21L, 31L, 41L, "3:4", " 2k ", 3);

        assertEquals(ORDER_ID, orderId);
        AiBillingOrderDO order = insertedOrder();
        assertEquals(ORDER_ID, order.getId());
        assertEquals(21L, order.getUserId());
        assertEquals(31L, order.getImageId());
        assertEquals(41L, order.getModelId());
        assertEquals("3:4", order.getAspectRatio());
        assertEquals("2K", order.getImageSize());
        assertEquals(3, order.getPlannedCount());
        assertEquals(21, order.getReservedPoints());
        assertEquals(0, order.getSettledPoints());
        assertEquals(AiBillingOrderStatusEnum.RESERVED.getStatus(), order.getStatus());
        assertEquals(3, items.size());
        assertEquals(order.getReservedPoints().intValue(), items.stream().mapToInt(AiBillingItemDO::getPoints).sum());
        for (int i = 0; i < items.size(); i++) {
            AiBillingItemDO item = items.get(i);
            assertEquals(201L + i, item.getId());
            assertEquals(ORDER_ID, item.getOrderId());
            assertEquals(i, item.getItemNo());
            assertEquals(7, item.getPoints());
            assertEquals(RESERVED, item.getStatus());
        }
        verify(priceMapper, times(1)).selectByImageSize("2K");
        verify(accountMapper).reserve(ACCOUNT_ID, 21);
    }

    @Test
    @DisplayName("预占流水记录扣减可用、增加冻结的前后余额")
    void reserveWritesBeforeAndAfterBalances() {
        prepareReserve(7);

        service.reserve(21L, 31L, 41L, "1:1", "2K", 3);

        assertLedger(onlyLedger(), null, 20, 21, 100, 79, 20, 41);
        InOrder sequence = inOrder(accountMapper, orderMapper, ledgerMapper, itemMapper);
        sequence.verify(accountMapper).selectCurrentForUpdate();
        sequence.verify(accountMapper).reserve(ACCOUNT_ID, 21);
        sequence.verify(orderMapper).insert(any(AiBillingOrderDO.class));
        sequence.verify(ledgerMapper).insert(any(AiBillingLedgerDO.class));
        sequence.verify(itemMapper, times(3)).insert(any(AiBillingItemDO.class));
    }

    @Test
    @DisplayName("结算流水仅扣减冻结余额并刷新订单累计结算点数")
    void settleWritesLedgerAndRefreshesOrder() {
        prepareItems(79, 21, item(201L, 0, 7, RESERVED), item(202L, 1, 14, RESERVED));
        when(accountMapper.settle(ACCOUNT_ID, 7)).thenReturn(1);

        service.settleItem(ORDER_ID, 0);

        verify(accountMapper).settle(ACCOUNT_ID, 7);
        assertItemUpdate(201L, SETTLED);
        assertLedger(onlyLedger(), 201L, 30, 7, 79, 79, 21, 14);
        assertOrderUpdate(7, AiBillingOrderStatusEnum.PARTIAL_SUCCESS.getStatus());
    }

    @Test
    @DisplayName("释放流水返还可用余额、扣减冻结余额并刷新订单")
    void releaseWritesLedgerAndRefreshesOrder() {
        prepareItems(79, 7, item(201L, 0, 7, RESERVED));
        when(accountMapper.release(ACCOUNT_ID, 7)).thenReturn(1);

        service.releaseItem(ORDER_ID, 0);

        verify(accountMapper).release(ACCOUNT_ID, 7);
        assertItemUpdate(201L, RELEASED);
        assertLedger(onlyLedger(), 201L, 40, 7, 79, 86, 7, 0);
        assertOrderUpdate(0, AiBillingOrderStatusEnum.RELEASED.getStatus());
    }

    @Test
    @DisplayName("已结算子项重复结算不写账户、子项、订单及流水")
    void settlingSettledItemDoesNotWrite() {
        assertTerminalDoesNotWrite(SETTLED, true);
    }

    @Test
    @DisplayName("已释放子项再次结算不写入")
    void settlingReleasedItemDoesNotWrite() {
        assertTerminalDoesNotWrite(RELEASED, true);
    }

    @Test
    @DisplayName("已结算子项再次释放不写入")
    void releasingSettledItemDoesNotWrite() {
        assertTerminalDoesNotWrite(SETTLED, false);
    }

    @Test
    @DisplayName("已释放子项重复释放不写入")
    void releasingReleasedItemDoesNotWrite() {
        assertTerminalDoesNotWrite(RELEASED, false);
    }

    @Test
    @DisplayName("点数不足时不创建订单、子项及流水")
    void insufficientPointsDoNotCreateOrder() {
        when(priceMapper.selectByImageSize("2K")).thenReturn(price(7));
        when(accountMapper.selectCurrentForUpdate()).thenReturn(account(6, 0));
        when(accountMapper.reserve(ACCOUNT_ID, 7)).thenReturn(0);

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.reserve(21L, 31L, 41L, "1:1", "2K", 1));

        assertEquals(1_040_005_007, error.getCode());
        verify(accountMapper).reserve(ACCOUNT_ID, 7);
        verifyNoInteractions(orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("未开通账户时不预占、不创建订单")
    void missingAccountDoesNotCreateOrder() {
        when(priceMapper.selectByImageSize("2K")).thenReturn(price(7));

        ServiceException error = assertThrows(ServiceException.class,
                () -> service.reserve(21L, 31L, 41L, "1:1", "2K", 1));

        assertEquals(1_040_005_006, error.getCode());
        verify(accountMapper, never()).reserve(anyLong(), anyInt());
        verifyNoInteractions(orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("批量释放仅处理预占子项，连续流水使用上一笔结束余额")
    void releaseRemainingOnlyReleasesReservedWithContinuousLedgers() {
        prepareItems(50, 18, item(201L, 0, 7, RESERVED), item(202L, 1, 5, SETTLED),
                item(203L, 2, 9, RELEASED), item(204L, 3, 11, RESERVED));
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(items);
        when(accountMapper.release(ACCOUNT_ID, 7)).thenReturn(1);
        when(accountMapper.release(ACCOUNT_ID, 11)).thenReturn(1);

        service.releaseRemaining(ORDER_ID);

        verify(accountMapper).release(ACCOUNT_ID, 7);
        verify(accountMapper).release(ACCOUNT_ID, 11);
        verify(accountMapper, times(2)).release(anyLong(), anyInt());
        ArgumentCaptor<AiBillingItemDO> updates = ArgumentCaptor.forClass(AiBillingItemDO.class);
        verify(itemMapper, times(2)).updateById(updates.capture());
        assertEquals(List.of(201L, 204L), updates.getAllValues().stream().map(AiBillingItemDO::getId).toList());
        assertTrue(updates.getAllValues().stream().allMatch(value -> value.getStatus() == RELEASED));
        ArgumentCaptor<AiBillingLedgerDO> ledgers = ArgumentCaptor.forClass(AiBillingLedgerDO.class);
        verify(ledgerMapper, times(2)).insert(ledgers.capture());
        AiBillingLedgerDO first = ledgers.getAllValues().get(0);
        AiBillingLedgerDO second = ledgers.getAllValues().get(1);
        assertLedger(first, 201L, 40, 7, 50, 57, 18, 11);
        assertLedger(second, 204L, 40, 11, 57, 68, 11, 0);
        assertEquals(first.getAvailableAfter(), second.getAvailableBefore());
        assertEquals(first.getFrozenAfter(), second.getFrozenBefore());
        assertOrderUpdate(5, AiBillingOrderStatusEnum.SUCCESS.getStatus());
    }

    @Test
    @DisplayName("发放点数溢出时拒绝加点和流水，异常后恢复租户上下文")
    void grantOverflowIsRejectedAndTenantRestored() {
        TenantContextHolder.setIgnore(true);
        when(accountMapper.selectCurrentForUpdate()).thenAnswer(invocation -> {
            assertEquals(2L, TenantContextHolder.getTenantId());
            assertFalse(TenantContextHolder.isIgnore());
            return account(Integer.MAX_VALUE - 1, 7);
        });

        assertThrows(ArithmeticException.class, () -> service.grantPoints(2L, 2, "溢出发放"));

        verify(accountMapper).ensureAccount(2L);
        verify(accountMapper, never()).addPoints(anyLong(), anyInt());
        verifyNoInteractions(ledgerMapper, orderMapper, itemMapper);
        assertEquals(TENANT_ID, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    @DisplayName("正常发放流水可到整数上界，冻结余额不变且恢复原租户")
    void grantWritesLedgerAtIntegerBoundary() {
        when(accountMapper.selectCurrentForUpdate()).thenAnswer(invocation -> {
            assertEquals(2L, TenantContextHolder.getTenantId());
            return account(Integer.MAX_VALUE - 7, 3);
        });

        service.grantPoints(2L, 7, "正常发放");

        verify(accountMapper).ensureAccount(2L);
        verify(accountMapper).addPoints(ACCOUNT_ID, 7);
        AiBillingLedgerDO ledger = onlyLedger();
        assertEquals(ACCOUNT_ID, ledger.getAccountId());
        assertNull(ledger.getOrderId());
        assertNull(ledger.getItemId());
        assertEquals(10, ledger.getType());
        assertEquals(7, ledger.getPoints());
        assertEquals(Integer.MAX_VALUE - 7, ledger.getAvailableBefore());
        assertEquals(Integer.MAX_VALUE, ledger.getAvailableAfter());
        assertEquals(3, ledger.getFrozenBefore());
        assertEquals(3, ledger.getFrozenAfter());
        assertEquals("正常发放", ledger.getRemark());
        assertEquals(TENANT_ID, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("预占总价乘法溢出时不访问账户及订单")
    void reserveMultiplicationOverflowDoesNotWrite() {
        when(priceMapper.selectByImageSize("2K")).thenReturn(price(Integer.MAX_VALUE));

        assertThrows(ArithmeticException.class,
                () -> service.reserve(21L, 31L, 41L, "1:1", "2K", 2));

        verifyNoInteractions(accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("零或负子项数量在读取价格前拒绝")
    void reserveRejectsNonPositiveCount() {
        for (int count : new int[]{0, -1}) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.reserve(21L, 31L, 41L, "1:1", "2K", count));
        }
        verifyNoInteractions(priceMapper, accountMapper, orderMapper, itemMapper, ledgerMapper);
    }

    @Test
    @DisplayName("冻结不足导致结算失败时不更新子项、不写流水及订单")
    void failedSettlementDoesNotWrite() {
        prepareItems(50, 0, item(201L, 0, 7, RESERVED));
        when(accountMapper.settle(ACCOUNT_ID, 7)).thenReturn(0);

        assertThrows(IllegalStateException.class, () -> service.settleItem(ORDER_ID, 0));

        verify(itemMapper, never()).updateById(any(AiBillingItemDO.class));
        verifyNoInteractions(ledgerMapper, orderMapper);
    }

    @Test
    @DisplayName("冻结不足导致释放失败时不更新子项、不写流水及订单")
    void failedReleaseDoesNotWrite() {
        prepareItems(50, 0, item(201L, 0, 7, RESERVED));
        when(accountMapper.release(ACCOUNT_ID, 7)).thenReturn(0);

        assertThrows(IllegalStateException.class, () -> service.releaseItem(ORDER_ID, 0));

        verify(itemMapper, never()).updateById(any(AiBillingItemDO.class));
        verifyNoInteractions(ledgerMapper, orderMapper);
    }

    @Test
    @DisplayName("无剩余预占时批量释放不改账户和子项、不写流水")
    void releaseRemainingWithoutReservedDoesNotWriteLedger() {
        prepareItems(50, 0, item(201L, 0, 7, SETTLED), item(202L, 1, 11, RELEASED));
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(items);

        service.releaseRemaining(ORDER_ID);

        verify(accountMapper, never()).release(anyLong(), anyInt());
        verify(itemMapper, never()).updateById(any(AiBillingItemDO.class));
        verifyNoInteractions(ledgerMapper);
        // 当前实现仍刷新订单汇总，不把该刷新误判成新的扣费。
        assertOrderUpdate(7, AiBillingOrderStatusEnum.SUCCESS.getStatus());
    }

    private void prepareReserve(int points) {
        when(priceMapper.selectByImageSize("2K")).thenReturn(price(points));
        when(accountMapper.selectCurrentForUpdate()).thenReturn(account(100, 20));
        // SQL 更新不会修改此前查询得到的实体，不能在此同步修改账户快照。
        when(accountMapper.reserve(eq(ACCOUNT_ID), anyInt())).thenReturn(1);
    }

    private void prepareItems(int available, int frozen, AiBillingItemDO... values) {
        items.addAll(List.of(values));
        when(accountMapper.selectCurrentForUpdate()).thenReturn(account(available, frozen));
        when(itemMapper.selectOne(org.mockito.ArgumentMatchers.<Wrapper<AiBillingItemDO>>any()))
                .thenReturn(items.get(0));
        when(itemMapper.selectList(org.mockito.ArgumentMatchers.<SFunction<AiBillingItemDO, ?>>any(), eq(ORDER_ID)))
                .thenReturn(items);
        // 模拟子项状态持久化，使订单汇总读取到更新后的子项；账户更新仍不修改查询快照。
        when(itemMapper.updateById(any(AiBillingItemDO.class))).thenAnswer(invocation -> {
            AiBillingItemDO update = invocation.getArgument(0);
            items.stream().filter(value -> value.getId().equals(update.getId()))
                    .forEach(value -> value.setStatus(update.getStatus()));
            return 1;
        });
    }

    private void assertTerminalDoesNotWrite(int status, boolean settle) {
        prepareItems(50, 0, item(201L, 0, 7, status));
        if (settle) {
            service.settleItem(ORDER_ID, 0);
        } else {
            service.releaseItem(ORDER_ID, 0);
        }
        verify(accountMapper, never()).settle(anyLong(), anyInt());
        verify(accountMapper, never()).release(anyLong(), anyInt());
        verify(accountMapper, never()).reserve(anyLong(), anyInt());
        verify(accountMapper, never()).addPoints(anyLong(), anyInt());
        verify(itemMapper, never()).updateById(any(AiBillingItemDO.class));
        verifyNoInteractions(orderMapper, ledgerMapper);
    }

    private AiBillingOrderDO insertedOrder() {
        ArgumentCaptor<AiBillingOrderDO> captor = ArgumentCaptor.forClass(AiBillingOrderDO.class);
        verify(orderMapper).insert(captor.capture());
        return captor.getValue();
    }

    private AiBillingLedgerDO onlyLedger() {
        ArgumentCaptor<AiBillingLedgerDO> captor = ArgumentCaptor.forClass(AiBillingLedgerDO.class);
        verify(ledgerMapper).insert(captor.capture());
        assertNotNull(captor.getValue().getId());
        return captor.getValue();
    }

    private void assertItemUpdate(Long id, int status) {
        ArgumentCaptor<AiBillingItemDO> captor = ArgumentCaptor.forClass(AiBillingItemDO.class);
        verify(itemMapper).updateById(captor.capture());
        assertEquals(id, captor.getValue().getId());
        assertEquals(status, captor.getValue().getStatus());
    }

    private void assertOrderUpdate(int settledPoints, int status) {
        ArgumentCaptor<AiBillingOrderDO> captor = ArgumentCaptor.forClass(AiBillingOrderDO.class);
        verify(orderMapper).updateById(captor.capture());
        assertEquals(ORDER_ID, captor.getValue().getId());
        assertEquals(settledPoints, captor.getValue().getSettledPoints());
        assertEquals(status, captor.getValue().getStatus());
    }

    private void assertLedger(AiBillingLedgerDO ledger, Long itemId, int type, int points,
                              int availableBefore, int availableAfter, int frozenBefore, int frozenAfter) {
        assertNotNull(ledger.getId());
        assertEquals(ACCOUNT_ID, ledger.getAccountId());
        assertEquals(ORDER_ID, ledger.getOrderId());
        assertEquals(itemId, ledger.getItemId());
        assertEquals(type, ledger.getType());
        assertEquals(points, ledger.getPoints());
        assertEquals(availableBefore, ledger.getAvailableBefore());
        assertEquals(availableAfter, ledger.getAvailableAfter());
        assertEquals(frozenBefore, ledger.getFrozenBefore());
        assertEquals(frozenAfter, ledger.getFrozenAfter());
        assertNotNull(ledger.getRemark());
        assertFalse(ledger.getRemark().isBlank());
    }

    private AiBillingAccountDO account(int available, int frozen) {
        return new AiBillingAccountDO().setId(ACCOUNT_ID).setAvailablePoints(available).setFrozenPoints(frozen);
    }

    private AiBillingPriceDO price(int points) {
        return new AiBillingPriceDO().setId(1L).setImageSize("2K").setPoints(points);
    }

    private AiBillingItemDO item(Long id, int itemNo, int points, int status) {
        return new AiBillingItemDO().setId(id).setOrderId(ORDER_ID).setItemNo(itemNo)
                .setPoints(points).setStatus(status);
    }
}