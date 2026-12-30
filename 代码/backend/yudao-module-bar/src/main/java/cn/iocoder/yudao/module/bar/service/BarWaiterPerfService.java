package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 1.3.0 Slice 4（K3 / Helium P0-4）：服务员点单业绩与阶梯提成独立核算引擎。
 *
 * 严格双轨隔离（不干扰营销业绩 BarTeamRankService 与月度营销提成表 BarPerfService.sheet/myLines/rowPays）：
 * 1. 业绩归属严格按实际点单人 batch.orderedBy（跳过客人自助 selfOrder 与预付未付/已取消批次）；
 * 2. 已结清订单按结清营业日 settle.bizDate 落入查询区间，签单未回款（creditPending=true）彻底隔离不计入，回款当日补记；
 *    在桌未结订单（含反结账中及签单回款后再反结账）按 batch.bizDate 落入查询区间，仅按有效批次金额实时分摊整单折扣/减免/抹零；
 * 3. 已结清订单严格接入 K1 支付方式业绩占比扣减（BarEffectivePerf：M不_left = replay.nocommLeft()，deduct = max(0, M不 - P不)），
 *    会员卡默认 0% 与自定义低占比支付方式绝不重复计提；点单可计提状态优先取结清快照 sItem.countOrderPerf（与营销开关彻底独立）；
 * 4. 严格遵守规则版本时间线 effectiveFrom：首次初始化选「仅新单」时初始化前已结旧单不倒算阶梯与固定提成；
 *    查询已封账历史区间按截止营业日规则版本匹配阶梯，修改阶梯永不倒算历史旧账；
 * 5. 全额累进 + 单品计入且叠加（K3）：仅服务员可计提商品有效业绩计入阶梯基数并叠加单品固定提成（mode=1；兼容 mode=2 只读不崩），
 *    混合按杯退+部分补偿退按精确整杯价值判定并防 long 溢出；店主只算业绩不算提成。
 */
@Service
public class BarWaiterPerfService {

    /** 批量 IN / selectBatchIds 分片大小，防止 366 天大区间超 MySQL 占位符上限 */
    private static final int CHUNK_SIZE = 500;

    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarCommissionRuleMapper ruleMapper;
    @Resource
    private BarShareService shareService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;

    /**
     * 计算指定营业日区间 [from, to] 内每位服务员的点单业绩、命中阶梯比例、业绩提成、单品固定提成与总提成。
     * 所有金额均以整数「分」计算（long 累计防大区间溢出）。
     */
    public Summary summarize(DateRange range) {
        return compute(range, null).summary;
    }

    /**
     * 1.3.0 Slice 5B（#7 下钻）：按与 summarize 完全一致的口径，返回指定服务员在区间 [from, to] 的汇总行、生效阶梯及逐行点单商品明细。
     * 保证详情中所有明细的 netAmount / commissionableAmount / nonCommissionableAmount / fixedCommission 加总与列表 0 分误差。
     */
    public DetailResult detail(DateRange range, Long staffId) {
        return compute(range, staffId);
    }

