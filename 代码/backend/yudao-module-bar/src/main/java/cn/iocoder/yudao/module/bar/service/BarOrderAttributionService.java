package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarDailyCloseMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderSettleMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundItemMapper;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.6.0 #17 独立服务：历史营业日消费日期判定 / 当前读防并发写偏斜 / 已结订单营销归属与下单人原子修改及业绩全链路同步。
 */
@Service
public class BarOrderAttributionService {

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarRefundItemMapper refundItemMapper;
    @Resource
    private BarDailyCloseMapper dailyCloseMapper;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @Lazy
    private BarDeptService deptService;
    @Resource
    @Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    @Lazy
    private BarPayService payService;
    @Resource
    @Lazy
    private BarOrderService orderService;
    @Resource
    private TransactionTemplate transactionTemplate;

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /** 1.6.0 #17（Carbon P0-1）：推导订单原始消费归属营业日（取当前未冲红结清周期内最早一条结清行的 bizDate，绝不被后续签单回款补记行洗白为今日） */
    public LocalDate orderConsumptionBizDate(BarOrderDO order, List<BarOrderSettleDO> allSettles) {
        if (allSettles != null && !allSettles.isEmpty()) {
            long lastReopenId = 0L;
            for (BarOrderSettleDO s : allSettles) {
                if (BarSettleService.isReopen(s) && s.getId() != null && s.getId() > lastReopenId) {
                    lastReopenId = s.getId();
                }
            }
            LocalDate earliestActive = null;
            for (BarOrderSettleDO s : allSettles) {
                if (BarSettleService.isSettle(s) && s.getId() != null && s.getId() > lastReopenId && s.getBizDate() != null) {
                    if (earliestActive == null || s.getBizDate().isBefore(earliestActive)) {
                        earliestActive = s.getBizDate();
                    }
                }
            }
            if (earliestActive != null) {
                return earliestActive;
            }
        }
        if (order != null && order.getClosedAt() != null) {
            return BarBizDayService.naturalDate(order.getClosedAt());
        }
        if (order != null && order.getOpenedAt() != null) {
            return BarBizDayService.naturalDate(order.getOpenedAt());
        }
        return null;
    }

