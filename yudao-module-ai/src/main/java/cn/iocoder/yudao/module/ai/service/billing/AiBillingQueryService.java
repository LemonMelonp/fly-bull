package cn.iocoder.yudao.module.ai.service.billing;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingRecordPageReqVO;
import cn.iocoder.yudao.module.ai.controller.admin.billing.vo.AiBillingReconciliationRespVO;
import cn.iocoder.yudao.module.ai.dal.dataobject.billing.*;
import cn.iocoder.yudao.module.ai.dal.mysql.billing.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 只读计费查询，不调用写服务、不加行锁、不创建账户、不补写历史流水。
 * 对账时间按 createTime、id 排序；时间边界均为左闭右开。
 * 为不修改 Mapper，历史完整性在内存核验：订单、子项、截至期末流水各最多20000条。
 * 每次查询最多读取上限加一条，超限整体拒绝；缩短区间不能绕过历史完整性上限。
 * 历史子项状态不可追溯：updateTime >= end 的子项只检查已有终态流水，不推断过去状态。
 * 数据按现有 Mapper 的逻辑删除规则读取；已物理删除或逻辑删除的数据无法作为历史凭证恢复。
 */
@Service
public class AiBillingQueryService {

    private static final int HISTORY_LIMIT = 20_000;
    private static final String HISTORY_SQL_LIMIT = "LIMIT 20001";

    @Resource
    private AiBillingAccountMapper accountMapper;
    @Resource
    private AiBillingOrderMapper orderMapper;
    @Resource
    private AiBillingItemMapper itemMapper;
    @Resource
    private AiBillingLedgerMapper ledgerMapper;
    @Resource
    private SecurityFrameworkService securityFrameworkService;

    public PageResult<AiBillingOrderDO> getOrderPage(AiBillingRecordPageReqVO req) {
        authorize(req.getTenantId(), "ai:billing:order-query");
        validatePage(req);
        return inTenant(req.getTenantId(), () -> orderMapper.selectPage(req,
                new LambdaQueryWrapper<AiBillingOrderDO>()
                        .eq(AiBillingOrderDO::getTenantId, req.getTenantId())
                        .eq(req.getStatus() != null, AiBillingOrderDO::getStatus, req.getStatus())
                        .eq(req.getImageId() != null, AiBillingOrderDO::getImageId, req.getImageId())
                        .eq(req.getOrderId() != null, AiBillingOrderDO::getId, req.getOrderId())
                        .ge(req.getBeginTime() != null, AiBillingOrderDO::getCreateTime, req.getBeginTime())
                        .lt(req.getEndTime() != null, AiBillingOrderDO::getCreateTime, req.getEndTime())
                        .orderByDesc(AiBillingOrderDO::getId)));
    }

    public PageResult<AiBillingLedgerDO> getLedgerPage(AiBillingRecordPageReqVO req) {
        authorize(req.getTenantId(), "ai:billing:ledger-query");
        validatePage(req);
        return inTenant(req.getTenantId(), () -> {
            LambdaQueryWrapper<AiBillingLedgerDO> query = new LambdaQueryWrapper<AiBillingLedgerDO>()
                    .eq(AiBillingLedgerDO::getTenantId, req.getTenantId())
                    .eq(req.getType() != null, AiBillingLedgerDO::getType, req.getType())
                    .eq(req.getOrderId() != null, AiBillingLedgerDO::getOrderId, req.getOrderId())
                    .ge(req.getBeginTime() != null, AiBillingLedgerDO::getCreateTime, req.getBeginTime())
                    .lt(req.getEndTime() != null, AiBillingLedgerDO::getCreateTime, req.getEndTime());
            if (req.getImageId() != null) {
                // 仅插入服务端 Long 值，子查询同时显式约束租户及逻辑删除。
                query.inSql(AiBillingLedgerDO::getOrderId, "SELECT id FROM ai_billing_order WHERE tenant_id = "
                        + req.getTenantId() + " AND image_id = " + req.getImageId() + " AND deleted = 0");
            }
            return ledgerMapper.selectPage(req, query.orderByDesc(AiBillingLedgerDO::getId));
        });
    }