    private DetailResult compute(DateRange range, Long detailStaffId) {
        Summary out = new Summary();
        out.setFromDate(range.from().toString());
        out.setToDate(range.to().toString());
        List<DetailItem> detailItems = detailStaffId != null ? new ArrayList<>() : null;

        boolean perfOn = moduleService.isOn(BarModules.PERF);
        List<BarCommissionRuleDO> allRules = perfOn
                ? ruleMapper.selectList(new LambdaQueryWrapperX<BarCommissionRuleDO>().orderByAsc(BarCommissionRuleDO::getId))
                : List.of();
        boolean hasAnyRule = perfOn && !allRules.isEmpty();
        LocalDate today = bizDayService.today();
        LocalDateTime now = LocalDateTime.now();

        Map<Long, BarProductDO> prodById = productMapper.selectList().stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));

        // 1) Set A：结清营业日落入区间、已实结（非签单未回款）且未被任何反结账冲掉的有效结清记录
        List<BarOrderSettleDO> rangeSettles = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .ge(BarOrderSettleDO::getBizDate, range.from())
                .le(BarOrderSettleDO::getBizDate, range.to())
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .eq(BarOrderSettleDO::getCreditPending, false)
                .orderByAsc(BarOrderSettleDO::getId));
        Set<Long> rangeSettleIds = rangeSettles.stream().map(BarOrderSettleDO::getId).collect(Collectors.toSet());
        Set<Long> reversedRangeSettleIds = new HashSet<>();
        for (List<Long> chunk : chunks(rangeSettleIds)) {
            settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                            .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_REOPEN)
                            .in(BarOrderSettleDO::getRefId, chunk))
                    .stream().map(BarOrderSettleDO::getRefId).filter(Objects::nonNull)
                    .forEach(reversedRangeSettleIds::add);
        }
        Map<Long, BarOrderSettleDO> settledInRangeByOrder = new LinkedHashMap<>();
        for (BarOrderSettleDO s : rangeSettles) {
            if (!reversedRangeSettleIds.contains(s.getId())) {
                settledInRangeByOrder.put(s.getOrderId(), s);
            }
        }

        // 2) Set B：区间内下单批次，筛出当前未结清（无有效结清记录且未取消）的在桌订单
        List<BarOrderBatchDO> rangeBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .between(BarOrderBatchDO::getBizDate, range.from(), range.to()));
        Map<Long, BarOrderBatchDO> validRangeBatchById = new HashMap<>();
        Set<Long> candidateOpenOrderIds = new HashSet<>();
        for (BarOrderBatchDO b : rangeBatches) {
            if (Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                continue;
            }
            validRangeBatchById.put(b.getId(), b);
            if (b.getOrderId() != null && !settledInRangeByOrder.containsKey(b.getOrderId())) {
                candidateOpenOrderIds.add(b.getOrderId());
            }
        }

        Map<Long, BarOrderDO> openOrders = new HashMap<>();
        if (!candidateOpenOrderIds.isEmpty()) {
            Map<Long, BarOrderDO> candMap = new HashMap<>();
            for (List<Long> chunk : chunks(candidateOpenOrderIds)) {
                orderMapper.selectBatchIds(chunk).stream()
                        .filter(o -> o != null && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus()))
                        .forEach(o -> candMap.putIfAbsent(o.getId(), o));
            }
            if (!candMap.isEmpty()) {
                // 检查候选订单是否存在未冲掉的结清记录（签单未回款或结清日在其他日期）
                List<BarOrderSettleDO> otherSettles = new ArrayList<>();
                for (List<Long> chunk : chunks(candMap.keySet())) {
                    otherSettles.addAll(settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                            .in(BarOrderSettleDO::getOrderId, chunk)
                            .orderByAsc(BarOrderSettleDO::getId)));
                }
                Set<Long> otherReversed = otherSettles.stream()
                        .filter(BarSettleService::isReopen)
                        .map(BarOrderSettleDO::getRefId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                Set<Long> hasActiveSettle = new HashSet<>();
                for (BarOrderSettleDO s : otherSettles) {
                    if (BarSettleService.isSettle(s) && !otherReversed.contains(s.getId())) {
                        // Helium P1-2：签单占位行 creditPending=true 不会被反结账冲销；若订单已回款后反结账回进行中（status=OPEN 且 creditAmount<=0），不再视为已结占位
                        if (Boolean.TRUE.equals(s.getCreditPending())) {
                            BarOrderDO co = candMap.get(s.getOrderId());
                            if (co != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(co.getStatus())
                                    && nz(co.getCreditAmount()) <= 0) {
                                continue;
                            }
                        }
                        hasActiveSettle.add(s.getOrderId());
                    }
                }
                for (Map.Entry<Long, BarOrderDO> e : candMap.entrySet()) {
                    if (!hasActiveSettle.contains(e.getKey())) {
                        openOrders.put(e.getKey(), e.getValue());
                    }
                }
            }
        }

        Map<Long, String> nameCache = new HashMap<>();
        Map<Long, Boolean> ownerCache = new HashMap<>();
        Map<Long, WaiterAcc> waiterMap = new LinkedHashMap<>();
        LocalDateTime maxSettleRuleTime = null;

        // 3) 核算已结清订单（整单折扣/抹零快照 + K1 支付方式扣减 + 结清后退款 replay + 版本化规则与固定提成）
        if (!settledInRangeByOrder.isEmpty()) {
            Set<Long> settledOrderIds = settledInRangeByOrder.keySet();
            Map<Long, BarOrderDO> settledOrderMap = new HashMap<>();
            for (List<Long> chunk : chunks(settledOrderIds)) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null && o.getId() != null) {
                        settledOrderMap.putIfAbsent(o.getId(), o);
                    }
                });
            }
            List<BarOrderItemDO> settledItems = new ArrayList<>();
            for (List<Long> chunk : chunks(settledOrderIds)) {
                settledItems.addAll(itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getOrderId, chunk)));
            }
            Map<Long, BarOrderItemDO> itemById = settledItems.stream()
                    .collect(Collectors.toMap(BarOrderItemDO::getId, it -> it, (a, b) -> a));
            Set<Long> settledBatchIds = settledItems.stream()
                    .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarOrderBatchDO> batchById = new HashMap<>();
            for (List<Long> chunk : chunks(settledBatchIds)) {
                batchMapper.selectBatchIds(chunk).forEach(b -> {
                    if (b != null && b.getId() != null) {
                        batchById.putIfAbsent(b.getId(), b);
                    }
                });
            }

            List<BarRefundDO> allAfterRefunds = new ArrayList<>();
            for (List<Long> chunk : chunks(settledOrderIds)) {
                allAfterRefunds.addAll(refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                        .in(BarRefundDO::getOrderId, chunk)
                        .eq(BarRefundDO::getAfterSettle, true)
                        .orderByAsc(BarRefundDO::getId)));
            }
            allAfterRefunds.sort(Comparator.comparing(BarRefundDO::getId));
            Map<Long, List<BarRefundDO>> refundsByOrder = new HashMap<>();
            for (BarRefundDO r : allAfterRefunds) {
                refundsByOrder.computeIfAbsent(r.getOrderId(), k -> new ArrayList<>()).add(r);
            }
            Map<Long, List<BarRefundItemDO>> refundLines = allAfterRefunds.isEmpty() ? Map.of() : shareService.linesOf(allAfterRefunds);
            Map<Long, BarPaymentDO> refundPayments = allAfterRefunds.isEmpty() ? Map.of() : shareService.paymentsOf(allAfterRefunds);
            Map<Long, List<BarMemberHook.MemberBack>> memberBacks = allAfterRefunds.isEmpty() ? Map.of() : shareService.memberRefundBacksOf(allAfterRefunds);

            Set<Long> orphanOrderIds = allAfterRefunds.stream()
                    .filter(r -> r.getSettleId() == null)
                    .map(BarRefundDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, Long> lastSettleIdByOrphanOrder = new HashMap<>();
            for (List<Long> chunk : chunks(orphanOrderIds)) {
                settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                                .in(BarOrderSettleDO::getOrderId, chunk)
                                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                                .orderByAsc(BarOrderSettleDO::getId))
                        .forEach(s -> lastSettleIdByOrphanOrder.put(s.getOrderId(), s.getId()));
            }

            Map<Long, FixedMaps> ruleFixedCache = new HashMap<>();

            for (BarOrderSettleDO s : settledInRangeByOrder.values()) {
                BarOrderDO o = settledOrderMap.get(s.getOrderId());
                if (o != null && Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())) {
                    continue;
                }
                LocalDateTime rTime = BarPerfService.ruleTime(s);
                if (rTime != null && (maxSettleRuleTime == null || rTime.isAfter(maxSettleRuleTime))) {
                    maxSettleRuleTime = rTime;
                }

                List<BarRefundDO> orderRefunds = refundsByOrder.getOrDefault(s.getOrderId(), List.of());
                List<BarRefundDO> matchedRefunds;
                if (orderRefunds.isEmpty()) {
                    matchedRefunds = List.of();
                } else {
                    boolean isLast = Objects.equals(lastSettleIdByOrphanOrder.get(s.getOrderId()), s.getId());
                    matchedRefunds = orderRefunds.stream()
                            .filter(r -> Objects.equals(r.getSettleId(), s.getId()) || (r.getSettleId() == null && isLast))
                            .toList();
                }
                BarShareService.Replay replay = BarShareService.replay(s, matchedRefunds, refundLines, refundPayments, memberBacks);
                BarShareService.Split split = replay.split();

                BarCommissionRuleDO settleRule = perfOn ? BarPerfService.ruleAt(allRules, rTime) : null;
                // Carbon P0-2：首次初始化选择「仅新单」时，初始化之前已结清的旧单（settleRule == null）绝不倒算阶梯与固定提成
                boolean preRuleOrder = hasAnyRule && settleRule == null;
                FixedMaps fixedMaps = settleRule == null ? FixedMaps.EMPTY
                        : ruleFixedCache.computeIfAbsent(settleRule.getId(), k -> FixedMaps.of(settleRule));

                // 索引结清快照行以读取冻结的 countOrderPerf（Carbon P1-3）
                Map<Long, BarOrderSettleDO.Item> settleItemById = new HashMap<>();
                if (s.getItems() != null) {
                    for (BarOrderSettleDO.Item si : s.getItems()) {
                        if (si != null && si.getItemId() != null) {
                            settleItemById.put(si.getItemId(), si);
                        }
                    }
                }

                // 3a) 先全单维度计算每行净实收与服务员视角可计提标记，再执行 K1 支付方式占比扣减（Carbon P0-1）
                Map<Long, Integer> netShareByKey = new HashMap<>();
                Map<Long, Boolean> waiterCommByKey = new HashMap<>();
                Map<Long, Integer> commNormalPool = new LinkedHashMap<>();
                Map<Long, Integer> commAllPool = new LinkedHashMap<>();
                long nonCommOrderNet = 0L;

                for (BarShareService.ItemShare x : split.items()) {
                    int deducted = replay.deducted().getOrDefault(x.key(), 0);
                    int netShare = Math.max(0, x.share() - deducted);
                    netShareByKey.put(x.key(), netShare);

                    boolean waiterComm;
                    if (preRuleOrder) {
                        waiterComm = false;
                    } else {
                        BarOrderSettleDO.Item si = x.itemId() == null ? null : settleItemById.get(x.itemId());
                        if (si != null && si.getCountOrderPerf() != null) {
                            waiterComm = Boolean.TRUE.equals(si.getCountOrderPerf());
                        } else {
                            // 兼容 Slice 4 之前的历史结清快照（无 countOrderPerf 字段）
                            BarOrderItemDO oi = x.itemId() == null ? null : itemById.get(x.itemId());
                            waiterComm = x.isSet()
                                    ? (oi == null || !Boolean.FALSE.equals(oi.getCountOrderPerf()))
                                    : (x.commissionable() && (oi == null || !Boolean.FALSE.equals(oi.getCountOrderPerf())));
                        }
                    }
                    waiterCommByKey.put(x.key(), waiterComm);
                    if (netShare > 0) {
                        if (waiterComm) {
                            commAllPool.put(x.key(), netShare);
                            if (x.isNormal()) {
                                commNormalPool.put(x.key(), netShare);
                            }
                        } else {
                            nonCommOrderNet += netShare;
                        }
                    }
                }

                // K1 扣减：deduct = max(0, M不_left - P不_order)，从服务员可计提商品按份额剔除（先单点池、不够再全池）
                Map<Long, Integer> effPerfByKey = new HashMap<>();
                if (!preRuleOrder) {
                    int nocommLeft = replay.nocommLeft();
                    int deduct = (int) Math.max(0L, (long) nocommLeft - nonCommOrderNet);
                    if (deduct <= 0) {
                        effPerfByKey.putAll(commAllPool);
                    } else {
                        long normalSum = commNormalPool.values().stream().mapToLong(Integer::longValue).sum();
                        Map<Long, Integer> pool = normalSum >= deduct ? commNormalPool : commAllPool;
                        long poolSum = pool.values().stream().mapToLong(Integer::longValue).sum();
                        int keep = (int) Math.max(0L, poolSum - deduct);
                        Map<Long, Integer> kept = BarShareService.allocate(keep, pool);
                        for (Map.Entry<Long, Integer> e : commAllPool.entrySet()) {
                            effPerfByKey.put(e.getKey(), pool.containsKey(e.getKey())
                                    ? kept.getOrDefault(e.getKey(), 0)
                                    : e.getValue());
                        }
                    }
                    // 1.5.0 #13（K7 / P0-12）：点单维度门槛开启且 T > 0 时，按商品折后净消费 G_net（去 minDiff 与全口径结清后退款）套用唯一闭式纯函数
                    int waiterThreshold = Boolean.FALSE.equals(s.getPerfThresholdWaiter()) ? 0 : Math.max(0, nz(s.getPerfThresholdFen()));
                    if (waiterThreshold > 0 && !effPerfByKey.isEmpty()) {
                        long afterRefundSum = 0L;
                        for (BarRefundDO r : matchedRefunds) {
                            afterRefundSum += Math.max(0, nz(r.getAmount()));
                        }
                        long gNet = Math.max(0L, (long) nz(s.getPayAmount()) - Math.max(0, nz(s.getMinDiff())) - afterRefundSum);
                        effPerfByKey = BarEffectivePerf.applyThreshold(effPerfByKey, gNet, waiterThreshold);
                    }
                }

                // 3b) 按实际点单人 batch.orderedBy 累计有效计提业绩、不计提业绩与单品固定提成
                for (BarShareService.ItemShare x : split.items()) {
                    BarOrderItemDO oi = x.itemId() == null ? null : itemById.get(x.itemId());
                    BarOrderBatchDO b = oi == null || oi.getBatchId() == null ? null : batchById.get(oi.getBatchId());
                    if (b == null || Boolean.TRUE.equals(b.getSelfOrder())
                            || Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                        continue;
                    }
                    Long waiterId = b.getOrderedBy();
                    if (waiterId == null || waiterId <= 0) {
                        continue;
                    }
                    int origShare = x.share();
                    int deducted = replay.deducted().getOrDefault(x.key(), 0);
                    int netShare = netShareByKey.getOrDefault(x.key(), 0);
                    int chargeQty = Math.max(0, x.chargeQty());
                    boolean waiterComm = Boolean.TRUE.equals(waiterCommByKey.get(x.key()));
                    int effPerf = waiterComm ? Math.min(netShare, effPerfByKey.getOrDefault(x.key(), 0)) : 0;
                    int nonCommPart = Math.max(0, netShare - effPerf);

                    int netSoldQty = 0;
                    long baseFixedComm = 0L;
                    int perUnit = x.isSet()
                            ? (x.grouponId() == null ? 0 : fixedMaps.sets().getOrDefault(x.grouponId(), 0))
                            : (x.productId() == null ? 0 : fixedMaps.products().getOrDefault(x.productId(), 0));

                    if (netShare > 0 && chargeQty > 0 && origShare > 0) {
                        if (deducted <= 0) {
                            netSoldQty = chargeQty;
                            baseFixedComm = perUnit > 0 ? Math.multiplyExact((long) perUnit, chargeQty) : 0L;
                        } else if (x.isSet()) {
                            int refundedSets = replay.couponSetsOf(x.key());
                            netSoldQty = Math.max(0, chargeQty - refundedSets);
                            if (netSoldQty > 0 && perUnit > 0) {
                                baseFixedComm = scaleRatio(Math.multiplyExact((long) perUnit, chargeQty), netShare, origShare);
                            }
                        } else {
                            int fullCups = replay.fullCups(x.key());
                            // Carbon P1-1 / Helium P2-2：仅当全部退款为纯整杯全退（不含半杯补偿余数）时按剩余整杯给固定提成
                            if (fullCups > 0 && replay.cupMoneyOf(x.key()) == deducted
                                    && deducted == BarShareService.cupsWorth(origShare, chargeQty, fullCups)) {
                                netSoldQty = Math.max(0, chargeQty - fullCups);
                                baseFixedComm = perUnit > 0 ? Math.multiplyExact((long) perUnit, netSoldQty) : 0L;
                            } else {
                                netSoldQty = (int) Math.max(0L, Math.min(chargeQty, scaleRatio(chargeQty, netShare, origShare)));
                                baseFixedComm = perUnit > 0
                                        ? scaleRatio(Math.multiplyExact((long) perUnit, chargeQty), netShare, origShare)
                                        : 0L;
                            }
                        }
                    }

                    // Helium P1-3 & Carbon P0-1：仅可计提商品且存在有效计提业绩时发放单品固定提成，并按 K1 有效业绩占比折算
                    long rawFixedComm = 0L;
                    if (!preRuleOrder && waiterComm && effPerf > 0 && baseFixedComm > 0L && netShare > 0) {
                        rawFixedComm = effPerf >= netShare ? baseFixedComm : scaleRatio(baseFixedComm, effPerf, netShare);
                    }

                    boolean isOwner = ownerCache.computeIfAbsent(waiterId, permService::isOwner);
                    long itemFixedComm = isOwner ? 0L : rawFixedComm;
                    if (netShare <= 0 && itemFixedComm <= 0L) {
                        continue;
                    }

                    WaiterAcc wa = waiterMap.computeIfAbsent(waiterId, k -> new WaiterAcc(k, userName(k, nameCache)));
                    wa.amount += netShare;
                    wa.commissionableAmount += effPerf;
                    wa.nonCommissionableAmount += nonCommPart;
                    wa.fixedCommission += itemFixedComm;
                    wa.itemCount += Math.max(netSoldQty, netShare > 0 ? 1 : 0);
                    wa.orderIds.add(s.getOrderId());

                    if (detailItems != null && waiterId.equals(detailStaffId)) {
                        DetailItem di = new DetailItem();
                        di.setOrderId(s.getOrderId());
                        di.setOrderNo(String.format("%05d", s.getOrderId() % 100000));
                        di.setTableNo(o != null && o.getTableNo() != null && !o.getTableNo().isBlank() ? o.getTableNo().trim() : "散客");
                        di.setSubNo(o == null ? 0 : nz(o.getSubNo()));
                        di.setSettled(true);
                        di.setBizDate(s.getBizDate() != null ? s.getBizDate().toString() : "");
                        di.setOrderedAt(b.getOrderedAt() != null ? b.getOrderedAt() : b.getCreateTime());
                        di.setItemId(x.itemId());
                        di.setProductId(x.isSet() ? x.grouponId() : x.productId());
                        String pName = (oi != null && oi.getProductName() != null && !oi.getProductName().isBlank())
                                ? oi.getProductName()
                                : (x.productId() != null && prodById.get(x.productId()) != null
                                        ? prodById.get(x.productId()).getName() : "商品");
                        di.setProductName(pName);
                        di.setCombo(x.isSet() || (oi != null && BarOrderItemDO.isBundleParent(oi)));
                        di.setSoldQty(Math.max(netSoldQty, netShare > 0 ? 1 : 0));
                        di.setNetAmount(netShare);
                        di.setCommissionableAmount(effPerf);
                        di.setNonCommissionableAmount(nonCommPart);
                        di.setItemCommissionable(waiterComm);
                        di.setPreRuleOrder(preRuleOrder);
                        di.setK1Deducted(waiterComm && effPerf < netShare);
                        di.setUnitFixedCommission((!preRuleOrder && waiterComm && !isOwner && perfOn) ? (long) perUnit : 0L);
                        di.setFixedCommission(perfOn ? itemFixedComm : 0L);
                        detailItems.add(di);
                    }
                }
            }
        }

        // 4) 核算未结清在桌订单（仅以有效批次金额对齐整单折扣/减免/抹零/预设优惠/会员价净额；单品固定提成取当前已生效规则）
        if (!openOrders.isEmpty()) {
            BarCommissionRuleDO openRule = perfOn ? BarPerfService.ruleAt(allRules, now) : null;
            FixedMaps currentFixed = FixedMaps.of(openRule);
            List<BarOrderItemDO> allOpenItems = new ArrayList<>();
            for (List<Long> chunk : chunks(openOrders.keySet())) {
                allOpenItems.addAll(itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getOrderId, chunk)));
            }
            Map<Long, List<BarOrderItemDO>> openItemsByOrder = new HashMap<>();
            for (BarOrderItemDO it : allOpenItems) {
                openItemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
            }
            Set<Long> allOpenBatchIds = allOpenItems.stream()
                    .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarOrderBatchDO> allOpenBatches = new HashMap<>();
            for (List<Long> chunk : chunks(allOpenBatchIds)) {
                batchMapper.selectBatchIds(chunk).forEach(b -> {
                    if (b != null && b.getId() != null) {
                        allOpenBatches.putIfAbsent(b.getId(), b);
                    }
                });
            }

            for (Map.Entry<Long, BarOrderDO> e : openOrders.entrySet()) {
                BarOrderDO o = e.getValue();
                List<BarOrderItemDO> orderItems = openItemsByOrder.getOrDefault(o.getId(), List.of());
                if (orderItems.isEmpty()) {
                    continue;
                }
                List<BarOrderItemDO> activeOrderItems = orderItems.stream().filter(it -> {
                    BarOrderBatchDO b = it.getBatchId() == null ? null : allOpenBatches.get(it.getBatchId());
                    return b != null && !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled());
                }).toList();
                // Helium P0-1 / Carbon P1-2：若存在被过滤的 prepayPending / prepayCanceled 批次，严禁把未付批次金额错摊给有效服务员
                boolean hasFilteredBatch = activeOrderItems.size() < orderItems.size();
                Map<Long, Integer> shares = allocateOpenOrderShares(o, activeOrderItems, hasFilteredBatch);
                // 1.5.0 #13（K7 / P1-10）：Set B 在桌未结按排除 prepayPending/prepayCanceled 后的有效净应付（allocateOpenOrderShares 已不含 minDiff）实时套用同一闭式纯函数
                long openGNet = 0L;
                for (Integer sv : shares.values()) {
                    if (sv != null && sv > 0) {
                        openGNet += sv;
                    }
                }
                Map<Long, Boolean> openWaiterCommById = new HashMap<>();
                Map<Long, Integer> openCommPool = new LinkedHashMap<>();
                for (BarOrderItemDO it : activeOrderItems) {
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    if (kind != BarOrderItemDO.KIND_NORMAL && kind != BarOrderItemDO.KIND_SET) {
                        continue;
                    }
                    int soldQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
                    int netShare = shares.getOrDefault(it.getId(), 0);
                    if (soldQty <= 0 || netShare <= 0) {
                        continue;
                    }
                    // Carbon P1-3：服务员点单可计提独立读取 countOrderPerf，不被营销开关 countMktPerf 误杀
                    boolean wc;
                    if (kind == BarOrderItemDO.KIND_SET) {
                        wc = !Boolean.FALSE.equals(it.getCountOrderPerf());
                    } else {
                        BarProductDO p = it.getProductId() == null ? null : prodById.get(it.getProductId());
                        wc = p != null
                                ? !Boolean.FALSE.equals(p.getCountOrderPerf())
                                : !Boolean.FALSE.equals(it.getCountOrderPerf());
                    }
                    openWaiterCommById.put(it.getId(), wc);
                    if (wc) {
                        openCommPool.put(it.getId(), netShare);
                    }
                }
                int openWaiterThreshold = Boolean.FALSE.equals(o.getPerfThresholdWaiter()) ? 0 : Math.max(0, nz(o.getPerfThresholdFen()));
                Map<Long, Integer> openEffPerfById = (openWaiterThreshold > 0 && !openCommPool.isEmpty())
                        ? BarEffectivePerf.applyThreshold(openCommPool, openGNet, openWaiterThreshold)
                        : openCommPool;

                for (BarOrderItemDO it : activeOrderItems) {
                    BarOrderBatchDO b = it.getBatchId() == null ? null : validRangeBatchById.get(it.getBatchId());
                    if (b == null || Boolean.TRUE.equals(b.getSelfOrder())) {
                        continue;
                    }
                    Long waiterId = b.getOrderedBy();
                    if (waiterId == null || waiterId <= 0) {
                        continue;
                    }
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    if (kind != BarOrderItemDO.KIND_NORMAL && kind != BarOrderItemDO.KIND_SET) {
                        continue;
                    }
                    int soldQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
                    int netShare = shares.getOrDefault(it.getId(), 0);
                    if (soldQty <= 0 || netShare <= 0) {
                        continue;
                    }
                    boolean waiterComm = Boolean.TRUE.equals(openWaiterCommById.get(it.getId()));
                    int effPerf = waiterComm ? Math.min(netShare, openEffPerfById.getOrDefault(it.getId(), 0)) : 0;
                    int nonCommPart = Math.max(0, netShare - effPerf);
                    int perUnit = kind == BarOrderItemDO.KIND_SET
                            ? (it.getGrouponId() == null ? 0 : currentFixed.sets().getOrDefault(it.getGrouponId(), 0))
                            : (it.getProductId() == null ? 0 : currentFixed.products().getOrDefault(it.getProductId(), 0));
                    boolean isOwner = ownerCache.computeIfAbsent(waiterId, permService::isOwner);
                    // Helium P1-3 & 1.5.0 #13：不计点单业绩或未满门槛不发单品固定提成，超额按有效业绩占比折算
                    long baseFixedComm = (!isOwner && waiterComm && perUnit > 0)
                            ? Math.multiplyExact((long) perUnit, soldQty) : 0L;
                    long itemFixedComm = (effPerf > 0 && baseFixedComm > 0L && netShare > 0)
                            ? (effPerf >= netShare ? baseFixedComm : scaleRatio(baseFixedComm, effPerf, netShare)) : 0L;

                    WaiterAcc wa = waiterMap.computeIfAbsent(waiterId, k -> new WaiterAcc(k, userName(k, nameCache)));
                    wa.amount += netShare;
                    wa.commissionableAmount += effPerf;
                    wa.nonCommissionableAmount += nonCommPart;
                    wa.fixedCommission += itemFixedComm;
                    wa.itemCount += Math.max(1, soldQty);
                    wa.orderIds.add(o.getId());

                    if (detailItems != null && waiterId.equals(detailStaffId)) {
                        DetailItem di = new DetailItem();
                        di.setOrderId(o.getId());
                        di.setOrderNo(String.format("%05d", o.getId() % 100000));
                        di.setTableNo(o.getTableNo() != null && !o.getTableNo().isBlank() ? o.getTableNo().trim() : "散客");
                        di.setSubNo(nz(o.getSubNo()));
                        di.setSettled(false);
                        di.setBizDate(b.getBizDate() != null ? b.getBizDate().toString() : "");
                        di.setOrderedAt(b.getOrderedAt() != null ? b.getOrderedAt() : b.getCreateTime());
                        di.setItemId(it.getId());
                        di.setProductId(kind == BarOrderItemDO.KIND_SET ? it.getGrouponId() : it.getProductId());
                        di.setProductName(it.getProductName() != null ? it.getProductName() : "商品");
                        di.setCombo(kind == BarOrderItemDO.KIND_SET || BarOrderItemDO.isBundleParent(it));
                        di.setSoldQty(Math.max(1, soldQty));
                        di.setNetAmount(netShare);
                        di.setCommissionableAmount(effPerf);
                        di.setNonCommissionableAmount(nonCommPart);
                        di.setItemCommissionable(waiterComm);
                        di.setK1Deducted(waiterComm && effPerf < netShare);
                        di.setUnitFixedCommission((waiterComm && !isOwner && perfOn) ? (long) perUnit : 0L);
                        di.setFixedCommission(perfOn ? itemFixedComm : 0L);
                        detailItems.add(di);
                    }
                }
            }
        }

        // 5) 解析该查询周期生效的阶梯版本（Carbon P0-2：已封账历史区间按截止营业日版本解析，绝不被未来改规则倒算）
        BarCommissionRuleDO rangeRule = null;
        if (hasAnyRule) {
            if (range.to().isBefore(today)) {
                LocalDateTime bizDayEnd = range.to().plusDays(1).atTime(BarBizDayService.CUT_HOUR, 0).minusNanos(1);
                LocalDateTime cutoff = (maxSettleRuleTime != null && maxSettleRuleTime.isAfter(bizDayEnd))
                        ? maxSettleRuleTime : bizDayEnd;
                rangeRule = BarPerfService.ruleAt(allRules, cutoff);
            } else {
                rangeRule = BarPerfService.ruleAt(allRules, now);
            }
        }
        List<BarCommissionRuleDO.WaiterTier> rangeTiers = BarPerfService.waiterTiersOf(rangeRule);
        out.setTiers(rangeTiers);

        // 6) 汇总每位服务员阶梯提成（K3 全额累进 + 单品固定提成叠加；店主不计提成）
        List<Row> rows = new ArrayList<>();
        Row total = new Row();
        for (WaiterAcc wa : waiterMap.values()) {
            boolean isOwner = ownerCache.computeIfAbsent(wa.staffId, permService::isOwner);
            Row r = new Row();
            r.setStaffId(wa.staffId);
            r.setStaffName(wa.staffName);
            r.setOwner(isOwner);
            r.setOrderCount(wa.orderIds.size());
            r.setItemCount(wa.itemCount);
            r.setAmount(wa.amount);
            r.setCommissionableAmount(wa.commissionableAmount);
            r.setNonCommissionableAmount(wa.nonCommissionableAmount);
            if (!perfOn || isOwner) {
                r.setMatchedTierRateBp(0);
                r.setTierCommission(0L);
                r.setFixedCommission(0L);
                r.setTotalCommission(0L);
            } else {
                int matchedBp = BarPerfService.matchTierRateBp(wa.commissionableAmount, rangeTiers);
                long tierComm = BarPerfService.calcTierCommission(wa.commissionableAmount, matchedBp);
                r.setMatchedTierRateBp(matchedBp);
                r.setTierCommission(tierComm);
                r.setFixedCommission(wa.fixedCommission);
                r.setTotalCommission(Math.addExact(tierComm, wa.fixedCommission));
            }
            rows.add(r);

            total.setOrderCount(total.getOrderCount() + r.getOrderCount());
            total.setItemCount(total.getItemCount() + r.getItemCount());
            total.setAmount(total.getAmount() + r.getAmount());
            total.setCommissionableAmount(total.getCommissionableAmount() + r.getCommissionableAmount());
            total.setNonCommissionableAmount(total.getNonCommissionableAmount() + r.getNonCommissionableAmount());
            total.setTierCommission(total.getTierCommission() + r.getTierCommission());
            total.setFixedCommission(total.getFixedCommission() + r.getFixedCommission());
            total.setTotalCommission(total.getTotalCommission() + r.getTotalCommission());
        }

        rows.sort(Comparator.comparingLong(Row::getCommissionableAmount).reversed()
                .thenComparing(Comparator.comparingLong(Row::getAmount).reversed())
                .thenComparing(Row::getStaffId));

        // 7) 在职但当期无业绩的非店主员工列表（供无业绩核查与 Slice 5B 复用）
        Set<Long> activeWaiterIds = waiterMap.keySet();
        List<ZeroStaff> zeroList = new ArrayList<>();
        for (AdminUserDO u : staffService.getUserList()) {
            if (!CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus())
                    || ownerCache.computeIfAbsent(u.getId(), permService::isOwner)
                    || activeWaiterIds.contains(u.getId())) {
                continue;
            }
            ZeroStaff zs = new ZeroStaff();
            zs.setStaffId(u.getId());
            zs.setStaffName(userName(u.getId(), nameCache));
            zeroList.add(zs);
        }

        out.setList(rows);
        out.setZeroList(zeroList);
        out.setTotal(total);

        Row targetRow = null;
        if (detailStaffId != null) {
            for (Row r : rows) {
                if (detailStaffId.equals(r.getStaffId())) {
                    targetRow = r;
                    break;
                }
            }
            if (targetRow == null) {
                targetRow = new Row();
                targetRow.setStaffId(detailStaffId);
                targetRow.setStaffName(userName(detailStaffId, nameCache));
                targetRow.setOwner(ownerCache.computeIfAbsent(detailStaffId, permService::isOwner));
            }
        }
        return new DetailResult(out, targetRow, detailItems == null ? List.of() : detailItems);
    }

    /**
     * 未结清在桌订单各明细行净额分摊（对齐 BarSettleService.record 的折后应付算法）。
     * 当订单存在被过滤的 prepayPending / prepayCanceled 批次时（hasFilteredBatch=true），严格按有效批次自行重算
     * activeTotal / activeSetPart / activePromoOff / activeMemberPriceOff，杜绝未付批次金额泄漏给在桌服务员（Helium P0-1 / Carbon P1-2）。
     */
    static Map<Long, Integer> allocateOpenOrderShares(BarOrderDO o, List<BarOrderItemDO> items, boolean hasFilteredBatch) {
        Map<Long, Integer> shares = new HashMap<>();
        if (items == null || items.isEmpty()) {
            return shares;
        }
        long activeTotalLong = 0L;
        long activeSetLong = 0L;
        long activePromoLong = 0L;
        long activeMemberLong = 0L;
        Map<Long, Integer> normalWeights = new LinkedHashMap<>();
        Map<Long, Integer> fallbackWeights = new LinkedHashMap<>();
        for (BarOrderItemDO it : items) {
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int soldQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
            if (soldQty <= 0) {
                continue;
            }
            int rawAmt = nz(it.getUnitPrice()) > 0
                    ? Math.multiplyExact(nz(it.getUnitPrice()), soldQty)
                    : Math.max(0, nz(it.getAmount()));
            activeTotalLong += rawAmt;
            if (kind == BarOrderItemDO.KIND_SET) {
                shares.put(it.getId(), rawAmt);
                activeSetLong += rawAmt;
            } else {
                int itemPromo = Math.max(0, Math.min(nz(it.getPromoOff()), rawAmt));
                int itemMember = Math.max(0, Math.min(nz(it.getMemberPriceOff()), Math.max(0, rawAmt - itemPromo)));
                activePromoLong += itemPromo;
                activeMemberLong += itemMember;
                int base = Math.max(0, rawAmt - itemPromo - itemMember);
                normalWeights.put(it.getId(), base);
                fallbackWeights.put(it.getId(), rawAmt);
            }
        }
        if (normalWeights.isEmpty()) {
            return shares;
        }
        int total;
        int orderSetPart;
        int promoOff;
        int memberPriceOff;
        if (hasFilteredBatch) {
            total = (int) Math.min(Integer.MAX_VALUE, activeTotalLong);
            orderSetPart = (int) Math.min(total, activeSetLong);
            int activeNormalRaw = Math.max(0, total - orderSetPart);
            promoOff = (int) Math.min(activeNormalRaw, activePromoLong);
            memberPriceOff = (int) Math.min(Math.max(0, activeNormalRaw - promoOff), activeMemberLong);
        } else {
            total = nz(o.getTotalAmount());
            orderSetPart = nz(o.getGrouponAmount());
            promoOff = nz(o.getPromoOff());
            memberPriceOff = nz(o.getMemberPriceOff());
        }
        int grouponOff = nz(o.getGrouponOff());
        int rate = o.getDiscountRate() == null ? 100 : o.getDiscountRate();
        int reduce = nz(o.getReduceAmount());
        int voucherOff = nz(o.getVoucherDiscountAmount());
        boolean wipe = Boolean.TRUE.equals(o.getWipeZero());

        int rawPay = BarPayService.payable(total, orderSetPart, rate, reduce, promoOff, memberPriceOff, wipe, grouponOff);
        int effVoucherOff = Math.min(Math.max(0, rawPay - orderSetPart), voucherOff);
        int autoWipeOff = Boolean.TRUE.equals(o.getManualWipeTouched()) ? 0
                : Math.min(Math.max(0, rawPay - orderSetPart - effVoucherOff), Math.max(0, nz(o.getAutoWipeOff())));
        int normalPay = Math.max(0, rawPay - orderSetPart - effVoucherOff - autoWipeOff);

        long wSum = normalWeights.values().stream().mapToLong(Integer::longValue).sum();
        Map<Long, Integer> chosen = wSum > 0 ? normalWeights : fallbackWeights;
        if (normalPay > 0) {
            BarShareService.allocate(normalPay, chosen).forEach(shares::put);
        }
        return shares;
    }

    /**
     * 四舍五入比例缩放 round(base * num / den)，内置 BigInteger 防三因子连乘 long 溢出（Helium P2-3）。
     */
    static long scaleRatio(long base, long num, long den) {
        if (base <= 0L || num <= 0L || den <= 0L) {
            return 0L;
        }
        if (num >= den) {
            return base;
        }
        if (num <= Long.MAX_VALUE / base) {
            return BarPerfService.roundDiv(base * num, den);
        }
        BigInteger prod = BigInteger.valueOf(base).multiply(BigInteger.valueOf(num));
        BigInteger bDen = BigInteger.valueOf(den);
        BigInteger[] qr = prod.divideAndRemainder(bDen);
        long q = qr[0].longValueExact();
        BigInteger r = qr[1];
        return r.shiftLeft(1).compareTo(bDen) >= 0 ? q + 1L : q;
    }

    private String userName(Long uid, Map<Long, String> cache) {
        if (uid == null) {
            return "";
        }
        return cache.computeIfAbsent(uid, staffNameService::getNickname);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static <T> List<List<T>> chunks(Collection<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<T> all = source instanceof List<T> l ? l : new ArrayList<>(source);
        List<List<T>> out = new ArrayList<>((all.size() + CHUNK_SIZE - 1) / CHUNK_SIZE);
        for (int i = 0; i < all.size(); i += CHUNK_SIZE) {
            out.add(all.subList(i, Math.min(all.size(), i + CHUNK_SIZE)));
        }
        return out;
    }

    private record FixedMaps(Map<Long, Integer> products, Map<Long, Integer> sets) {
        static final FixedMaps EMPTY = new FixedMaps(Map.of(), Map.of());

        static FixedMaps of(BarCommissionRuleDO rule) {
            if (rule == null) {
                return EMPTY;
            }
            Map<Long, Integer> prods = new HashMap<>();
            if (rule.getProducts() != null) {
                for (BarCommissionRuleDO.Fixed f : rule.getProducts()) {
                    // 仅采纳 mode=1 固定金额（>0），兼容老规则 mode=2（按实收比例）只读不崩溃
                    if (f != null && f.getProductId() != null && !f.isRateMode()
                            && f.getAmount() != null && f.getAmount() > 0) {
                        prods.put(f.getProductId(), f.getAmount());
                    }
                }
            }
            Map<Long, Integer> sets = new HashMap<>();
            if (rule.getGroupons() != null) {
                for (BarCommissionRuleDO.FixedSet g : rule.getGroupons()) {
                    if (g != null && g.getGrouponId() != null && g.getAmount() != null && g.getAmount() > 0) {
                        sets.put(g.getGrouponId(), g.getAmount());
                    }
                }
            }
            return new FixedMaps(prods, sets);
        }
    }

    private static class WaiterAcc {
        final Long staffId;
        final String staffName;
        long amount;
        long commissionableAmount;
        long nonCommissionableAmount;
        long fixedCommission;
        int itemCount;
        final Set<Long> orderIds = new HashSet<>();

        WaiterAcc(Long staffId, String staffName) {
            this.staffId = staffId;
            this.staffName = staffName;
        }
    }

    @Data
    public static class Summary {
        private String fromDate;
        private String toDate;
        private List<BarCommissionRuleDO.WaiterTier> tiers = List.of();
        private Row total = new Row();
        private List<Row> list = List.of();
        private List<ZeroStaff> zeroList = List.of();
    }

    @Data
    public static class Row {
        private Long staffId;
        private String staffName;
        private Boolean owner;
        private int orderCount;
        private int itemCount;
        /** 净点单总额（分）= 计提 + 不计提 */
        private long amount;
        /** 净有效计提业绩（分，已含 K1 支付方式扣减与新单规则边界） */
        private long commissionableAmount;
        /** 净不计提业绩（分） */
        private long nonCommissionableAmount;
        /** 命中阶梯提成比例（万分之几，0~5000；无权限看提成时为 null） */
        private Integer matchedTierRateBp = 0;
        /** 阶梯业绩提成（分；无权限看提成时为 null） */
        private Long tierCommission = 0L;
        /** 单品固定提成（分；无权限看提成时为 null） */
        private Long fixedCommission = 0L;
        /** 总提成 = 业绩提成 + 固定提成（分；无权限看提成时为 null） */
        private Long totalCommission = 0L;
    }

    @Data
    public static class ZeroStaff {
        private Long staffId;
        private String staffName;
    }

    @Data
    public static class DetailItem {
        private Long orderId;
        private String orderNo;
        private String tableNo;
        private int subNo;
        private boolean settled;
        private String bizDate;
        private LocalDateTime orderedAt;
        private Long itemId;
        private Long productId;
        private String productName;
        private boolean combo;
        private int soldQty;
        private long netAmount;
        private long commissionableAmount;
        private long nonCommissionableAmount;
        private boolean itemCommissionable;
        private boolean preRuleOrder;
        private boolean k1Deducted;
        private long unitFixedCommission;
        private long fixedCommission;
    }

    public record DetailResult(Summary summary, Row staffRow, List<DetailItem> items) {
    }

}
