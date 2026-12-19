package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderSettleMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ORDER_NOT_EXISTS;

/**
 * 低消补差怎么算（6.2）。只有这一处算，BarPayService 算应收、BarSettleService 记结清都问这里。
 *
 * 没搭过台的单：这张单定了低消、没免、合计（单上没退的酒的原价，送的不算，打折前；邻桌送的不算）不到低消，差多少补多少。
 *
 * 搭了台的（同一张桌上几拨客人各记各的单，2026-12-10 照 Gemini 验收第 7 项改的）：按整桌算。
 * - 低消是这一拨里定得最高的那个（一般只有主单开台时定了）；这一拨里有一张免了低消，整桌都免。
 * - 消费是这一拨所有单加起来的，已经结清离桌的子单也算。以前只看主单自己，整桌明明超了低消、主单结账还要补差。
 * - 没达标：差的那一截补在最后结的那一张上。这一拨里还有别的单没结，这一张先不补（返回 0）。
 * 已经结清的单：补了多少以结清那一刻记下的为准（bar_order_settle.min_diff），不重新算——同一拨后来的变化不能把它改掉。
 */
@Service
public class BarMinSpendService {

    /** 绑定在当前 Spring 事务上的已锁 sitId 集合键（随事务挂起/恢复自动隔离，兼容 REQUIRES_NEW） */
    private static final Object LOCKED_SITS_KEY = new Object();

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;