    /** 独立只读事务，避免加入外层低隔离事务；所有查询均为普通一致性读。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public AiBillingReconciliationRespVO reconcile(AiBillingRecordPageReqVO req) {
        authorize(req.getTenantId(), "ai:billing:reconcile");
        validatePage(req);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime begin = req.getBeginTime() != null ? req.getBeginTime()
                : now.toLocalDate().withDayOfMonth(1).atStartOfDay();
        LocalDateTime end = req.getEndTime() != null ? req.getEndTime() : now;
        if (!begin.isBefore(end) || Duration.between(begin, end).compareTo(Duration.ofDays(366)) > 0) {
            throw invalidParamException("对账开始时间必须早于结束时间，且区间不得超过366天");
        }
        return inTenant(req.getTenantId(), () -> reconcileSnapshot(req.getTenantId(), begin, end));
    }

    private AiBillingReconciliationRespVO reconcileSnapshot(Long tenantId, LocalDateTime begin, LocalDateTime end) {
        AiBillingAccountDO account = accountMapper.selectOne(new LambdaQueryWrapper<AiBillingAccountDO>()
                .eq(AiBillingAccountDO::getTenantId, tenantId));
        if (account == null || account.getAvailablePoints() == null || account.getFrozenPoints() == null) {
            throw invalidParamException("租户计费账户不存在或余额为空，无法对账");
        }
        long[] current = {account.getAvailablePoints().longValue(), account.getFrozenPoints().longValue()};
        long[] opening = boundary(tenantId, begin, current);
        long[] closing = boundary(tenantId, end, current);
        List<AiBillingLedgerDO> history = bounded(ledgerMapper.selectList(new LambdaQueryWrapper<AiBillingLedgerDO>()
                .eq(AiBillingLedgerDO::getTenantId, tenantId).lt(AiBillingLedgerDO::getCreateTime, end)
                .orderByAsc(AiBillingLedgerDO::getCreateTime, AiBillingLedgerDO::getId)
                .last(HISTORY_SQL_LIMIT)), "历史流水");
        List<AiBillingOrderDO> orders = bounded(orderMapper.selectList(new LambdaQueryWrapper<AiBillingOrderDO>()
                .eq(AiBillingOrderDO::getTenantId, tenantId).lt(AiBillingOrderDO::getCreateTime, end)
                .last(HISTORY_SQL_LIMIT)), "历史订单");
        List<AiBillingItemDO> items = bounded(itemMapper.selectList(new LambdaQueryWrapper<AiBillingItemDO>()
                .eq(AiBillingItemDO::getTenantId, tenantId).lt(AiBillingItemDO::getCreateTime, end)
                .last(HISTORY_SQL_LIMIT)), "历史子项");

        AiBillingReconciliationRespVO result = new AiBillingReconciliationRespVO();
        result.setBeginTime(begin);
        result.setEndTime(end);
        result.setOpeningAvailable(opening[0]);
        result.setOpeningFrozen(opening[1]);
        result.setClosingAvailable(closing[0]);
        result.setClosingFrozen(closing[1]);
        result.setCurrentAvailable(current[0]);
        result.setCurrentFrozen(current[1]);
        long available = opening[0], frozen = opening[1], broken = 0;
        for (AiBillingLedgerDO ledger : history) {
            if (ledger.getCreateTime().isBefore(begin)) {
                continue;
            }
            long points = ledger.getPoints() == null ? 0 : ledger.getPoints().longValue();
            int type = ledger.getType() == null ? -1 : ledger.getType();
            long deltaAvailable = 0, deltaFrozen = 0;
            switch (type) {
                case 10:
                    result.setGrantedPoints(result.getGrantedPoints() + points);
                    deltaAvailable = points;
                    break;
                case 20:
                    result.setReservedPoints(result.getReservedPoints() + points);
                    deltaAvailable = -points;
                    deltaFrozen = points;
                    break;
                case 30:
                    result.setSettledPoints(result.getSettledPoints() + points);
                    deltaFrozen = -points;
                    break;
                case 40:
                    result.setReleasedPoints(result.getReleasedPoints() + points);
                    deltaAvailable = points;
                    deltaFrozen = -points;
                    break;
                default:
                    break;
            }
            boolean valid = points > 0 && (type == 10 || type == 20 || type == 30 || type == 40)
                    && Objects.equals(account.getId(), ledger.getAccountId()) && balancesPresent(ledger)
                    && ledger.getAvailableBefore() >= 0 && ledger.getAvailableAfter() >= 0
                    && ledger.getFrozenBefore() >= 0 && ledger.getFrozenAfter() >= 0
                    && ledger.getAvailableBefore().longValue() == available
                    && ledger.getFrozenBefore().longValue() == frozen
                    && ledger.getAvailableAfter().longValue() - ledger.getAvailableBefore().longValue() == deltaAvailable
                    && ledger.getFrozenAfter().longValue() - ledger.getFrozenBefore().longValue() == deltaFrozen;
            if (!valid) {
                broken++;
            }
            // 空快照不能当零余额；保留上一余额，并将该条计为异常继续核验。
            if (ledger.getAvailableAfter() != null) {
                available = ledger.getAvailableAfter().longValue();
            }
            if (ledger.getFrozenAfter() != null) {
                frozen = ledger.getFrozenAfter().longValue();
            }
        }
        if (available != closing[0] || frozen != closing[1]) {
            broken++;
        }
        List<AiBillingLedgerDO> latest = ledgerMapper.selectList(new LambdaQueryWrapper<AiBillingLedgerDO>()
                .eq(AiBillingLedgerDO::getTenantId, tenantId)
                .orderByDesc(AiBillingLedgerDO::getCreateTime, AiBillingLedgerDO::getId).last("LIMIT 1"));
        if (!latest.isEmpty()) {
            AiBillingLedgerDO last = latest.get(0);
            if (!balancesPresent(last) || last.getAvailableAfter().longValue() != current[0]
                    || last.getFrozenAfter().longValue() != current[1]) {
                broken++;
            }
        } else if (current[0] != 0 || current[1] != 0) {
            // 无任何流水的非零账户缺少可核实的期初来源，不能自动判定平账。
            broken++;
        }
        result.setBrokenLedgerCount(broken);
        result.setExpectedAvailable(opening[0] + result.getGrantedPoints() - result.getReservedPoints() + result.getReleasedPoints());
        result.setExpectedFrozen(opening[1] + result.getReservedPoints() - result.getSettledPoints() - result.getReleasedPoints());
        result.setAvailableDifference(closing[0] - result.getExpectedAvailable());
        result.setFrozenDifference(closing[1] - result.getExpectedFrozen());
        List<Map<String, Object>> sums = itemMapper.selectMaps(new QueryWrapper<AiBillingItemDO>()
                .select("COALESCE(SUM(points), 0) AS pending_points")
                .eq("tenant_id", tenantId).eq("status", 10));
        Object pending = sums.get(0).values().iterator().next();
        result.setPendingItemPoints(((Number) pending).longValue());
        result.setPendingDifference(current[1] - result.getPendingItemPoints());
        result.setMissingOrderCount(checkOrders(orders, items, history, end, account.getId()));
        result.setBalanced(result.getAvailableDifference() == 0 && result.getFrozenDifference() == 0
                && result.getPendingDifference() == 0 && result.getMissingOrderCount() == 0 && broken == 0);
        return result;
    }

    /** 每个异常订单仅计一次；孤立子项或流水使用其订单编号，无订单编号共计一项。 */
    private long checkOrders(List<AiBillingOrderDO> orders, List<AiBillingItemDO> items,
                             List<AiBillingLedgerDO> history, LocalDateTime end, Long accountId) {
        Map<Long, AiBillingOrderDO> orderMap = orders.stream()
                .collect(Collectors.toMap(AiBillingOrderDO::getId, value -> value));
        Map<Long, AiBillingItemDO> itemMap = items.stream()
                .collect(Collectors.toMap(AiBillingItemDO::getId, value -> value));
        Map<Long, List<AiBillingLedgerDO>> reserves = new HashMap<>();
        Map<Long, List<AiBillingLedgerDO>> terminals = new HashMap<>();
        Set<Long> badOrders = new HashSet<>();
        for (AiBillingLedgerDO ledger : history) {
            Integer type = ledger.getType();
            if (Objects.equals(type, 20)) {
                reserves.computeIfAbsent(ledger.getOrderId(), key -> new ArrayList<>()).add(ledger);
                AiBillingOrderDO order = orderMap.get(ledger.getOrderId());
                if (order == null || ledger.getItemId() != null || !Objects.equals(accountId, ledger.getAccountId())
                        || ledger.getCreateTime().isBefore(order.getCreateTime())) {
                    badOrders.add(ledger.getOrderId());
                }
            } else if (Objects.equals(type, 30) || Objects.equals(type, 40)) {
                terminals.computeIfAbsent(ledger.getItemId(), key -> new ArrayList<>()).add(ledger);
                AiBillingItemDO item = itemMap.get(ledger.getItemId());
                if (item == null || !Objects.equals(item.getOrderId(), ledger.getOrderId())
                        || !orderMap.containsKey(ledger.getOrderId()) || !Objects.equals(accountId, ledger.getAccountId())
                        || !positiveEqual(ledger.getPoints(), item.getPoints())
                        || ledger.getCreateTime().isBefore(item.getCreateTime())) {
                    badOrders.add(ledger.getOrderId());
                    if (item != null) {
                        badOrders.add(item.getOrderId());
                    }
                }
            }
        }
        for (AiBillingOrderDO order : orders) {
            List<AiBillingLedgerDO> records = reserves.getOrDefault(order.getId(), Collections.emptyList());
            if (records.size() != 1 || !positiveEqual(records.get(0).getPoints(), order.getReservedPoints())) {
                badOrders.add(order.getId());
            }
        }
        for (AiBillingItemDO item : items) {
            List<AiBillingLedgerDO> records = terminals.getOrDefault(item.getId(), Collections.emptyList());
            if (!orderMap.containsKey(item.getOrderId()) || records.size() > 1) {
                badOrders.add(item.getOrderId());
            }
            // 只能在状态更新时间严格早于期末时，使用当前状态判断期末终态。
            // 更新时间为空时无法证明状态属于历史，保守跳过状态推断，但金额、重复检查不跳过。
            if (item.getUpdateTime() != null && item.getUpdateTime().isBefore(end)) {
                Integer expectedType = null;
                if (Objects.equals(item.getStatus(), 20)) expectedType = 30;
                if (Objects.equals(item.getStatus(), 30)) expectedType = 40;
                if (expectedType != null) {
                    if (records.size() != 1 || !Objects.equals(records.get(0).getType(), expectedType)
                            || !positiveEqual(records.get(0).getPoints(), item.getPoints())) {
                        badOrders.add(item.getOrderId());
                    }
                } else if (!Objects.equals(item.getStatus(), 10) || !records.isEmpty()) {
                    badOrders.add(item.getOrderId());
                }
            }
        }
        return badOrders.size();
    }