    /** 1.6.0 #17（Carbon P0-1）：批量推导多笔订单原始消费营业日（1 次查询，零 N+1） */
    public Map<Long, LocalDate> consumptionBizDateMap(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<BarOrderSettleDO>> byOrder = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .in(BarOrderSettleDO::getOrderId, orderIds)
                        .orderByAsc(BarOrderSettleDO::getId))
                .stream().collect(Collectors.groupingBy(BarOrderSettleDO::getOrderId));
        Map<Long, LocalDate> out = new HashMap<>();
        byOrder.forEach((oid, list) -> {
            LocalDate d = orderConsumptionBizDate(null, list);
            if (d != null) {
                out.put(oid, d);
            }
        });
        return out;
    }

    /** 1.6.0 #17（L3 Carbon P0-1 / P1-1）：事务内以当前读 + bar_daily_close FOR SHARE 强制校验订单属当前未日结营业日 */
    public LocalDate requireMutableBizDayForOrder(BarOrderDO order, ErrorCode errCode) {
        if (order == null || order.getId() == null) {
            return null;
        }
        LocalDate orderBiz = orderConsumptionBizDate(order, settleService.listByOrder(order.getId()));
        if (orderBiz == null) {
            return null;
        }
        LocalDate today = bizDayService.todayCurrentRead();
        if (today != null && orderBiz.isBefore(today)) {
            throw exception(errCode);
        }
        BarDailyCloseDO closed = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .select(BarDailyCloseDO::getId)
                .eq(BarDailyCloseDO::getBizDate, orderBiz)
                .last("LIMIT 1 FOR SHARE"));
        if (closed != null) {
            throw exception(errCode);
        }
        return orderBiz;
    }

    /** 1.6.0 #17（Helium P1-A 修复）：纯只读无锁检查是否属历史营业日（不加任何 FOR SHARE 锁，用于事务外预判或 shiftLock.hold 前快速失败） */
    public boolean isHistoricalOrder(BarOrderDO order, BarOrderSettleDO latestSettle) {
        LocalDate orderBiz = (order != null && order.getId() != null)
                ? orderConsumptionBizDate(order, settleService.listByOrder(order.getId()))
                : (latestSettle != null && latestSettle.getBizDate() != null ? latestSettle.getBizDate() : null);
        LocalDate today = bizDayService.today();
        return orderBiz != null && today != null && orderBiz.isBefore(today);
    }

    /**
     * 1.6.0 #17（L3 双红队全量加固）：已结订单（含历史营业日/已日结）修改营销归属与下单人，全链路原子同步业绩与提成。
     * - 校验 owner / canAdmin + 非只读 + 非冻结 + view_dept_ids 部门隔离 + 排除禁提成部门；
     * - 改营销：同步 bar_order.staff_id、非跨桌/非例送 bar_order_item.ordered_by、全部 bar_order_settle（含历史 S1/V1 镜像防跨班负业绩与跨月双倍提成）及 bar_refund_item.ordered_by；
     * - 改下单人：同步非取消/非扫码自助 bar_order_batch.ordered_by（支持单轮 batchId 或整单），首轮非例送批次同步 order.openedBy 与全部 settle.openedBy。
     */
    public void updateOrderAttribution(Long orderId, boolean updateStaff, Long staffId,
                                       boolean updateOrderedBy, Long orderedBy, Long batchId) {
        if (orderId == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (!updateStaff && !updateOrderedBy) {
            throw invalidParamException("请选择要修改的营销或下单人");
        }
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly() || (!perms.isOwner() && !perms.isCanAdmin())) {
            throw exception(PERM_DENIED, "修改订单营销或下单人");
        }
        if (shopSettingService != null) {
            shopSettingService.requireNotFrozen();
        }
        Set<Long> allowedDeptUsers = perms.isOwner() ? null : deptService.allowedDeptUserIds(perms);
        if (updateStaff && staffId != null) {
            AdminUserDO targetStaff = staffService.getTenantUser(staffId);
            if (targetStaff == null || !CommonStatusEnum.ENABLE.getStatus().equals(targetStaff.getStatus())) {
                throw exception(ORDER_STAFF_INVALID);
            }
            if (deptService.commissionDisabledUserIds().contains(staffId)) {
                throw invalidParamException("该员工所属部门已关闭营销提成，不可设为营销归属");
            }
            if (allowedDeptUsers != null && !allowedDeptUsers.contains(staffId)) {
                throw exception(PERM_DENIED, "将营销归属划转至非管辖部门员工");
            }
        }
        if (updateOrderedBy) {
            if (orderedBy == null) {
                throw exception(ORDER_STAFF_INVALID);
            }
            AdminUserDO targetOrderer = staffService.getTenantUser(orderedBy);
            if (targetOrderer == null || !CommonStatusEnum.ENABLE.getStatus().equals(targetOrderer.getStatus())) {
                throw exception(ORDER_STAFF_INVALID);
            }
            if (allowedDeptUsers != null && !allowedDeptUsers.contains(orderedBy)) {
                throw exception(PERM_DENIED, "将下单人划转至非管辖部门员工");
            }
        }

        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            if (!Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
                throw exception(ORDER_NOT_SETTLED);
            }
            if (Integer.valueOf(2).equals(orderService.reserveKinds(List.of(orderId)).get(orderId))) {
                throw invalidParamException("没收定金单不支持修改营销或下单人");
            }
            List<BarOrderSettleDO> allSettles = settleService.listByOrder(orderId);
            Set<Long> reversedSettleIds = allSettles.stream()
                    .filter(BarSettleService::isReopen)
                    .map(BarOrderSettleDO::getRefId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            List<BarOrderSettleDO> activeSettles = allSettles.stream()
                    .filter(s -> BarSettleService.isSettle(s) && !reversedSettleIds.contains(s.getId()))
                    .toList();
            if (activeSettles.isEmpty()) {
                throw exception(ORDER_NOT_SETTLED);
            }
            BarOrderSettleDO latest = activeSettles.get(activeSettles.size() - 1);
            int refundedAfter = settleService.refundsAgainst(List.of(latest.getId())).getOrDefault(latest.getId(), 0);
            int voidedCredit = payService.voidedCreditOf(List.of(orderId)).getOrDefault(orderId, 0);
            boolean pureVoucherReleased = (latest.getPayAmount() == null || latest.getPayAmount() <= 0)
                    && nz(latest.getVoucherOff()) > 0 && nz(order.getVoucherDiscountAmount()) <= 0;
            boolean fullReversed = (nz(latest.getPayAmount()) > 0 && (refundedAfter + voidedCredit) >= nz(latest.getPayAmount()))
                    || pureVoucherReleased;
            if (fullReversed) {
                throw invalidParamException("已全退冲回的订单不可修改营销或下单人");
            }

            List<String> logParts = new ArrayList<>();

            if (updateStaff) {
                Long oldStaffId = order.getStaffId();
                if (allowedDeptUsers != null && (oldStaffId == null || !allowedDeptUsers.contains(oldStaffId))) {
                    throw exception(PERM_DENIED, "修改非管辖部门订单的营销归属");
                }
                boolean staffChanged = !Objects.equals(oldStaffId, staffId);
                List<BarOrderItemDO> orderItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, orderId));
                Set<Long> excludedItemIds = new HashSet<>();
                for (BarOrderItemDO it : orderItems) {
                    if (it != null && it.getId() != null
                            && (it.getCrossFrom() != null || Boolean.TRUE.equals(it.getOpenGift()))) {
                        excludedItemIds.add(it.getId());
                    }
                }
                LambdaUpdateWrapper<BarOrderDO> ordUpd = new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, orderId)
                        .set(BarOrderDO::getStaffId, staffId);
                if (staffChanged && staffId != null) {
                    ordUpd.set(BarOrderDO::getSelfOpened, false);
                }
                orderMapper.update(null, ordUpd);
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, orderId)
                        .isNull(BarOrderItemDO::getCrossFrom)
                        .and(w -> w.isNull(BarOrderItemDO::getOpenGift).or().eq(BarOrderItemDO::getOpenGift, false))
                        .set(BarOrderItemDO::getOrderedBy, staffId));
                for (BarOrderSettleDO s : allSettles) {
                    List<BarOrderSettleDO.Item> sItems = s.getItems();
                    if (sItems == null || sItems.isEmpty()) {
                        continue;
                    }
                    boolean itemsChanged = false;
                    for (BarOrderSettleDO.Item si : sItems) {
                        if (si == null) continue;
                        if (si.getItemId() != null && excludedItemIds.contains(si.getItemId())) {
                            continue;
                        }
                        if (!Objects.equals(si.getOrderedBy(), staffId)) {
                            si.setOrderedBy(staffId);
                            itemsChanged = true;
                        }
                    }
                    if (itemsChanged) {
                        BarOrderSettleDO upd = new BarOrderSettleDO();
                        upd.setId(s.getId());
                        upd.setItems(sItems);
                        settleMapper.updateById(upd);
                    }
                }
                LambdaUpdateWrapper<BarRefundItemDO> riUpd = new LambdaUpdateWrapper<BarRefundItemDO>()
                        .eq(BarRefundItemDO::getOrderId, orderId)
                        .set(BarRefundItemDO::getOrderedBy, staffId);
                if (!excludedItemIds.isEmpty()) {
                    riUpd.notIn(BarRefundItemDO::getItemId, excludedItemIds);
                }
                refundItemMapper.update(null, riUpd);
                if (staffChanged) {
                    String oldStaffName = oldStaffId == null ? "自来客" : staffNameService.getNickname(oldStaffId);
                    String newStaffName = staffId == null ? "自来客" : staffNameService.getNickname(staffId);
                    logParts.add("营销：" + oldStaffName + " → " + newStaffName);
                }
            }

            if (updateOrderedBy) {
                List<BarOrderBatchDO> allBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getOrderId, orderId)
                        .orderByAsc(BarOrderBatchDO::getBatchNo)
                        .orderByAsc(BarOrderBatchDO::getId));
                List<BarOrderBatchDO> eligible = allBatches.stream()
                        .filter(b -> !Boolean.TRUE.equals(b.getPrepayCanceled()) && !Boolean.TRUE.equals(b.getSelfOrder()))
                        .toList();
                Long firstRealBatchId = eligible.stream()
                        .filter(b -> !"开台例送".equals(b.getRemark()))
                        .map(BarOrderBatchDO::getId).findFirst()
                        .orElse(eligible.isEmpty() ? null : eligible.get(0).getId());
                if (batchId != null) {
                    BarOrderBatchDO targetBatch = allBatches.stream()
                            .filter(b -> batchId.equals(b.getId()))
                            .findFirst().orElse(null);
                    if (targetBatch == null) {
                        throw exception(ORDER_NOT_EXISTS);
                    }
                    if (Boolean.TRUE.equals(targetBatch.getPrepayCanceled())) {
                        throw invalidParamException("已取消的未结批次不可修改下单人");
                    }
                    if (Boolean.TRUE.equals(targetBatch.getSelfOrder())) {
                        throw invalidParamException("客人扫码自助下单批次不可修改下单人");
                    }
                    Long oldOrderer = targetBatch.getOrderedBy();
                    if (allowedDeptUsers != null && (oldOrderer == null || !allowedDeptUsers.contains(oldOrderer))) {
                        throw exception(PERM_DENIED, "修改非管辖部门员工的下单批次");
                    }
                    if (!Objects.equals(oldOrderer, orderedBy)) {
                        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                                .eq(BarOrderBatchDO::getId, targetBatch.getId())
                                .eq(BarOrderBatchDO::getOrderId, orderId)
                                .set(BarOrderBatchDO::getOrderedBy, orderedBy));
                        if (Objects.equals(targetBatch.getId(), firstRealBatchId)) {
                            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                                    .eq(BarOrderDO::getId, orderId)
                                    .set(BarOrderDO::getOpenedBy, orderedBy));
                            for (BarOrderSettleDO s : allSettles) {
                                settleMapper.update(null, new LambdaUpdateWrapper<BarOrderSettleDO>()
                                        .eq(BarOrderSettleDO::getId, s.getId())
                                        .set(BarOrderSettleDO::getOpenedBy, orderedBy));
                            }
                        }
                        String oldNm = oldOrderer == null ? "未指定" : staffNameService.getNickname(oldOrderer);
                        String newNm = staffNameService.getNickname(orderedBy);
                        logParts.add("第" + nz(targetBatch.getBatchNo()) + "轮下单人：" + oldNm + " → " + newNm);
                    }
                } else {
                    if (eligible.isEmpty()) {
                        throw invalidParamException("该订单均为客人扫码自助下单，无员工点单批次可修改下单人");
                    }
                    if (allowedDeptUsers != null && eligible.stream().anyMatch(b -> b.getOrderedBy() == null || !allowedDeptUsers.contains(b.getOrderedBy()))) {
                        throw exception(PERM_DENIED, "修改非管辖部门员工的下单批次");
                    }
                    Long oldOpenedBy = order.getOpenedBy();
                    boolean anyBatchChanged = eligible.stream().anyMatch(b -> !Objects.equals(b.getOrderedBy(), orderedBy));
                    List<Long> eligibleIds = eligible.stream().map(BarOrderBatchDO::getId).toList();
                    batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                            .in(BarOrderBatchDO::getId, eligibleIds)
                            .eq(BarOrderBatchDO::getOrderId, orderId)
                            .set(BarOrderBatchDO::getOrderedBy, orderedBy));
                    orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, orderId)
                            .set(BarOrderDO::getOpenedBy, orderedBy));
                    for (BarOrderSettleDO s : allSettles) {
                        settleMapper.update(null, new LambdaUpdateWrapper<BarOrderSettleDO>()
                                .eq(BarOrderSettleDO::getId, s.getId())
                                .set(BarOrderSettleDO::getOpenedBy, orderedBy));
                    }
                    if (!Objects.equals(oldOpenedBy, orderedBy) || anyBatchChanged) {
                        String oldNm = oldOpenedBy == null ? "未指定" : staffNameService.getNickname(oldOpenedBy);
                        String newNm = staffNameService.getNickname(orderedBy);
                        logParts.add("整单下单人(" + eligibleIds.size() + "轮)：" + oldNm + " → " + newNm);
                    }
                }
            }

            if (!logParts.isEmpty()) {
                LocalDate bDate = orderConsumptionBizDate(order, allSettles);
                opLogService.record(BarStaffOpLogDO.ACT_OPEN, orderId,
                        "改已结单#" + String.format("%05d", orderId % 100000)
                                + "（" + (order.getTableNo() == null ? "" : order.getTableNo())
                                + (bDate != null ? (" · " + bDate) : "") + "）"
                                + String.join("；", logParts));
            }
        });
    }
}