    /**
     * 锁单（含搭台整组串行锁）：
     * 1. 第一条 SQL 必须是 FOR UPDATE（严禁先做普通 selectById 提前建立 MySQL REPEATABLE READ 旧快照导致并发盲读）；
     * 2. 若该单属于搭台组（sitId != null），紧接着按 id 升序锁住同组其余订单，保证并发结清最后两单串行化不逃低消；
     *    极端同时撞锁由 MySQL 毫秒级检测回滚并经 @BarRetryOnDeadlock 自动重做，零漏低消且零快照陈旧。
     */
    public BarOrderDO lockOrderWithSit(Long id) {
        if (id == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        BarOrderDO locked = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getId, id).last("FOR UPDATE"));
        if (locked == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        Long sitId = locked.getSitId();
        if (sitId != null && !isSitLocked(sitId)) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getSitId, sitId)
                    .ne(BarOrderDO::getId, id)
                    .orderByAsc(BarOrderDO::getId)
                    .last("FOR UPDATE"));
            markSitLocked(sitId);
        }
        return locked;
    }

    @SuppressWarnings("unchecked")
    private void markSitLocked(Long sitId) {
        if (sitId == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        Set<Long> set = (Set<Long>) TransactionSynchronizationManager.getResource(LOCKED_SITS_KEY);
        if (set == null) {
            set = new HashSet<>();
            TransactionSynchronizationManager.bindResource(LOCKED_SITS_KEY, set);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (TransactionSynchronizationManager.hasResource(LOCKED_SITS_KEY)) {
                        TransactionSynchronizationManager.unbindResource(LOCKED_SITS_KEY);
                    }
                }
            });
        }
        set.add(sitId);
    }

    @SuppressWarnings("unchecked")
    private boolean isSitLocked(Long sitId) {
        if (sitId == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return false;
        }
        Set<Long> set = (Set<Long>) TransactionSynchronizationManager.getResource(LOCKED_SITS_KEY);
        return set != null && set.contains(sitId);
    }

    /** 这张单的低消补差。已结清的用结清时记下的，别的现算 */
    public int of(BarOrderDO order) {
        if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
            Integer settled = settledMinDiffOrNull(order.getId());
            if (settled != null) {
                return settled;
            }
        }
        return live(order);
    }

    /** 取已结清记录冻结的低消补差（仅看 TYPE_SETTLE，避免误取反结账冲红行）；因 lockOrderWithSit 首条 SQL 已串行锁同组兄弟单，普通读即可看到最新提交且不给 bar_order_settle 加间隙锁 */
    private Integer settledMinDiffOrNull(Long orderId) {
        BarOrderSettleDO last = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, orderId)
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .orderByDesc(BarOrderSettleDO::getId)
                .last("LIMIT 1"));
        return last == null ? null : nz(last.getMinDiff());
    }

    /** 现算：照这张单和同一拨别的单现在的样子 */
    public int live(BarOrderDO order) {
        boolean currentRead = isSitLocked(order.getSitId());
        List<BarOrderDO> others = sitting(order, currentRead);
        Map<Long, Integer> excl = excludedMinSpendMap(order, others);
        int min = nz(order.getMinSpend());
        boolean waived = Boolean.TRUE.equals(order.getMinWaived());
        int whole = spend(order, excl);
        int settledDiff = 0;
        for (BarOrderDO o : others) {
            min = Math.max(min, nz(o.getMinSpend()));
            waived = waived || Boolean.TRUE.equals(o.getMinWaived());
            whole += spend(o, excl);
            // 同组已有已结清子单冻结并实收了低消补差：反结另一单重结时必须扣减，严禁重复收取整桌低消
            if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                Integer d = settledMinDiffOrNull(o.getId());
                if (d != null) {
                    settledDiff += d;
                }
            }
        }
        if (min <= 0 || waived) {
            return 0;
        }
        // 这一拨里还有别的单未结（无论是否离桌/反结账中）：这张不是最后一张，先不补，避免双倍补低消
        boolean notLast = others.stream().anyMatch(o -> Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus()));
        return notLast ? 0 : Math.max(0, min - whole - settledDiff);
    }

    /** 1.0.4 #1：整组搭台实际还差多少低消（不因还有多张未结单而返回 0，供待清台看板与批量清台提前拦截未达低消的拼台已付单） */
    public int groupShortfall(BarOrderDO order) {
        if (order == null) {
            return 0;
        }
        boolean currentRead = isSitLocked(order.getSitId());
        List<BarOrderDO> others = sitting(order, currentRead);
        Map<Long, Integer> excl = excludedMinSpendMap(order, others);
        int min = nz(order.getMinSpend());
        boolean waived = Boolean.TRUE.equals(order.getMinWaived());
        int whole = spend(order, excl);
        int settledDiff = 0;
        for (BarOrderDO o : others) {
            min = Math.max(min, nz(o.getMinSpend()));
            waived = waived || Boolean.TRUE.equals(o.getMinWaived());
            whole += spend(o, excl);
            if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                Integer d = settledMinDiffOrNull(o.getId());
                if (d != null) {
                    settledDiff += d;
                }
            }
        }
        if (min <= 0 || waived) {
            return 0;
        }
        return Math.max(0, min - whole - settledDiff);
    }

    /** 整桌的低消和已消费（分）：{低消, 已消费}。桌台上的达标进度用它。没搭过台的就是这张单自己的 */
    public int[] table(BarOrderDO order) {
        List<BarOrderDO> others = sitting(order, false);
        Map<Long, Integer> excl = excludedMinSpendMap(order, others);
        int min = nz(order.getMinSpend());
        int whole = spend(order, excl);
        for (BarOrderDO o : others) {
            min = Math.max(min, nz(o.getMinSpend()));
            whole += spend(o, excl);
        }
        return new int[]{min, whole};
    }

    /** 同一拨里别的单（进行中的、结清了的；撤掉的、并走的不算）。没搭过台是空 */
    private List<BarOrderDO> sitting(BarOrderDO order, boolean currentRead) {
        if (order.getSitId() == null) {
            return List.of();
        }
        var qw = new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getSitId, order.getSitId()).ne(BarOrderDO::getId, order.getId())
                .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID);
        if (currentRead) {
            qw.orderByAsc(BarOrderDO::getId).last("FOR UPDATE");
        }
        return orderMapper.selectList(qw);
    }

    /** 1.0.5 Batch 1：单次 IN 查出整组订单中标记「不计入低消（countMinSpend=false）」的非邻桌赠酒明细金额，严防绕过低消 */
    private Map<Long, Integer> excludedMinSpendMap(BarOrderDO order, List<BarOrderDO> others) {
        List<Long> ids = new ArrayList<>(1 + others.size());
        if (order.getId() != null) {
            ids.add(order.getId());
        }
        for (BarOrderDO o : others) {
            if (o.getId() != null) {
                ids.add(o.getId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getAmount, BarOrderItemDO::getMemberPriceOff, BarOrderItemDO::getKind, BarOrderItemDO::getCrossFrom)
                .in(BarOrderItemDO::getOrderId, ids)
                .eq(BarOrderItemDO::getCountMinSpend, false));
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> map = new HashMap<>();
        for (BarOrderItemDO r : rows) {
            if (BarOrderItemDO.kindOf(r.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            if (r.getCrossFrom() != null && !r.getCrossFrom().isBlank()) {
                continue;
            }
            // 不计低消项净额 = 原额减其自身会员价优惠（避免与整单 memberPriceOff 双重扣减）
            int amt = Math.max(0, nz(r.getAmount()) - nz(r.getMemberPriceOff()));
            if (amt > 0) {
                map.merge(r.getOrderId(), amt, Integer::sum);
            }
        }
        return map;
    }

    /** 一张单算进低消的消费：合计减掉邻桌送的、3A 动态会员价优惠与不计入低消的商品（防 VIP 会员价白嫖包厢低消） */
    private static int spend(BarOrderDO o, Map<Long, Integer> excl) {
        int rawNonMin = o.getId() == null ? 0 : excl.getOrDefault(o.getId(), 0);
        int nonMin = Math.max(0, rawNonMin - nz(o.getSimRemovedNonMinSpend()));
        return Math.max(0, nz(o.getTotalAmount()) - nz(o.getMemberPriceOff()) - nz(o.getCrossAmount()) - nonMin);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

}