    private boolean positiveEqual(Integer actual, Integer expected) {
        return actual != null && actual > 0 && actual.equals(expected);
    }

    private boolean balancesPresent(AiBillingLedgerDO ledger) {
        return ledger.getAvailableBefore() != null && ledger.getAvailableAfter() != null
                && ledger.getFrozenBefore() != null && ledger.getFrozenAfter() != null;
    }

    /** 边界前最后流水 after；不存在则取边界及之后第一条 before；全无流水取当前余额。 */
    private long[] boundary(Long tenantId, LocalDateTime time, long[] current) {
        List<AiBillingLedgerDO> previous = ledgerMapper.selectList(new LambdaQueryWrapper<AiBillingLedgerDO>()
                .eq(AiBillingLedgerDO::getTenantId, tenantId).lt(AiBillingLedgerDO::getCreateTime, time)
                .orderByDesc(AiBillingLedgerDO::getCreateTime, AiBillingLedgerDO::getId).last("LIMIT 1"));
        if (!previous.isEmpty()) {
            AiBillingLedgerDO ledger = previous.get(0);
            return requiredBalance(ledger.getAvailableAfter(), ledger.getFrozenAfter());
        }
        List<AiBillingLedgerDO> next = ledgerMapper.selectList(new LambdaQueryWrapper<AiBillingLedgerDO>()
                .eq(AiBillingLedgerDO::getTenantId, tenantId).ge(AiBillingLedgerDO::getCreateTime, time)
                .orderByAsc(AiBillingLedgerDO::getCreateTime, AiBillingLedgerDO::getId).last("LIMIT 1"));
        if (!next.isEmpty()) {
            AiBillingLedgerDO ledger = next.get(0);
            return requiredBalance(ledger.getAvailableBefore(), ledger.getFrozenBefore());
        }
        return current.clone();
    }

    private long[] requiredBalance(Integer available, Integer frozen) {
        if (available == null || frozen == null) {
            throw invalidParamException("边界流水余额为空，无法可靠计算对账余额，请人工检查");
        }
        return new long[]{available.longValue(), frozen.longValue()};
    }

    private <T> List<T> bounded(List<T> rows, String name) {
        if (rows.size() > HISTORY_LIMIT) {
            throw invalidParamException("{}超过安全上限{}条，本次对账已拒绝，请使用离线审计，不能截断数据对账", name, HISTORY_LIMIT);
        }
        return rows;
    }

    private void validatePage(AiBillingRecordPageReqVO req) {
        if (req.getPageSize() == null || req.getPageSize() < 1 || req.getPageSize() > 200
                || req.getPageNo() == null || req.getPageNo() < 1) {
            throw invalidParamException("页码必须大于0，每页条数必须为1至200，禁止不分页查询");
        }
        if (req.getBeginTime() != null && req.getEndTime() != null
                && !req.getBeginTime().isBefore(req.getEndTime())) {
            throw invalidParamException("开始时间必须早于结束时间");
        }
    }

    private void authorize(Long tenantId, String permission) {
        if (tenantId == null || tenantId < 0) {
            throw invalidParamException("必须显式指定合法租户编号");
        }
        if (!securityFrameworkService.hasPermission(permission)) {
            throw new AccessDeniedException("无计费查询权限");
        }
        if (!Objects.equals(TenantContextHolder.getTenantId(), tenantId)
                && !securityFrameworkService.hasPermission("system:tenant:query")) {
            throw new AccessDeniedException("跨租户计费查询需要租户管理查询权限");
        }
    }

    private <T> T inTenant(Long tenantId, Supplier<T> supplier) {
        // 使用 Runnable 重载，避免 Callable 重载把业务异常包装成通用 RuntimeException。
        AtomicReference<T> result = new AtomicReference<>();
        TenantUtils.execute(tenantId, (Runnable) () -> result.set(supplier.get()));
        return result.get();
    }
}