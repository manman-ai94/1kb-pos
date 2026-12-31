package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID;

/**
 * 1.4.0 Slice 5 · 三大全新独立财务报表核心服务（只读，全整数「分」与 long 累计防溢出，0 N+1）：
 * 1. #12 每日营业汇总表（dailySummaryReport）：默认近 7 天（上限 90 天），单次批量按 bizDate 内存聚合，
 *    严格保证：六渠道之和 == 营业实收、营业额 == 营业实收 + 会员消费、收款总额 == 营业实收 + 会员实收；
 * 2. #13 促销报表（promoReport）：剔除 prepayPending/prepayCanceled，覆盖已实结与在桌单，
 *    执行冻结退款冲减公式（按杯退扣对应份数固定提成+退杯净额比例提成；非按杯部分退按 roundDiv(leftNet, origNet) 等比缩减；全退归 0 分尾差），
 *    支持 4 维筛选（时间段/桌台/人员/商品）、按桌台/按人员（个人 + bar_dept 树展开）双视角及 canSeeBooks 提成脱敏；
 * 3. #14 优惠汇总表（discountReport）：接入 bar_order_settle.voucher_off 独立列彻底拆离手动减免与门店代金券（老单兼容回退），0 双算；
 *    Tab「折扣」（实体/代金券优惠 + 折扣优惠 + 抹零优惠）与 Tab「礼券」（发券 + 核销及按订单去重的拉动消费），非店主手机号严密脱敏防枚举。
 */
@Service
public class BarReportExtraService {

    /** #12 每日营业汇总表最大营业日天数上限（含首尾共 90 天） */
    private static final long DAILY_SUMMARY_MAX_DAYS = 90L;
    /** 单桌最多返回订单明细数 */
    private static final int TABLE_ORDERS_MAX = 40;
    /** 虚拟部门 ID：未指派促销员的促销品（仅在全店视角下出现，确保团队树顶层汇总 == 总促销额） */
    private static final long UNASSIGNED_PROMOTER_DEPT_ID = -3L;

    @Resource
    private BarReportService reportService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarShareService shareService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarMemberTxnMapper memberTxnMapper;
    @Resource
    private BarMemberCouponMapper memberCouponMapper;
    @Resource
    private BarCouponTemplateMapper couponTemplateMapper;
    @Resource
    private BarMemberCardMapper memberCardMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarProductMapper productMapper;

    // =========================================================================
    // 1. #12 每日营业汇总表（GET /bar/report/daily-summary）
    // =========================================================================

    public DailySummaryReportVO dailySummaryReport(String fromDateStr, String toDateStr) {
        reportService.requireReportAccess("每日营业汇总表", "rpt_daily");
        LocalDate today = bizDayService.today();
        DateRange range = resolveDailySummaryRange(fromDateStr, toDateStr, today);

        DailySummaryReportVO vo = new DailySummaryReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));

        // 预初始化区间内所有营业日桶（正序初始化，末尾按倒序输出）
        Map<LocalDate, DailyAcc> dayMap = new LinkedHashMap<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            dayMap.put(d, new DailyAcc(d));
        }

        // Q1: 批量查区间内全部已到账收款
        List<BarPaymentDO> payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ge(BarPaymentDO::getBizDate, range.from())
                .le(BarPaymentDO::getBizDate, range.to())
                .orderByAsc(BarPaymentDO::getId));

        // Q2: 批量查区间内全部退款 + 必要原收款补齐平台/自定义口径
        List<BarRefundDO> refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, range.from())
                .le(BarRefundDO::getBizDate, range.to())
                .orderByAsc(BarRefundDO::getId));

        Set<Long> refPayIds = refunds.stream()
                .filter(r -> r.getPaymentId() != null && (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(r.getMethod())
                        || r.getPayMethodId() == null || r.getCountInRev() == null))
                .map(BarRefundDO::getPaymentId)
                .collect(Collectors.toSet());
        Map<Long, BarPaymentDO> origPayById = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(refPayIds)) {
            paymentMapper.selectBatchIds(chunk).forEach(p -> {
                if (p != null && p.getId() != null) {
                    origPayById.put(p.getId(), p);
                }
            });
        }

        // Q3: 单次批量查会员充值/撤回与订单扣卡/退卡流水
        List<BarMemberTxnDO> memberTxns = memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .ge(BarMemberTxnDO::getBizDate, range.from())
                .le(BarMemberTxnDO::getBizDate, range.to())
                .in(BarMemberTxnDO::getType,
                        BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO,
                        BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK)
                .orderByAsc(BarMemberTxnDO::getId));

        // Q4: 轻量列投影查有效结清/反结账记录（仅取 bizDate/type，跳过大 JSON 反序列化；自动剔除 creditPending=true）
        List<BarOrderSettleDO> settles = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .select(BarOrderSettleDO::getBizDate, BarOrderSettleDO::getType)
                .ge(BarOrderSettleDO::getBizDate, range.from())
                .le(BarOrderSettleDO::getBizDate, range.to())
                .eq(BarOrderSettleDO::getCreditPending, false));

        // 内存聚合：收款
        for (BarPaymentDO p : payments) {
            DailyAcc acc = p.getBizDate() == null ? null : dayMap.get(p.getBizDate());
            if (acc == null) {
                continue;
            }
            long amt = nz(p.getAmount());
            int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
            if (m == BarPaymentDO.METHOD_MEMBER) {
                acc.memberSpend += amt;
            } else if (p.countsInRevenue()) {
                addChannelRev(acc, m, p.getGrouponPlatform(), amt);
            } else {
                acc.nonRevAmount += amt;
            }
            if (amt != 0L) {
                acc.touched = true;
            }
        }

        // 内存聚合：退款
        for (BarRefundDO r : refunds) {
            DailyAcc acc = r.getBizDate() == null ? null : dayMap.get(r.getBizDate());
            if (acc == null) {
                continue;
            }
            long amt = nz(r.getAmount());
            int m = r.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : r.getMethod();
            BarPaymentDO orig = r.getPaymentId() == null ? null : origPayById.get(r.getPaymentId());
            boolean inRev = r.getCountInRev() != null
                    ? r.countsInRevenue()
                    : (orig != null ? orig.countsInRevenue() : r.countsInRevenue());
            Integer gPlat = orig != null ? orig.getGrouponPlatform() : null;
            if (m == BarPaymentDO.METHOD_MEMBER) {
                acc.memberSpend -= amt;
            } else if (inRev) {
                addChannelRev(acc, m, gPlat, -amt);
            } else {
                acc.nonRevAmount -= amt;
            }
            if (amt != 0L) {
                acc.touched = true;
            }
        }

        // 内存聚合：会员充值净本金（会员实收）+ 会员赠金扣卡拆分
        for (BarMemberTxnDO t : memberTxns) {
            DailyAcc acc = t.getBizDate() == null ? null : dayMap.get(t.getBizDate());
            if (acc == null || t.getType() == null) {
                continue;
            }
            int type = t.getType();
            if (type == BarMemberTxnDO.TYPE_TOPUP || type == BarMemberTxnDO.TYPE_UNDO) {
                long principal = nz(t.getPrincipalDelta());
                acc.cardTopup += principal;
                if (principal != 0L) {
                    acc.touched = true;
                }
            } else if ((type == BarMemberTxnDO.TYPE_SPEND || type == BarMemberTxnDO.TYPE_BACK)
                    && t.getPaymentId() != null) {
                acc.memberGiftSpend += -nz(t.getGiftDelta());
            }
        }

        // 内存聚合：净结清单数
        for (BarOrderSettleDO s : settles) {
            DailyAcc acc = s.getBizDate() == null ? null : dayMap.get(s.getBizDate());
            if (acc == null) {
                continue;
            }
            int sign = BarSettleService.sign(s);
            acc.orderCount += sign;
            acc.touched = true;
        }

        // 组装每日明细（按营业日倒序，最新在最前）与区间总计（严格等于所有行加总）
        DailySummaryRow total = new DailySummaryRow();
        total.setBizDate(range.from().equals(range.to()) ? range.from().toString() : (range.from() + " ~ " + range.to()));

        List<DailyAcc> ordered = new ArrayList<>(dayMap.values());
        Collections.reverse(ordered);
        List<DailySummaryRow> dayRows = new ArrayList<>(ordered.size());
        int activeDays = 0;

        for (DailyAcc acc : ordered) {
            DailySummaryRow row = acc.toRow();
            if (row.isHasData()) {
                activeDays++;
            }
            dayRows.add(row);
            total.setOrderCount(total.getOrderCount() + row.getOrderCount());
            total.setWxRev(total.getWxRev() + row.getWxRev());
            total.setAliRev(total.getAliRev() + row.getAliRev());
            total.setCashRev(total.getCashRev() + row.getCashRev());
            total.setMeituanRev(total.getMeituanRev() + row.getMeituanRev());
            total.setDouyinRev(total.getDouyinRev() + row.getDouyinRev());
            total.setOtherRev(total.getOtherRev() + row.getOtherRev());
            total.setActualRev(total.getActualRev() + row.getActualRev());
            total.setCardTopup(total.getCardTopup() + row.getCardTopup());
            total.setMemberSpend(total.getMemberSpend() + row.getMemberSpend());
            total.setMemberPrincipalSpend(total.getMemberPrincipalSpend() + row.getMemberPrincipalSpend());
            total.setMemberGiftSpend(total.getMemberGiftSpend() + row.getMemberGiftSpend());
            total.setTurnover(total.getTurnover() + row.getTurnover());
            total.setTotalReceived(total.getTotalReceived() + row.getTotalReceived());
            total.setNonRevAmount(total.getNonRevAmount() + row.getNonRevAmount());
        }
        total.setHasData(activeDays > 0);

        vo.setTotalDays(dayRows.size());
        vo.setActiveDays(activeDays);
        vo.setMemberModuleOn(moduleService.isOn(BarModules.MEMBER));
        vo.setSummary(total);
        vo.setDays(dayRows);
        return vo;
    }

    private DateRange resolveDailySummaryRange(String fromStr, String toStr, LocalDate today) {
        LocalDate from = BarReportService.parseDay(fromStr);
        LocalDate to = BarReportService.parseDay(toStr);
        if (from == null && to == null) {
            return new DateRange(today.minusDays(6), today);
        }
        if (from == null) {
            from = to;
        } else if (to == null) {
            to = from;
        }
        long maxSpan = Math.min(DAILY_SUMMARY_MAX_DAYS - 1L, reportService.effectiveMaxRangeDays());
        if (from.isAfter(to) || to.isAfter(today) || from.isBefore(today.minusYears(5))
                || ChronoUnit.DAYS.between(from, to) > maxSpan) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        return new DateRange(from, to);
    }

    private static void addChannelRev(DailyAcc acc, int method, Integer gPlat, long delta) {
        switch (method) {
            case BarPaymentDO.METHOD_WECHAT -> acc.wxRev += delta;
            case BarPaymentDO.METHOD_ALIPAY -> acc.aliRev += delta;
            case BarPaymentDO.METHOD_CASH -> acc.cashRev += delta;
            case BarPaymentDO.METHOD_GROUPON -> {
                if (Integer.valueOf(BarGrouponDO.PLATFORM_MEITUAN).equals(gPlat)) {
                    acc.meituanRev += delta;
                } else if (Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(gPlat)) {
                    acc.douyinRev += delta;
                } else {
                    // 老单未记平台的团购券并入第 6 渠道「其他」，确保六渠道之和 100% 恒等于 actualRev
                    acc.otherRev += delta;
                }
            }
            default -> acc.otherRev += delta;
        }
    }

    // =========================================================================
    // 2. #13 促销报表（GET /bar/report/promo）
    // =========================================================================

    public PromoReportVO promoReport(String fromDateStr, String toDateStr,
                                     String tableNoFilterRaw, Long staffIdFilter, Long productIdFilter) {
        reportService.requireReportAccess("促销报表", "rpt_promo");
        LocalDate today = bizDayService.today();
        DateRange range = reportService.resolveRange(fromDateStr, toDateStr, today);

        BarPermService.Perms curPerms = permService.current();
        Set<Long> allowedUsers = deptService.allowedDeptUserIds(curPerms);
        boolean perfModuleOn = moduleService.isOn(BarModules.PERF);
        boolean showComm = curPerms != null && curPerms.isCanSeeBooks() && perfModuleOn;
        boolean maskOrderAmt = shouldMaskOrderAmount(curPerms);

        String tableFilter = (tableNoFilterRaw == null || tableNoFilterRaw.isBlank()) ? null : tableNoFilterRaw.trim();

        PromoReportVO vo = new PromoReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setMaxRangeDays(reportService.effectiveMaxRangeDays());
        vo.setDeptRestricted(allowedUsers != null);
        vo.setPerfModuleOn(perfModuleOn);
        vo.setShowCommission(showComm);
        vo.setOrderAmountMasked(maskOrderAmt);
        if (!showComm) {
            vo.setTotalCommission(null);
            vo.setTotalFixedCommission(null);
            vo.setTotalRateCommission(null);
        }

        Map<Long, BarProductDO> prodById = productMapper.selectList().stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));

        // 1) Set A：区间内已实结（非签单未回款）且未被反结账冲销的有效结清订单
        List<BarOrderSettleDO> rangeSettles = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .ge(BarOrderSettleDO::getBizDate, range.from())
                .le(BarOrderSettleDO::getBizDate, range.to())
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .eq(BarOrderSettleDO::getCreditPending, false)
                .orderByAsc(BarOrderSettleDO::getId));
        Set<Long> rangeSettleIds = rangeSettles.stream().map(BarOrderSettleDO::getId).collect(Collectors.toSet());
        Set<Long> reversedRangeSettleIds = new HashSet<>();
        for (List<Long> chunk : BarReportService.chunks(rangeSettleIds)) {
            settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                            .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_REOPEN)
                            .in(BarOrderSettleDO::getRefId, chunk))
                    .forEach(r -> {
                        if (r.getRefId() != null) {
                            reversedRangeSettleIds.add(r.getRefId());
                        }
                    });
        }
        Map<Long, BarOrderSettleDO> settledInRangeByOrder = new LinkedHashMap<>();
        for (BarOrderSettleDO s : rangeSettles) {
            if (!reversedRangeSettleIds.contains(s.getId()) && s.getOrderId() != null) {
                settledInRangeByOrder.put(s.getOrderId(), s);
            }
        }
        Map<Long, BarOrderDO> orderMap = new HashMap<>();
        if (!settledInRangeByOrder.isEmpty()) {
            Set<Long> validSettledIds = new HashSet<>();
            for (List<Long> chunk : BarReportService.chunks(settledInRangeByOrder.keySet())) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null
                            && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                            && !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                        validSettledIds.add(o.getId());
                        orderMap.put(o.getId(), o);
                    }
                });
            }
            settledInRangeByOrder.keySet().retainAll(validSettledIds);
        }

        // 2) Set B：区间内非 prepayPending/prepayCanceled 下单批次对应的在桌未结订单
        List<BarOrderBatchDO> rangeBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .ge(BarOrderBatchDO::getBizDate, range.from())
                .le(BarOrderBatchDO::getBizDate, range.to()));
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
            for (List<Long> chunk : BarReportService.chunks(candidateOpenOrderIds)) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null
                            && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                            && !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                        candMap.put(o.getId(), o);
                    }
                });
            }
            if (!candMap.isEmpty()) {
                List<BarOrderSettleDO> otherSettles = new ArrayList<>();
                for (List<Long> chunk : BarReportService.chunks(candMap.keySet())) {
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
                        orderMap.put(e.getKey(), e.getValue());
                    }
                }
            }
        }

        if (settledInRangeByOrder.isEmpty() && openOrders.isEmpty()) {
            return vo;
        }

        Map<Long, String> nameCache = new HashMap<>();
        Map<Long, Boolean> ownerCache = new HashMap<>();
        List<PromoLineCalc> allAuthorizedLines = new ArrayList<>();

        // 3) 核算 Set A（已实结 + 冻结退款冲减公式 + K1 计提占比与商品 commissionable 守卫）
        if (!settledInRangeByOrder.isEmpty()) {
            Set<Long> settledOrderIds = settledInRangeByOrder.keySet();
            Map<Long, BarOrderBatchDO> settledValidBatchById = new HashMap<>();
            for (List<Long> chunk : BarReportService.chunks(settledOrderIds)) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk))
                        .forEach(b -> {
                            if (!Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled())) {
                                settledValidBatchById.put(b.getId(), b);
                            }
                        });
            }
            // Carbon P2-1：按订单全量加载明细再显式核验所属批次有效性，彻底消除死代码守卫
            Map<Long, BarOrderItemDO> settledItemById = new HashMap<>();
            for (List<Long> chunk : BarReportService.chunks(settledOrderIds)) {
                itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .in(BarOrderItemDO::getOrderId, chunk)
                                .orderByAsc(BarOrderItemDO::getId))
                        .forEach(it -> settledItemById.put(it.getId(), it));
            }

            List<BarRefundDO> allAfterRefunds = new ArrayList<>();
            for (List<Long> chunk : BarReportService.chunks(settledOrderIds)) {
                allAfterRefunds.addAll(refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                        .in(BarRefundDO::getOrderId, chunk)
                        .eq(BarRefundDO::getAfterSettle, true)
                        .orderByAsc(BarRefundDO::getId)));
            }
            Map<Long, List<BarRefundDO>> refundsByOrder = new HashMap<>();
            for (BarRefundDO r : allAfterRefunds) {
                if (r.getOrderId() != null) {
                    refundsByOrder.computeIfAbsent(r.getOrderId(), k -> new ArrayList<>()).add(r);
                }
            }
            Map<Long, List<BarRefundItemDO>> refundLines = allAfterRefunds.isEmpty() ? Map.of() : shareService.linesOf(allAfterRefunds);
            Map<Long, BarPaymentDO> refundPayments = allAfterRefunds.isEmpty() ? Map.of() : shareService.paymentsOf(allAfterRefunds);
            Map<Long, List<BarMemberHook.MemberBack>> memberBacks = allAfterRefunds.isEmpty() ? Map.of() : shareService.memberRefundBacksOf(allAfterRefunds);

            Set<Long> orphanOrderIds = allAfterRefunds.stream()
                    .filter(r -> r.getSettleId() == null)
                    .map(BarRefundDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, Long> lastSettleIdByOrphanOrder = new HashMap<>();
            for (List<Long> chunk : BarReportService.chunks(orphanOrderIds)) {
                settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                                .in(BarOrderSettleDO::getOrderId, chunk)
                                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                                .orderByAsc(BarOrderSettleDO::getId))
                        .forEach(s -> lastSettleIdByOrphanOrder.put(s.getOrderId(), s.getId()));
            }

            for (BarOrderSettleDO s : settledInRangeByOrder.values()) {
                BarOrderDO o = orderMap.get(s.getOrderId());
                if (o == null) {
                    continue;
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
                // Carbon P0-2 / Helium P1-2 / 1.5.0 #13（P1-10）：促销员双轨提成取门槛前 K1 业绩账 basePerfTaken，绝不被桌台满额起算门槛误伤
                Map<Long, Integer> perfDeductedByKey = new HashMap<>();
                for (Map<Long, Integer> pt : replay.basePerfTaken().values()) {
                    pt.forEach((k, v) -> perfDeductedByKey.merge(k, v, Integer::sum));
                }

                List<BarOrderSettleDO.Item> sItems = s.getItems() == null ? List.of() : s.getItems();
                Map<Long, BarOrderSettleDO.Item> sItemByKey = new HashMap<>();
                for (int i = 0; i < sItems.size(); i++) {
                    BarOrderSettleDO.Item si = sItems.get(i);
                    if (si != null && BarOrderItemDO.kindOf(si.getKind()) != BarOrderItemDO.KIND_IN_SET) {
                        sItemByKey.put(BarShareService.key(si, i), si);
                    }
                }

                for (BarShareService.ItemShare x : split.items()) {
                    if (x.isSet()) {
                        continue;
                    }
                    BarOrderItemDO oi = x.itemId() == null ? null : settledItemById.get(x.itemId());
                    BarOrderBatchDO b = (oi != null && oi.getBatchId() != null) ? settledValidBatchById.get(oi.getBatchId()) : null;
                    if (oi != null && b == null) {
                        // 归属于 prepayPending / prepayCanceled 批次，严格剔除
                        continue;
                    }
                    BarOrderSettleDO.Item si = sItemByKey.get(x.key());
                    Long prodId = x.productId() != null ? x.productId() : (oi != null ? oi.getProductId() : null);
                    BarProductDO prod = prodId == null ? null : prodById.get(prodId);

                    Long promoterId = (si != null && si.getPromoterId() != null) ? si.getPromoterId()
                            : (oi != null ? oi.getPromoterId() : null);
                    int pMode = (si != null && si.getPromoCommMode() != null) ? si.getPromoCommMode()
                            : (oi != null && oi.getPromoCommMode() != null ? oi.getPromoCommMode() : 0);
                    int pAmt = (si != null && si.getPromoCommAmount() != null) ? Math.max(0, si.getPromoCommAmount())
                            : (oi != null && oi.getPromoCommAmount() != null ? Math.max(0, oi.getPromoCommAmount()) : 0);
                    int pRate = (si != null && si.getPromoCommRateBp() != null) ? Math.max(0, si.getPromoCommRateBp())
                            : (oi != null && oi.getPromoCommRateBp() != null ? Math.max(0, oi.getPromoCommRateBp()) : 0);
                    boolean isPromoProd = prod != null && Boolean.TRUE.equals(prod.getIsPromoItem());
                    if (promoterId == null && !isPromoProd && pMode <= 0) {
                        continue;
                    }
                    long pid = promoterId == null ? 0L : promoterId;
                    if (allowedUsers != null && (pid <= 0L || !allowedUsers.contains(pid))) {
                        continue;
                    }

                    int origQty = Math.max(0, x.chargeQty());
                    int origNet = Math.max(0, x.share());
                    int deducted = Math.min(origNet, Math.max(0, replay.deducted().getOrDefault(x.key(), 0)));
                    int leftNet = Math.max(0, origNet - deducted);
                    if (origQty <= 0 || origNet <= 0 || leftNet <= 0) {
                        // 全退严格归 0 分尾差，不计入净促销
                        continue;
                    }

                    // K1 计提有效基数：严格遵守商品 commissionable 快照与支付方式计提占比（会员卡/0%自定义方式不发提成，且不受桌台门槛误伤）
                    int origPerf = x.commissionable() ? Math.max(0, split.basePerfOf(x.key())) : 0;
                    int perfDed = x.commissionable() ? Math.min(origPerf, Math.max(0, perfDeductedByKey.getOrDefault(x.key(), 0))) : 0;
                    int leftPerf = Math.max(0, origPerf - perfDed);
                    boolean paidPromoter = pid > 0L && !ownerCache.computeIfAbsent(pid, permService::isOwner);
                    PromoCommCalc cc = calcSettledPromoWithRefund(origQty, origNet, deducted, leftNet, leftPerf,
                            replay.fullCups(x.key()), replay.cupMoneyOf(x.key()),
                            paidPromoter && x.commissionable(), pMode, pAmt, pRate);

                    String promoterName = resolvePromoterName(pid, si != null ? si.getPromoterName() : null,
                            oi != null ? oi.getPromoterName() : null, nameCache);
                    String prodName = firstNonBlank(oi != null ? oi.getProductName() : null, x.productName(),
                            prod != null ? prod.getName() : null, "商品");
                    String specText = firstNonBlank(oi != null ? oi.getSpecText() : null, x.specText(), "", "");
                    LocalDateTime ordAt = b != null && b.getOrderedAt() != null ? b.getOrderedAt() : s.getOperatedAt();

                    allAuthorizedLines.add(new PromoLineCalc(
                            o.getId(), String.format("%05d", o.getId() % 100000),
                            BarReportService.safeTableNo(o.getTableNo()), nz(o.getSubNo()), true,
                            s.getBizDate() != null ? s.getBizDate().toString() : "", ordAt,
                            x.itemId(), prodId == null ? 0L : prodId, prodName, specText,
                            pid, promoterName, cc.netQty, leftNet, pMode,
                            cc.fixedComm, cc.rateComm, cc.fixedComm + cc.rateComm));
                }
            }
        }

        // 4) 核算 Set B（在桌未结订单有效批次；Carbon P2-1 对齐 BarWaiterPerfService 剔除 prepayPending 权重防摊薄）
        if (!openOrders.isEmpty()) {
            Map<Long, BarOrderBatchDO> allOpenBatchById = new HashMap<>();
            for (List<Long> chunk : BarReportService.chunks(openOrders.keySet())) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk))
                        .forEach(b -> {
                            if (b != null && b.getId() != null) {
                                allOpenBatchById.put(b.getId(), b);
                            }
                        });
            }
            Map<Long, List<BarOrderItemDO>> allOpenItemsByOrder = new HashMap<>();
            for (List<Long> chunk : BarReportService.chunks(openOrders.keySet())) {
                itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .in(BarOrderItemDO::getOrderId, chunk)
                                .orderByAsc(BarOrderItemDO::getId))
                        .forEach(it -> {
                            if (openOrders.containsKey(it.getOrderId())) {
                                allOpenItemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
                            }
                        });
            }
            Map<Long, Integer> openSharesByItemId = new HashMap<>();
            List<BarOrderItemDO> validRangeOpenItems = new ArrayList<>();
            for (Map.Entry<Long, List<BarOrderItemDO>> e : allOpenItemsByOrder.entrySet()) {
                BarOrderDO o = openOrders.get(e.getKey());
                List<BarOrderItemDO> orderItems = e.getValue();
                if (o == null || orderItems.isEmpty()) {
                    continue;
                }
                List<BarOrderItemDO> activeItems = orderItems.stream().filter(it -> {
                    BarOrderBatchDO b = it.getBatchId() == null ? null : allOpenBatchById.get(it.getBatchId());
                    return b != null && !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled());
                }).toList();
                boolean hasFilteredBatch = activeItems.size() < orderItems.size();
                openSharesByItemId.putAll(BarWaiterPerfService.allocateOpenOrderShares(o, activeItems, hasFilteredBatch));
                for (BarOrderItemDO it : activeItems) {
                    if (validRangeBatchById.containsKey(it.getBatchId())) {
                        validRangeOpenItems.add(it);
                    }
                }
            }

            for (BarOrderItemDO it : validRangeOpenItems) {
                if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                    continue;
                }
                int activeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                int origQty = Math.max(0, activeQty - Math.min(nz(it.getGiftQuantity()), activeQty));
                if (origQty <= 0) {
                    continue;
                }
                BarProductDO prod = it.getProductId() == null ? null : prodById.get(it.getProductId());
                Long promoterId = it.getPromoterId();
                int pMode = it.getPromoCommMode() == null ? 0 : it.getPromoCommMode();
                int pAmt = it.getPromoCommAmount() == null ? 0 : Math.max(0, it.getPromoCommAmount());
                int pRate = it.getPromoCommRateBp() == null ? 0 : Math.max(0, it.getPromoCommRateBp());
                boolean isPromoProd = prod != null && Boolean.TRUE.equals(prod.getIsPromoItem());
                if (promoterId == null && !isPromoProd && pMode <= 0) {
                    continue;
                }
                long pid = promoterId == null ? 0L : promoterId;
                if (allowedUsers != null && (pid <= 0L || !allowedUsers.contains(pid))) {
                    continue;
                }

                long netAmt = Math.max(0L, openSharesByItemId.getOrDefault(it.getId(), 0));
                if (netAmt <= 0L) {
                    continue;
                }
                boolean itemComm = !Boolean.FALSE.equals(it.getCountMktPerf())
                        && (prod == null || !Boolean.FALSE.equals(prod.getCommissionable()));
                boolean paidPromoter = itemComm && pid > 0L && !ownerCache.computeIfAbsent(pid, permService::isOwner);
                long fixedComm = (paidPromoter && (pMode == 1 || pMode == 3) && pAmt > 0)
                        ? Math.multiplyExact((long) pAmt, origQty) : 0L;
                long rateComm = (paidPromoter && (pMode == 2 || pMode == 3) && pRate > 0)
                        ? BarPerfService.roundDiv(Math.multiplyExact(netAmt, (long) pRate), 10000L) : 0L;

                BarOrderDO o = openOrders.get(it.getOrderId());
                BarOrderBatchDO b = validRangeBatchById.get(it.getBatchId());
                String promoterName = resolvePromoterName(pid, null, it.getPromoterName(), nameCache);
                String prodName = firstNonBlank(it.getProductName(), prod != null ? prod.getName() : null, "商品", "商品");
                String specText = it.getSpecText() == null ? "" : it.getSpecText();

                allAuthorizedLines.add(new PromoLineCalc(
                        o.getId(), String.format("%05d", o.getId() % 100000),
                        BarReportService.safeTableNo(o.getTableNo()), nz(o.getSubNo()), false,
                        b != null && b.getBizDate() != null ? b.getBizDate().toString() : "",
                        b != null ? (b.getOrderedAt() != null ? b.getOrderedAt() : b.getCreateTime()) : o.getOpenedAt(),
                        it.getId(), it.getProductId() == null ? 0L : it.getProductId(), prodName, specText,
                        pid, promoterName, origQty, netAmt, pMode,
                        fixedComm, rateComm, fixedComm + rateComm));
            }
        }

        // 5) 提取授权全量 4 维筛选项（桌台/人员/商品）
        TreeSet<String> tableOptionSet = new TreeSet<>();
        Map<Long, String> staffOptionMap = new LinkedHashMap<>();
        Map<Long, String> productOptionMap = new LinkedHashMap<>();
        for (PromoLineCalc line : allAuthorizedLines) {
            tableOptionSet.add(line.tableNo);
            staffOptionMap.putIfAbsent(line.promoterId, line.promoterName);
            if (line.productId > 0L) {
                productOptionMap.putIfAbsent(line.productId, line.productName);
            }
        }
        vo.setTableOptions(new ArrayList<>(tableOptionSet));
        vo.setStaffOptions(staffOptionMap.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getValue))
                .map(e -> filterOpt(e.getKey(), e.getValue()))
                .toList());
        vo.setProductOptions(productOptionMap.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getValue))
                .map(e -> filterOpt(e.getKey(), e.getValue()))
                .toList());

        // 6) 应用 4 维筛选（桌台 / 人员 / 商品）
        List<PromoLineCalc> filtered = new ArrayList<>();
        for (PromoLineCalc line : allAuthorizedLines) {
            if (tableFilter != null && !tableFilter.equals(line.tableNo)) {
                continue;
            }
            if (staffIdFilter != null && !staffIdFilter.equals(line.promoterId)) {
                continue;
            }
            if (productIdFilter != null && !productIdFilter.equals(line.productId)) {
                continue;
            }
            filtered.add(line);
        }

        if (filtered.isEmpty()) {
            return vo;
        }

        // 7) 批量加载筛选结果涉及订单的桌台订单详情（0 N+1，供「按桌台」点击看订单详情；支持 hideOrderAmount 脱敏）
        Set<Long> involvedOrderIds = filtered.stream().map(l -> l.orderId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, BarReportService.TableStatusOrderRow> orderDetailById = buildOrderDetailMap(involvedOrderIds, orderMap, nameCache, maskOrderAmt);

        // 8) 聚合顶部总计 + 按桌台 + 按人员（个人）
        BarReportService.DeptMetaIndex deptIdx = reportService.buildDeptMetaIndex();
        long totalPromoAmount = 0L;
        int totalPromoQty = 0;
        long totalFixedComm = 0L;
        long totalRateComm = 0L;
        Set<Long> distinctOrders = new HashSet<>();

        Map<String, PromoTableAcc> tableMap = new LinkedHashMap<>();
        Map<Long, PromoStaffAcc> staffMap = new LinkedHashMap<>();

        for (PromoLineCalc line : filtered) {
            totalPromoAmount += line.promoAmount;
            totalPromoQty += line.qty;
            totalFixedComm += line.fixedComm;
            totalRateComm += line.rateComm;
            distinctOrders.add(line.orderId);

            PromoLineRow rowVo = toPromoLineRow(line, showComm);

            PromoTableAcc ta = tableMap.computeIfAbsent(line.tableNo, PromoTableAcc::new);
            ta.orderIds.add(line.orderId);
            ta.itemCount += line.qty;
            ta.promoAmount += line.promoAmount;
            ta.fixedComm += line.fixedComm;
            ta.rateComm += line.rateComm;
            ta.items.add(rowVo);

            PromoStaffAcc sa = staffMap.computeIfAbsent(line.promoterId, k -> {
                if (k <= 0L) {
                    return new PromoStaffAcc(0L, "未指派促销员", false, "",
                            UNASSIGNED_PROMOTER_DEPT_ID, "未指派促销员", "未指派促销员");
                }
                BarReportService.DeptMeta dm = deptIdx.deptOf(k);
                boolean isOwner = ownerCache.computeIfAbsent(k, permService::isOwner);
                return new PromoStaffAcc(k, line.promoterName, isOwner, deptIdx.staffNoOf(k),
                        dm.id(), dm.name(), dm.fullPath());
            });
            sa.orderIds.add(line.orderId);
            sa.tables.add(line.tableNo);
            sa.itemCount += line.qty;
            sa.promoAmount += line.promoAmount;
            sa.fixedComm += line.fixedComm;
            sa.rateComm += line.rateComm;
            sa.items.add(rowVo);
        }

        // 组装「按桌台」列表（按促销金额降序）
        List<PromoTableRow> tableRows = tableMap.values().stream()
                .sorted(Comparator.comparingLong((PromoTableAcc a) -> a.promoAmount).reversed()
                        .thenComparing(Comparator.comparingInt((PromoTableAcc a) -> a.itemCount).reversed())
                        .thenComparing(a -> a.tableNo))
                .map(ta -> {
                    PromoTableRow tr = new PromoTableRow();
                    tr.setTableNo(ta.tableNo);
                    tr.setOrderCount(ta.orderIds.size());
                    tr.setItemCount(ta.itemCount);
                    tr.setPromoAmount(ta.promoAmount);
                    if (showComm) {
                        tr.setFixedCommission(ta.fixedComm);
                        tr.setRateCommission(ta.rateComm);
                        tr.setTotalCommission(ta.fixedComm + ta.rateComm);
                    } else {
                        tr.setFixedCommission(null);
                        tr.setRateCommission(null);
                        tr.setTotalCommission(null);
                    }
                    ta.items.sort(Comparator.comparingLong(PromoLineRow::getPromoAmount).reversed()
                            .thenComparing(r -> r.getOrderId() == null ? 0L : r.getOrderId(), Comparator.reverseOrder()));
                    tr.setItems(ta.items);
                    List<BarReportService.TableStatusOrderRow> orders = ta.orderIds.stream()
                            .map(orderDetailById::get)
                            .filter(Objects::nonNull)
                            .sorted(Comparator.comparing((BarReportService.TableStatusOrderRow r) ->
                                            r.getOpenedAt() == null ? LocalDateTime.MIN : r.getOpenedAt())
                                    .thenComparing(BarReportService.TableStatusOrderRow::getOrderId).reversed())
                            .limit(TABLE_ORDERS_MAX)
                            .toList();
                    tr.setOrders(orders);
                    return tr;
                }).toList();

        // 组装「按人员 - 个人」列表（按促销金额降序）
        List<PromoStaffRow> staffRows = staffMap.values().stream()
                .sorted(Comparator.comparingLong((PromoStaffAcc a) -> a.promoAmount).reversed()
                        .thenComparing(Comparator.comparingInt((PromoStaffAcc a) -> a.itemCount).reversed())
                        .thenComparingLong(a -> a.staffId))
                .map(sa -> {
                    PromoStaffRow sr = new PromoStaffRow();
                    sr.setStaffId(sa.staffId);
                    sr.setStaffName(sa.staffName);
                    sr.setOwner(sa.owner);
                    sr.setStaffNo(sa.staffNo);
                    sr.setDeptId(sa.deptId);
                    sr.setDeptName(sa.deptName);
                    sr.setDeptPath(sa.deptPath);
                    sr.setOrderCount(sa.orderIds.size());
                    sr.setTableCount(sa.tables.size());
                    sr.setItemCount(sa.itemCount);
                    sr.setPromoAmount(sa.promoAmount);
                    if (showComm) {
                        sr.setFixedCommission(sa.fixedComm);
                        sr.setRateCommission(sa.rateComm);
                        sr.setTotalCommission(sa.fixedComm + sa.rateComm);
                    } else {
                        sr.setFixedCommission(null);
                        sr.setRateCommission(null);
                        sr.setTotalCommission(null);
                    }
                    sa.items.sort(Comparator.comparingLong(PromoLineRow::getPromoAmount).reversed()
                            .thenComparing(r -> r.getOrderId() == null ? 0L : r.getOrderId(), Comparator.reverseOrder()));
                    sr.setItems(sa.items);
                    return sr;
                }).toList();

        // 组装「按人员 - 团队」bar_dept 递归子树汇总并按每层促销金额降序 DFS 展开
        List<PromoTeamRow> teamTree = buildPromoDeptTree(deptIdx, staffMap, staffRows, showComm);

        vo.setTotalPromoAmount(totalPromoAmount);
        vo.setTotalPromoQty(totalPromoQty);
        if (showComm) {
            vo.setTotalFixedCommission(totalFixedComm);
            vo.setTotalRateCommission(totalRateComm);
            vo.setTotalCommission(totalFixedComm + totalRateComm);
        }
        vo.setTableCount(tableRows.size());
        vo.setStaffCount(staffRows.size());
        vo.setOrderCount(distinctOrders.size());
        vo.setTables(tableRows);
        vo.setStaffList(staffRows);
        vo.setTeamTree(teamTree);
        return vo;
    }

    /**
     * #13 冻结退款冲减公式 + K1 计提占比对齐（与 BarPerfService 保持 0 分误差）：
     * - 无退款：原份数固定提成 + 原净额比例提成；
     * - 纯按杯整杯退：扣对应退杯份数固定提成 + 退杯净额比例提成；
     * - 非按杯部分退 / 混合退：先扣已退满整杯，剩余部分按 roundDiv(leftNet, base) 等比缩减固定提成；
     * - 全退（leftNet == 0）：调用前置已跳过，严格 0 分尾差归零；
     * - K1 支付方式占比与商品 commissionable 守卫：按剩余有效业绩 leftPerf 折算固定提成（scaleRatio(baseFixed, leftPerf, leftNet)）
     *   并以 leftPerf 计算比例提成（全额会员卡扣卡 / 0% 招待券 / 不计提商品均严格归 0）。
     */
    static PromoCommCalc calcSettledPromoWithRefund(int origQty, int origNet, int deducted, int leftNet, int leftPerf,
                                                    int rawFullCups, int rawCupMoney,
                                                    boolean paidPromoter, int mode, int unitFixed, int rateBp) {
        if (origQty <= 0 || origNet <= 0 || leftNet <= 0) {
            return new PromoCommCalc(0, 0L, 0L);
        }
        int fullCups = Math.min(origQty, Math.max(0, rawFullCups));
        int cupMoney = Math.max(0, rawCupMoney);
        boolean hasFixed = paidPromoter && leftPerf > 0 && (mode == 1 || mode == 3) && unitFixed > 0;
        boolean hasRate = paidPromoter && leftPerf > 0 && (mode == 2 || mode == 3) && rateBp > 0;

        int netQty;
        long baseFixed = 0L;
        if (deducted <= 0) {
            netQty = origQty;
            if (hasFixed) {
                baseFixed = Math.multiplyExact((long) unitFixed, origQty);
            }
        } else if (fullCups > 0 && cupMoney == deducted
                && deducted == BarShareService.cupsWorth(origNet, origQty, fullCups)) {
            // 纯按杯整杯退：精准扣除退杯份数固定提成
            netQty = Math.max(0, origQty - fullCups);
            if (hasFixed && netQty > 0) {
                baseFixed = Math.multiplyExact((long) unitFixed, netQty);
            }
        } else if (fullCups > 0 && cupMoney <= deducted) {
            // 混合退：先扣已退整杯，剩余按 (leftNet / afterCupBase) 等比缩减
            int afterCupQty = Math.max(0, origQty - fullCups);
            int afterCupBase = Math.max(0, origNet - BarShareService.cupsWorth(origNet, origQty, fullCups));
            if (afterCupBase <= 0 || afterCupQty <= 0) {
                netQty = 0;
                baseFixed = 0L;
            } else {
                netQty = (int) Math.max(0L, Math.min(afterCupQty, scaleRatio(afterCupQty, leftNet, afterCupBase)));
                if (hasFixed) {
                    baseFixed = scaleRatio(Math.multiplyExact((long) unitFixed, afterCupQty), leftNet, afterCupBase);
                }
            }
        } else {
            // 非按杯部分退款（或单杯补偿退）：按 roundDiv(leftNet, origNet) 等比缩减
            netQty = (int) Math.max(0L, Math.min(origQty, scaleRatio(origQty, leftNet, origNet)));
            if (hasFixed) {
                baseFixed = scaleRatio(Math.multiplyExact((long) unitFixed, origQty), leftNet, origNet);
            }
        }
        long fixedComm = (!hasFixed || baseFixed <= 0L) ? 0L
                : (leftPerf >= leftNet ? baseFixed : scaleRatio(baseFixed, leftPerf, leftNet));
        long rateComm = hasRate ? BarPerfService.roundDiv(Math.multiplyExact((long) leftPerf, (long) rateBp), 10000L) : 0L;
        return new PromoCommCalc(Math.max(1, netQty), fixedComm, rateComm);
    }

    private List<PromoTeamRow> buildPromoDeptTree(BarReportService.DeptMetaIndex deptIdx,
                                                  Map<Long, PromoStaffAcc> staffMap,
                                                  List<PromoStaffRow> sortedStaffRows,
                                                  boolean showComm) {
        Map<Long, PromoStaffRow> staffRowById = sortedStaffRows.stream()
                .collect(Collectors.toMap(PromoStaffRow::getStaffId, r -> r, (a, b) -> a));

        Map<Long, DeptTreeNode> nodes = new LinkedHashMap<>();
        for (BarReportService.DeptMeta dm : deptIdx.byId.values()) {
            nodes.put(dm.id(), new DeptTreeNode(dm.id(), dm.name(), dm.fullPath(), dm.parentId(), dm.sort()));
        }
        // 挂载直属员工，并为缺失的默认/未分配/未指派分组建根节点
        for (PromoStaffAcc sa : staffMap.values()) {
            PromoStaffRow sr = staffRowById.get(sa.staffId);
            if (sr == null) {
                continue;
            }
            DeptTreeNode node = nodes.computeIfAbsent(sa.deptId, k ->
                    new DeptTreeNode(sa.deptId, sa.deptName, sa.deptPath, 0L, Integer.MAX_VALUE));
            node.directMembers.add(sr);
            node.directOrderIds.addAll(sa.orderIds);
            node.directItemCount += sa.itemCount;
            node.directPromoAmount += sa.promoAmount;
            node.directFixedComm += sa.fixedComm;
            node.directRateComm += sa.rateComm;
        }

        // 建立父子关系（防坏数据环路）
        List<DeptTreeNode> roots = new ArrayList<>();
        for (DeptTreeNode n : nodes.values()) {
            if (n.parentId != null && n.parentId > 0L && !n.parentId.equals(n.deptId) && nodes.containsKey(n.parentId)
                    && !createsCycle(n.deptId, n.parentId, nodes)) {
                nodes.get(n.parentId).children.add(n);
            } else {
                roots.add(n);
            }
        }

        // 后序汇总整棵子树指标并剪枝空分支
        List<DeptTreeNode> activeRoots = new ArrayList<>();
        for (DeptTreeNode r : roots) {
            aggregateDeptTree(r, new HashSet<>());
            if (r.totalMemberCount > 0 || r.totalPromoAmount > 0L) {
                activeRoots.add(r);
            }
        }
        activeRoots.sort(DEPT_NODE_COMP);

        // 前序 DFS 展平为带 depth / ancestorIds / hasChildren 的树表，100% 兼容微信小程序零自递归组件
        List<PromoTeamRow> out = new ArrayList<>();
        for (DeptTreeNode r : activeRoots) {
            flattenDeptTree(r, 1, List.of(), out, showComm);
        }
        return out;
    }

    private static final Comparator<DeptTreeNode> DEPT_NODE_COMP =
            Comparator.comparingLong((DeptTreeNode n) -> n.totalPromoAmount).reversed()
                    .thenComparingInt(n -> n.sort)
                    .thenComparingLong(n -> n.deptId);

    private static boolean createsCycle(Long childId, Long parentId, Map<Long, DeptTreeNode> nodes) {
        Long cur = parentId;
        Set<Long> seen = new HashSet<>();
        while (cur != null && cur > 0L && seen.add(cur)) {
            if (cur.equals(childId)) {
                return true;
            }
            DeptTreeNode p = nodes.get(cur);
            cur = p == null ? null : p.parentId;
        }
        return false;
    }

    private static void aggregateDeptTree(DeptTreeNode node, Set<Long> visited) {
        if (!visited.add(node.deptId)) {
            return;
        }
        node.directMembers.sort(Comparator.comparingLong(PromoStaffRow::getPromoAmount).reversed()
                .thenComparing(Comparator.comparingInt(PromoStaffRow::getItemCount).reversed())
                .thenComparingLong(PromoStaffRow::getStaffId));
        node.totalOrderIds.addAll(node.directOrderIds);
        node.totalMemberCount = node.directMembers.size();
        node.totalItemCount = node.directItemCount;
        node.totalPromoAmount = node.directPromoAmount;
        node.totalFixedComm = node.directFixedComm;
        node.totalRateComm = node.directRateComm;

        List<DeptTreeNode> activeChildren = new ArrayList<>();
        for (DeptTreeNode c : node.children) {
            aggregateDeptTree(c, visited);
            if (c.totalMemberCount > 0 || c.totalPromoAmount > 0L) {
                activeChildren.add(c);
                node.totalOrderIds.addAll(c.totalOrderIds);
                node.totalMemberCount += c.totalMemberCount;
                node.totalItemCount += c.totalItemCount;
                node.totalPromoAmount += c.totalPromoAmount;
                node.totalFixedComm += c.totalFixedComm;
                node.totalRateComm += c.totalRateComm;
            }
        }
        activeChildren.sort(DEPT_NODE_COMP);
        node.activeChildren = activeChildren;
    }

    private static void flattenDeptTree(DeptTreeNode node, int depth, List<Long> ancestors,
                                        List<PromoTeamRow> out, boolean showComm) {
        PromoTeamRow row = new PromoTeamRow();
        row.setDeptId(node.deptId);
        row.setDeptName(node.deptName);
        row.setFullPath(node.fullPath);
        row.setParentId(node.parentId == null ? 0L : node.parentId);
        row.setDepth(depth);
        row.setAncestorIds(new ArrayList<>(ancestors));
        row.setHasChildren(!node.activeChildren.isEmpty());
        row.setMemberCount(node.totalMemberCount);
        row.setDirectMemberCount(node.directMembers.size());
        row.setOrderCount(node.totalOrderIds.size());
        row.setItemCount(node.totalItemCount);
        row.setPromoAmount(node.totalPromoAmount);
        if (showComm) {
            row.setFixedCommission(node.totalFixedComm);
            row.setRateCommission(node.totalRateComm);
            row.setTotalCommission(node.totalFixedComm + node.totalRateComm);
        } else {
            row.setFixedCommission(null);
            row.setRateCommission(null);
            row.setTotalCommission(null);
        }
        row.setDirectMembers(node.directMembers);
        out.add(row);

        List<Long> nextAnc = new ArrayList<>(ancestors.size() + 1);
        nextAnc.addAll(ancestors);
        nextAnc.add(node.deptId);
        for (DeptTreeNode c : node.activeChildren) {
            flattenDeptTree(c, depth + 1, nextAnc, out, showComm);
        }
    }

    // =========================================================================
    // 3. #14 优惠汇总表（GET /bar/report/discount）
    // =========================================================================

    public DiscountReportVO discountReport(String fromDateStr, String toDateStr, String keywordRaw) {
        reportService.requireReportAccess("优惠汇总表", "rpt_discount");
        LocalDate today = bizDayService.today();
        DateRange range = reportService.resolveRange(fromDateStr, toDateStr, today);

        BarPermService.Perms curPerms = permService.current();
        // Helium P2-4 fail-closed：非店主且非平台只读一律脱敏手机号与礼券码
        boolean maskPhone = curPerms == null || (!curPerms.isOwner() && !curPerms.isReadOnly());
        boolean maskOrderAmt = shouldMaskOrderAmount(curPerms);
        String kw = (keywordRaw == null || keywordRaw.isBlank()) ? "" : keywordRaw.trim().toLowerCase(Locale.ROOT);

        DiscountReportVO vo = new DiscountReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setMaxRangeDays(reportService.effectiveMaxRangeDays());
        vo.setPhoneMasked(maskPhone);
        vo.setOrderAmountMasked(maskOrderAmt);

        // ---------- Part A：Tab「折扣」（实体/代金券优惠 + 折扣优惠 + 抹零优惠，0 双算） ----------

        // 1) 加载区间内有效结清/反结账记录（已过滤 creditPending=true），抵消同区间内成对 (S, V)
        List<BarOrderSettleDO> rawSettles = settleService.listByDates(range);
        Set<Long> settleIdsInRange = rawSettles.stream()
                .filter(BarSettleService::isSettle).map(BarOrderSettleDO::getId).collect(Collectors.toSet());
        Set<Long> reversedInRange = rawSettles.stream()
                .filter(BarSettleService::isReopen).map(BarOrderSettleDO::getRefId)
                .filter(Objects::nonNull).collect(Collectors.toSet());

        List<BarOrderSettleDO> netSettles = new ArrayList<>();
        Set<Long> settleOrderIds = new LinkedHashSet<>();
        // 1.5.3 #6（Helium P2-4 + Carbon P1-5）：仅正向未冲销结清记录纳入已结去重集，跨日反结账单（仅 V 行）不再阻断当日在桌新核代金券展示
        Set<Long> activeSettledOrderIds = new LinkedHashSet<>();
        for (BarOrderSettleDO s : rawSettles) {
            if (BarSettleService.isSettle(s) && reversedInRange.contains(s.getId())) {
                continue;
            }
            if (BarSettleService.isReopen(s) && s.getRefId() != null && settleIdsInRange.contains(s.getRefId())) {
                continue;
            }
            netSettles.add(s);
            if (s.getOrderId() != null) {
                settleOrderIds.add(s.getOrderId());
                if (BarSettleService.isSettle(s)) {
                    activeSettledOrderIds.add(s.getOrderId());
                }
            }
        }

        // 2) 加载区间内非实收自定义券支付与退款（桶 1c：自定义不计实收券，与 bizReport.nonRevAmount 同源）
        List<BarPaymentDO> rangePayments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ge(BarPaymentDO::getBizDate, range.from())
                .le(BarPaymentDO::getBizDate, range.to())
                .ne(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                .eq(BarPaymentDO::getCountInRev, false)
                .orderByAsc(BarPaymentDO::getId));
        List<BarRefundDO> rangeRefunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, range.from())
                .le(BarRefundDO::getBizDate, range.to())
                .ne(BarRefundDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                .orderByAsc(BarRefundDO::getId));
        // Helium P2-2：同步补查 payMethodId == null 的非实收退款原支付，确保全退 key 精确抵消
        Set<Long> maybeNonRevRefPayIds = rangeRefunds.stream()
                .filter(r -> r.getPaymentId() != null && (r.getCountInRev() == null
                        || (Boolean.FALSE.equals(r.getCountInRev()) && r.getPayMethodId() == null)))
                .map(BarRefundDO::getPaymentId).collect(Collectors.toSet());
        Map<Long, BarPaymentDO> origPayById = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(maybeNonRevRefPayIds)) {
            paymentMapper.selectBatchIds(chunk).forEach(p -> {
                if (p != null && p.getId() != null) {
                    origPayById.put(p.getId(), p);
                }
            });
        }

        Map<String, NonRevVoucherAcc> nonRevByOrderMethod = new LinkedHashMap<>();
        Set<Long> nonRevOrderIds = new LinkedHashSet<>();
        for (BarPaymentDO p : rangePayments) {
            if (p.countsInRevenue()) {
                continue;
            }
            long amt = nz(p.getAmount());
            if (amt == 0L) {
                continue;
            }
            Long oid = p.getOrderId();
            if (oid != null) {
                nonRevOrderIds.add(oid);
            }
            String name = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
            String key = (oid == null ? "0" : oid) + ":" + (p.getPayMethodId() != null ? "id:" + p.getPayMethodId() : "n:" + name);
            NonRevVoucherAcc acc = nonRevByOrderMethod.computeIfAbsent(key,
                    k -> new NonRevVoucherAcc(oid, name, p.getBizDate(), p.getPaidAt()));
            acc.amount += amt;
        }
        for (BarRefundDO r : rangeRefunds) {
            BarPaymentDO orig = r.getPaymentId() == null ? null : origPayById.get(r.getPaymentId());
            boolean inRev = r.getCountInRev() != null
                    ? r.countsInRevenue()
                    : (orig != null ? orig.countsInRevenue() : r.countsInRevenue());
            if (inRev) {
                continue;
            }
            long amt = nz(r.getAmount());
            if (amt == 0L) {
                continue;
            }
            Long oid = r.getOrderId();
            if (oid != null) {
                nonRevOrderIds.add(oid);
            }
            Long pmId = r.getPayMethodId() != null ? r.getPayMethodId() : (orig != null ? orig.getPayMethodId() : null);
            String pmName = r.getPayMethodName() != null ? r.getPayMethodName() : (orig != null ? orig.getPayMethodName() : null);
            String name = BarPayMethodService.displayName(pmName, r.getMethod(), orig != null ? orig.getGrouponPlatform() : null);
            String key = (oid == null ? "0" : oid) + ":" + (pmId != null ? "id:" + pmId : "n:" + name);
            NonRevVoucherAcc acc = nonRevByOrderMethod.computeIfAbsent(key,
                    k -> new NonRevVoucherAcc(oid, name, r.getBizDate(), r.getRefundedAt()));
            acc.amount -= amt;
        }

        // 3) 批量加载结清订单 + 关联门店代金券与团购代金券名称（0 N+1）
        Set<Long> allDiscountOrderIds = new LinkedHashSet<>(settleOrderIds);
        allDiscountOrderIds.addAll(nonRevOrderIds);
        Map<Long, BarOrderDO> orderMap = new HashMap<>();
        reportService.loadOrdersInto(allDiscountOrderIds, orderMap);

        Map<Long, List<BarMemberCouponDO>> usedVouchersByOrder = new HashMap<>();
        Map<Long, List<BarPaymentDO>> grouponVouchersByOrder = new HashMap<>();
        if (!settleOrderIds.isEmpty()) {
            for (List<Long> chunk : BarReportService.chunks(settleOrderIds)) {
                memberCouponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                                .in(BarMemberCouponDO::getUsedOrderId, chunk)
                                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                                .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                                .orderByAsc(BarMemberCouponDO::getId))
                        .forEach(c -> {
                            if (c.getUsedOrderId() != null) {
                                usedVouchersByOrder.computeIfAbsent(c.getUsedOrderId(), k -> new ArrayList<>()).add(c);
                            }
                        });
                paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                                .in(BarPaymentDO::getOrderId, chunk)
                                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                                .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_VOUCHER)
                                .orderByAsc(BarPaymentDO::getId))
                        .forEach(p -> {
                            if (p.getOrderId() != null) {
                                grouponVouchersByOrder.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>()).add(p);
                            }
                        });
            }
        }

        // 预先查全部礼券模板名称，供门店代金券及 Tab「礼券」共用（单店模板数极小，单次批量查）
        Map<Long, BarCouponTemplateDO> tplById = couponTemplateMapper.selectList().stream()
                .collect(Collectors.toMap(BarCouponTemplateDO::getId, t -> t, (a, b) -> a));

        long voucherTotal = 0L;
        long discountTotal = 0L;
        long wipeTotal = 0L;
        List<DiscountItemRow> voucherItems = new ArrayList<>();
        List<DiscountItemRow> discountItems = new ArrayList<>();
        List<DiscountItemRow> wipeItems = new ArrayList<>();

        for (BarOrderSettleDO s : netSettles) {
            int sign = BarSettleService.sign(s);
            boolean reversed = sign < 0;
            Long oid = s.getOrderId();
            BarOrderDO order = oid == null ? null : orderMap.get(oid);
            String tableNo = BarReportService.safeTableNo(
                    s.getTableNo() != null && !s.getTableNo().isBlank() ? s.getTableNo() : (order != null ? order.getTableNo() : null));
            String bizDate = s.getBizDate() == null ? "" : s.getBizDate().toString();
            LocalDateTime opAt = s.getOperatedAt();

            // 【Helium P1-5 / Carbon P1-3 纯冻结列不可变零双算核心】
            // 1) 新单（voucher_off > 0）：直接读独立冻结列 voucher_off 与 reduce_off；
            // 2) 老单/无券单（voucher_off == 0）：严禁依赖可变活表 bar_member_coupon 反推金额（防跨日反结账补核/撤券倒算历史快照），
            //    改由结清冻结列严格推导纯手动减免上限 maxManualReduce = min(afterRate, reduce_amount)，
            //    仅当 rawReduceCol > maxManualReduce 时差值必为 pre-1.4.0 混存的门店代金券额；bar_member_coupon 仅作展示券名参考。
            List<BarMemberCouponDO> orderVouchers = oid == null ? List.of() : usedVouchersByOrder.getOrDefault(oid, List.of());
            int rawVoucherCol = Math.max(0, nz(s.getVoucherOff()));
            int rawReduceCol = Math.max(0, nz(s.getReduceOff()));
            int effVoucherOff;
            int effManualReduce;
            if (rawVoucherCol > 0) {
                effVoucherOff = rawVoucherCol;
                effManualReduce = rawReduceCol;
            } else {
                long normal = Math.max(0L, (long) nz(s.getTotalAmount()) - nz(s.getGrouponAmount()) - Math.max(0, nz(s.getMemberPriceOff())));
                int rate = s.getDiscountRate() == null ? 100 : s.getDiscountRate();
                long afterRate = (Math.multiplyExact(normal, (long) rate) + 50L) / 100L;
                int maxManualReduce = (int) Math.min(Integer.MAX_VALUE, Math.min(afterRate, Math.max(0L, (long) nz(s.getReduceAmount()))));
                if (rawReduceCol > maxManualReduce) {
                    effVoucherOff = rawReduceCol - maxManualReduce;
                    effManualReduce = maxManualReduce;
                } else {
                    effVoucherOff = 0;
                    effManualReduce = rawReduceCol;
                }
            }

            // 桶 1a：门店会员代金券
            if (effVoucherOff > 0) {
                long amt = (long) sign * effVoucherOff;
                voucherTotal += amt;
                String scheme = summarizeVoucherNames(orderVouchers, tplById, "门店会员代金券");
                voucherItems.add(discountRow(oid, tableNo, bizDate, opAt, "门店代金券", scheme, amt, reversed));
            }

            // 桶 1b：团购代金券让利
            int gOff = Math.max(0, nz(s.getGrouponOff()));
            if (gOff > 0) {
                long amt = (long) sign * gOff;
                voucherTotal += amt;
                String scheme = summarizeGrouponNames(oid == null ? List.of() : grouponVouchersByOrder.getOrDefault(oid, List.of()));
                voucherItems.add(discountRow(oid, tableNo, bizDate, opAt, "团购代金券", scheme, amt, reversed));
            }

            // 桶 2a：手动打折
            int rateOff = Math.max(0, nz(s.getRateOff()));
            if (rateOff > 0) {
                long amt = (long) sign * rateOff;
                discountTotal += amt;
                String scheme = formatManualRateName(s.getDiscountRate());
                discountItems.add(discountRow(oid, tableNo, bizDate, opAt, "手动打折", scheme, amt, reversed));
            }

            // 桶 2b：活动折扣 / 满减（多活动叠加展开）
            int promoOff = Math.max(0, nz(s.getPromoOff()));
            if (promoOff > 0) {
                List<BarOrderSettleDO.PromoSnap> snaps = s.getPromosJson();
                if (snaps != null && !snaps.isEmpty()) {
                    long snapAdded = 0L;
                    for (BarOrderSettleDO.PromoSnap snap : snaps) {
                        int pOff = Math.max(0, nz(snap.getOff()));
                        if (pOff <= 0) {
                            continue;
                        }
                        long amt = (long) sign * pOff;
                        snapAdded += amt;
                        String scheme = firstNonBlank(snap.getName(), s.getPromoName(), "活动折扣", "活动折扣");
                        discountItems.add(discountRow(oid, tableNo, bizDate, opAt, "活动折扣", scheme, amt, reversed));
                    }
                    long expected = (long) sign * promoOff;
                    if (snapAdded != expected) {
                        discountItems.add(discountRow(oid, tableNo, bizDate, opAt, "活动折扣",
                                firstNonBlank(s.getPromoName(), "活动折扣", "活动折扣", "活动折扣"),
                                expected - snapAdded, reversed));
                    }
                    discountTotal += expected;
                } else {
                    long amt = (long) sign * promoOff;
                    discountTotal += amt;
                    String scheme = firstNonBlank(s.getPromoName(), "活动折扣", "活动折扣", "活动折扣");
                    discountItems.add(discountRow(oid, tableNo, bizDate, opAt, "活动折扣", scheme, amt, reversed));
                }
            }

            // 桶 2c：会员价差
            int memberPriceOff = Math.max(0, nz(s.getMemberPriceOff()));
            if (memberPriceOff > 0) {
                long amt = (long) sign * memberPriceOff;
                discountTotal += amt;
                discountItems.add(discountRow(oid, tableNo, bizDate, opAt, "会员价", "会员专属价", amt, reversed));
            }

            // 桶 3a：手动减免（已剥离门店代金券）
            if (effManualReduce > 0) {
                long amt = (long) sign * effManualReduce;
                wipeTotal += amt;
                wipeItems.add(discountRow(oid, tableNo, bizDate, opAt, "手动减免", "手动减免", amt, reversed));
            }

            // 桶 3b：抹零（区分自动抹零与手动抹零）
            int wipeOff = Math.max(0, nz(s.getWipeOff()));
            if (wipeOff > 0) {
                long amt = (long) sign * wipeOff;
                wipeTotal += amt;
                boolean isAutoWipe = !Boolean.TRUE.equals(s.getWipeZero());
                String tag = isAutoWipe ? "自动抹零" : "手动抹零";
                wipeItems.add(discountRow(oid, tableNo, bizDate, opAt, tag, tag, amt, reversed));
            }
        }

        // 桶 1c：自定义不计实收券
        for (NonRevVoucherAcc acc : nonRevByOrderMethod.values()) {
            if (acc.amount == 0L) {
                continue;
            }
            voucherTotal += acc.amount;
            BarOrderDO order = acc.orderId == null ? null : orderMap.get(acc.orderId);
            String tableNo = BarReportService.safeTableNo(order != null ? order.getTableNo() : null);
            String bizDate = acc.bizDate == null ? "" : acc.bizDate.toString();
            voucherItems.add(discountRow(acc.orderId, tableNo, bizDate, acc.operatedAt,
                    "自定义非实收券", acc.name, acc.amount, acc.amount < 0L));
        }

        // ---------- 预查询 Tab「礼券」发券与核销明细（1.5.3 #6：优先按 biz_date / used_biz_date 对齐推进后营业日，历史空值回退 CUT_HOUR 窗口） ----------
        LocalDateTime bizStart = range.from().atTime(BarBizDayService.CUT_HOUR, 0);
        LocalDateTime bizEnd = range.to().plusDays(1).atTime(BarBizDayService.CUT_HOUR, 0);

        // 1.5.3 #6（Carbon P1-5）：发券统计排除撤充作废（STATUS_VOIDED）与撤充冻结（STATUS_UNDO_FROZEN），与会员券列表同口径防虚增
        List<BarMemberCouponDO> issuedCoupons = memberCouponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .notIn(BarMemberCouponDO::getStatus, List.of(BarMemberCouponDO.STATUS_VOIDED, BarMemberCouponDO.STATUS_UNDO_FROZEN))
                .and(w -> w.between(BarMemberCouponDO::getBizDate, range.from(), range.to())
                        .or(o -> o.isNull(BarMemberCouponDO::getBizDate)
                                .ge(BarMemberCouponDO::getCreateTime, bizStart)
                                .lt(BarMemberCouponDO::getCreateTime, bizEnd)))
                .orderByDesc(BarMemberCouponDO::getCreateTime)
                .orderByDesc(BarMemberCouponDO::getId));

        List<BarMemberCouponDO> redeemedCoupons = memberCouponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .and(w -> w.between(BarMemberCouponDO::getUsedBizDate, range.from(), range.to())
                        .or(o -> o.isNull(BarMemberCouponDO::getUsedBizDate)
                                .ge(BarMemberCouponDO::getUsedAt, bizStart)
                                .lt(BarMemberCouponDO::getUsedAt, bizEnd)))
                .orderByDesc(BarMemberCouponDO::getUsedAt)
                .orderByDesc(BarMemberCouponDO::getId));

        // 1.5.3 #6：将尚未写 bar_order_settle 的在桌进行中订单（含关自动清台验券抵清留桌单、跨日反结账当日补核单）已核销门店代金券一并纳入 Tab「折扣 → 实体/代金券」（严格排除正向结清 activeSettledOrderIds 零双算）
        Map<Long, List<BarMemberCouponDO>> openOrderVouchers = new LinkedHashMap<>();
        for (BarMemberCouponDO c : redeemedCoupons) {
            if (!Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(c.getCouponType())) {
                continue;
            }
            Long oid = c.getUsedOrderId();
            if (oid == null || activeSettledOrderIds.contains(oid)) {
                continue;
            }
            if (nz(c.getUsedDiscountAmount()) <= 0) {
                continue;
            }
            openOrderVouchers.computeIfAbsent(oid, k -> new ArrayList<>()).add(c);
        }
        if (!openOrderVouchers.isEmpty()) {
            Set<Long> missingOpenIds = openOrderVouchers.keySet().stream()
                    .filter(id -> !orderMap.containsKey(id)).collect(Collectors.toSet());
            if (!missingOpenIds.isEmpty()) {
                reportService.loadOrdersInto(missingOpenIds, orderMap);
            }
            for (Map.Entry<Long, List<BarMemberCouponDO>> entry : openOrderVouchers.entrySet()) {
                Long oid = entry.getKey();
                BarOrderDO order = orderMap.get(oid);
                if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
                    continue;
                }
                List<BarMemberCouponDO> vList = entry.getValue();
                long amt = 0L;
                LocalDateTime latestUsedAt = null;
                LocalDate latestUsedBiz = null;
                for (BarMemberCouponDO vc : vList) {
                    amt += Math.max(0L, nz(vc.getUsedDiscountAmount()));
                    if (vc.getUsedAt() != null && (latestUsedAt == null || vc.getUsedAt().isAfter(latestUsedAt))) {
                        latestUsedAt = vc.getUsedAt();
                    }
                    LocalDate ub = vc.getUsedBizDate() != null ? vc.getUsedBizDate()
                            : (vc.getUsedAt() == null ? null : BarBizDayService.naturalDate(vc.getUsedAt()));
                    if (ub != null && (latestUsedBiz == null || ub.isAfter(latestUsedBiz))) {
                        latestUsedBiz = ub;
                    }
                }
                if (amt <= 0L) {
                    continue;
                }
                voucherTotal += amt;
                String tableNo = BarReportService.safeTableNo(order.getTableNo());
                String bizDate = latestUsedBiz == null ? "" : latestUsedBiz.toString();
                String scheme = summarizeVoucherNames(vList, tplById, "门店会员代金券");
                voucherItems.add(discountRow(oid, tableNo, bizDate, latestUsedAt, "门店代金券", scheme, amt, false));
            }
        }

        Comparator<DiscountItemRow> discRowComp = Comparator
                .comparing((DiscountItemRow r) -> r.getOperatedAt() == null ? LocalDateTime.MIN : r.getOperatedAt()).reversed()
                .thenComparing(r -> r.getOrderId() == null ? 0L : r.getOrderId(), Comparator.reverseOrder());
        voucherItems.sort(discRowComp);
        discountItems.sort(discRowComp);
        wipeItems.sort(discRowComp);

        // ---------- Part B：Tab「礼券」（发券 + 核销） ----------

        // 批量加载关联会员卡、操作人名称、核销订单（沿 mergedInto 追最终主单计算净消费）
        Set<Long> cardIds = new LinkedHashSet<>();
        Set<Long> redeemRawOrderIds = new LinkedHashSet<>();
        for (BarMemberCouponDO c : issuedCoupons) {
            if (c.getCardId() != null) {
                cardIds.add(c.getCardId());
            }
            if (c.getUsedOrderId() != null) {
                redeemRawOrderIds.add(c.getUsedOrderId());
            }
        }
        for (BarMemberCouponDO c : redeemedCoupons) {
            if (c.getCardId() != null) {
                cardIds.add(c.getCardId());
            }
            if (c.getUsedOrderId() != null) {
                redeemRawOrderIds.add(c.getUsedOrderId());
            }
        }

        Map<Long, BarMemberCardDO> cardById = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(cardIds)) {
            memberCardMapper.selectBatchIds(chunk).forEach(card -> {
                if (card != null && card.getId() != null) {
                    cardById.put(card.getId(), card);
                }
            });
        }

        // 加载核销订单并沿 mergedInto 解析最终存活主单（最多 20 层防环），确保同单多券去重不虚增拉动消费
        reportService.loadOrdersInto(redeemRawOrderIds, orderMap);
        for (int depth = 0; depth < 20; depth++) {
            Set<Long> missing = new LinkedHashSet<>();
            for (BarOrderDO o : orderMap.values()) {
                if (Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())
                        && o.getMergedInto() != null && !orderMap.containsKey(o.getMergedInto())) {
                    missing.add(o.getMergedInto());
                }
            }
            if (missing.isEmpty()) {
                break;
            }
            reportService.loadOrdersInto(missing, orderMap);
        }

        Map<Long, Long> effectiveRedeemOrderMap = new HashMap<>();
        Set<Long> survivingRedeemOrderIds = new LinkedHashSet<>();
        for (Long rawId : redeemRawOrderIds) {
            Long cur = rawId;
            Set<Long> seen = new HashSet<>();
            while (cur != null && seen.add(cur)) {
                BarOrderDO o = orderMap.get(cur);
                if (o == null || !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus()) || o.getMergedInto() == null) {
                    break;
                }
                cur = o.getMergedInto();
            }
            if (cur != null) {
                effectiveRedeemOrderMap.put(rawId, cur);
                survivingRedeemOrderIds.add(cur);
            }
        }
        Map<Long, Long> consumeBySurvivingOrder = computeOrdersNetConsume(survivingRedeemOrderIds, orderMap);

        Map<Long, String> nameCache = new HashMap<>();

        // 1) 组装 Tab「礼券 - 发券」按会员聚合 + 姓名/手机号筛选（非店主严防前缀子串枚举）
        Map<String, IssuedMemberAcc> issuedMemberMap = new LinkedHashMap<>();
        int issuedTotalCount = 0;
        int issuedTopupCount = 0;
        int issuedManualCount = 0;

        for (BarMemberCouponDO c : issuedCoupons) {
            BarMemberCardDO card = c.getCardId() == null ? null : cardById.get(c.getCardId());
            String memberName = card != null && card.getName() != null && !card.getName().isBlank()
                    ? card.getName().trim() : "未命名会员";
            String rawPhone = card != null && card.getPhone() != null && !card.getPhone().isBlank()
                    ? card.getPhone().trim() : (c.getPhone() == null ? "" : c.getPhone().trim());
            String displayPhone = maskPhone ? maskPhoneTail(rawPhone) : rawPhone;

            if (!kw.isEmpty() && !matchMemberKeyword(kw, memberName, rawPhone, displayPhone, maskPhone)) {
                continue;
            }

            String mKey = c.getCardId() != null ? ("c:" + c.getCardId()) : ("p:" + rawPhone);
            IssuedMemberAcc ma = issuedMemberMap.computeIfAbsent(mKey,
                    k -> new IssuedMemberAcc(c.getCardId(), memberName, displayPhone));

            boolean isManual = Integer.valueOf(BarMemberCouponDO.ISSUE_MANUAL).equals(c.getIssueSource())
                    || (c.getIssueSource() == null && c.getTopupTxnId() == null);
            issuedTotalCount++;
            ma.issuedCount++;
            if (isManual) {
                issuedManualCount++;
                ma.manualIssuedCount++;
            } else {
                issuedTopupCount++;
                ma.topupIssuedCount++;
            }
            if (c.getCreateTime() != null && (ma.latestIssuedAt == null || c.getCreateTime().isAfter(ma.latestIssuedAt))) {
                ma.latestIssuedAt = c.getCreateTime();
            }

            CouponItemRow itemRow = toCouponItemRow(c, tplById, memberName, displayPhone, today, nameCache, maskPhone);
            int st = c.getStatus() == null ? BarMemberCouponDO.STATUS_UNUSED : c.getStatus();
            if (st == BarMemberCouponDO.STATUS_USED) {
                ma.usedCount++;
                ma.usedCoupons.add(itemRow);
            } else if (st == BarMemberCouponDO.STATUS_UNUSED
                    && (c.getExpireDate() == null || !c.getExpireDate().isBefore(today))) {
                ma.unusedCount++;
                ma.unusedCoupons.add(itemRow);
            } else {
                ma.otherCount++;
                ma.unusedCoupons.add(itemRow);
            }
        }

        List<DiscountCouponMemberRow> issuedMembers = issuedMemberMap.values().stream()
                .sorted(Comparator.comparingInt((IssuedMemberAcc a) -> a.issuedCount).reversed()
                        .thenComparing((IssuedMemberAcc a) -> a.latestIssuedAt == null ? LocalDateTime.MIN : a.latestIssuedAt,
                                Comparator.reverseOrder()))
                .map(IssuedMemberAcc::toRow)
                .toList();

        // 2) 组装 Tab「礼券 - 核销」按核销主单分组（同单多券拉动消费严格去重！）
        Map<String, RedeemOrderAcc> redeemOrderMap = new LinkedHashMap<>();
        int redeemTotalCount = 0;
        long redeemVoucherTotal = 0L;

        for (BarMemberCouponDO c : redeemedCoupons) {
            BarMemberCardDO card = c.getCardId() == null ? null : cardById.get(c.getCardId());
            String memberName = card != null && card.getName() != null && !card.getName().isBlank()
                    ? card.getName().trim() : "未命名会员";
            String rawPhone = card != null && card.getPhone() != null && !card.getPhone().isBlank()
                    ? card.getPhone().trim() : (c.getPhone() == null ? "" : c.getPhone().trim());
            String displayPhone = maskPhone ? maskPhoneTail(rawPhone) : rawPhone;

            Long rawOid = c.getUsedOrderId();
            Long effOid = rawOid == null ? null : effectiveRedeemOrderMap.getOrDefault(rawOid, rawOid);
            BarOrderDO effOrder = effOid == null ? null : orderMap.get(effOid);
            String oKey = effOid != null ? ("o:" + effOid) : ("c:" + c.getId());

            RedeemOrderAcc ra = redeemOrderMap.computeIfAbsent(oKey, k -> {
                String tno = BarReportService.safeTableNo(effOrder != null ? effOrder.getTableNo() : null);
                long consume = (maskOrderAmt || effOid == null) ? 0L : consumeBySurvivingOrder.getOrDefault(effOid, 0L);
                LocalDate bd = c.getUsedBizDate() != null ? c.getUsedBizDate()
                        : (c.getUsedAt() == null ? null : BarBizDayService.naturalDate(c.getUsedAt()));
                return new RedeemOrderAcc(effOid, effOid == null ? "" : String.format("%05d", effOid % 100000),
                        tno, bd == null ? "" : bd.toString(), consume);
            });

            redeemTotalCount++;
            ra.couponCount++;
            if (Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(c.getCouponType())) {
                ra.voucherCouponCount++;
                long off = Math.max(0L, nz(c.getUsedDiscountAmount()));
                ra.voucherDiscountAmount += off;
                redeemVoucherTotal += off;
            } else {
                ra.productCouponCount++;
            }
            if (!memberName.isBlank()) {
                ra.memberNames.add(memberName);
            }
            if (!displayPhone.isBlank()) {
                ra.memberPhones.add(displayPhone);
            }
            if (c.getUsedAt() != null && (ra.latestUsedAt == null || c.getUsedAt().isAfter(ra.latestUsedAt))) {
                ra.latestUsedAt = c.getUsedAt();
            }
            ra.coupons.add(toCouponItemRow(c, tplById, memberName, displayPhone, today, nameCache, maskPhone));
        }

        List<DiscountCouponRedeemOrderRow> redeemedOrders = redeemOrderMap.values().stream()
                .sorted(Comparator.comparing((RedeemOrderAcc a) -> a.latestUsedAt == null ? LocalDateTime.MIN : a.latestUsedAt).reversed()
                        .thenComparing(a -> a.orderId == null ? 0L : a.orderId, Comparator.reverseOrder()))
                .map(RedeemOrderAcc::toRow)
                .toList();

        long drivenConsumeTotal = maskOrderAmt ? 0L : redeemedOrders.stream()
                .mapToLong(DiscountCouponRedeemOrderRow::getOrderConsumeAmount)
                .sum();

        vo.setTotalDiscountAmount(voucherTotal + discountTotal + wipeTotal);
        vo.setVoucherTotal(voucherTotal);
        vo.setDiscountTotal(discountTotal);
        vo.setWipeTotal(wipeTotal);
        vo.setCouponRedeemCount(redeemTotalCount);
        vo.setCouponDrivenConsumeAmount(drivenConsumeTotal);
        vo.setCouponIssuedCount(issuedTotalCount);
        vo.setCouponIssuedTopupCount(issuedTopupCount);
        vo.setCouponIssuedManualCount(issuedManualCount);
        vo.setCouponRedeemVoucherAmount(redeemVoucherTotal);

        vo.setVoucherItems(voucherItems);
        vo.setDiscountItems(discountItems);
        vo.setWipeItems(wipeItems);
        vo.setIssuedMembers(issuedMembers);
        vo.setRedeemedOrders(redeemedOrders);
        return vo;
    }

    // =========================================================================
    // 批量订单消费/详情复用辅助（0 N+1）
    // =========================================================================

    private Map<Long, BarReportService.TableStatusOrderRow> buildOrderDetailMap(Set<Long> orderIds,
                                                                               Map<Long, BarOrderDO> orderMap,
                                                                               Map<Long, String> nameCache,
                                                                               boolean maskOrderAmt) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> missing = orderIds.stream().filter(id -> !orderMap.containsKey(id)).collect(Collectors.toSet());
        reportService.loadOrdersInto(missing, orderMap);

        Map<Long, Boolean> batchPrepayMap = new HashMap<>();
        Map<Long, Boolean> batchCanceledMap = new HashMap<>();
        Map<Long, List<BarOrderBatchDO>> batchesByOrder = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(orderIds)) {
            batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                            .in(BarOrderBatchDO::getOrderId, chunk)
                            .orderByAsc(BarOrderBatchDO::getId))
                    .forEach(b -> {
                        batchPrepayMap.put(b.getId(), Boolean.TRUE.equals(b.getPrepayPending()));
                        boolean canceled = Boolean.TRUE.equals(b.getPrepayCanceled());
                        batchCanceledMap.put(b.getId(), canceled);
                        if (!canceled && b.getOrderId() != null) {
                            batchesByOrder.computeIfAbsent(b.getOrderId(), k -> new ArrayList<>()).add(b);
                        }
                    });
        }

        Map<Long, List<BarOrderItemDO>> itemsByOrder = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(orderIds)) {
            itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .in(BarOrderItemDO::getOrderId, chunk)
                            .orderByAsc(BarOrderItemDO::getId))
                    .forEach(it -> {
                        if (!Boolean.TRUE.equals(batchCanceledMap.get(it.getBatchId()))) {
                            itemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
                        }
                    });
        }

        Map<Long, List<String>> methodNamesByOrder = new HashMap<>();
        Map<Long, Map<String, BarReportService.PaidBreakdownAcc>> paidBreakdownByOrder = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(orderIds)) {
            paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                            .in(BarPaymentDO::getOrderId, chunk)
                            .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                            .orderByAsc(BarPaymentDO::getId))
                    .forEach(p -> {
                        List<String> ms = methodNamesByOrder.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>());
                        String lbl = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
                        if (!lbl.isEmpty() && !ms.contains(lbl)) {
                            ms.add(lbl);
                        }
                        BarReportService.accumulatePaidBreakdown(
                                paidBreakdownByOrder.computeIfAbsent(p.getOrderId(), k -> new LinkedHashMap<>()), p);
                    });
        }

        Set<Long> paidIds = orderIds.stream()
                .map(orderMap::get)
                .filter(o -> o != null && Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus()))
                .map(BarOrderDO::getId).collect(Collectors.toSet());
        Map<Long, Long> afterRefundByOrder = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(paidIds)) {
            refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                            .in(BarRefundDO::getOrderId, chunk)
                            .eq(BarRefundDO::getAfterSettle, true))
                    .forEach(r -> {
                        if (r.getOrderId() != null) {
                            afterRefundByOrder.merge(r.getOrderId(), (long) Math.max(0, nz(r.getAmount())), Long::sum);
                        }
                    });
        }

        Map<Long, BarReportService.TableStatusOrderRow> out = new HashMap<>();
        for (Long oid : orderIds) {
            BarOrderDO o = orderMap.get(oid);
            if (o == null) {
                continue;
            }
            List<BarOrderItemDO> oItems = itemsByOrder.getOrDefault(oid, List.of());
            boolean isPaid = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
            long netPaid = Math.max(0L, (long) nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
            long creditAmt = Math.max(0L, (long) nz(o.getCreditAmount()));
            long afterRefund = isPaid ? afterRefundByOrder.getOrDefault(oid, 0L) : 0L;
            long orderConsume;
            long orderPending;
            long orderPrepayPending = 0L;
            long orderPostpay;
            if (isPaid) {
                long settledPayable = o.getPayAmount() != null
                        ? Math.max(0L, o.getPayAmount())
                        : Math.max(0L, (long) payService.quote(o).getPayable());
                orderConsume = Math.min(Math.max(0L, settledPayable - afterRefund), netPaid + creditAmt);
                orderPending = 0L;
                orderPostpay = 0L;
            } else {
                BarPayService.Quote q = payService.quote(o);
                long totalPayable = Math.max(0L, (long) q.getPayable());
                orderPending = Math.max(0L, q.getRemaining());
                boolean hasPrepay = oItems.stream().anyMatch(it -> Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId())));
                if (!hasPrepay) {
                    orderConsume = totalPayable;
                    orderPostpay = orderPending;
                } else {
                    Map<Long, Integer> shares = BarWaiterPerfService.allocateOpenOrderShares(o, oItems, false);
                    long prepayAmt = 0L;
                    for (BarOrderItemDO it : oItems) {
                        if (Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId()))) {
                            prepayAmt += Math.max(0L, shares.getOrDefault(it.getId(), 0));
                        }
                    }
                    orderPrepayPending = Math.min(orderPending, prepayAmt);
                    orderPostpay = Math.max(0L, orderPending - orderPrepayPending);
                    orderConsume = Math.max(0L, totalPayable - prepayAmt);
                }
            }
            BarReportService.OrderWithMeta meta = new BarReportService.OrderWithMeta(
                    o, orderConsume, netPaid, orderPending, orderPostpay, orderPrepayPending,
                    creditAmt, afterRefund, orderConsume > 0L, oItems, batchPrepayMap);
            BarReportService.TableStatusOrderRow row = reportService.toTableStatusOrderRow(meta, methodNamesByOrder.get(oid),
                    paidBreakdownByOrder.get(oid), batchesByOrder.get(oid), nameCache);
            if (maskOrderAmt) {
                row.setConsumeAmount(0L);
                row.setPaidAmount(0L);
                row.setPendingPayAmount(0L);
                row.setPostpayAmount(0L);
                row.setPrepayPendingAmount(0L);
                row.setCreditAmount(0L);
                row.setRefundedAmount(0L);
                row.setPaidBreakdown(List.of());
                if (row.getItems() != null) {
                    row.getItems().forEach(it -> it.setAmount(0L));
                }
            }
            out.put(oid, row);
        }
        return out;
    }

    private Map<Long, Long> computeOrdersNetConsume(Set<Long> orderIds, Map<Long, BarOrderDO> orderMap) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> paidIds = new HashSet<>();
        Set<Long> openIds = new HashSet<>();
        for (Long oid : orderIds) {
            BarOrderDO o = orderMap.get(oid);
            if (o == null || Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                    || Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                continue;
            }
            if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                paidIds.add(oid);
            } else if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())) {
                openIds.add(oid);
            }
        }

        Map<Long, Long> afterRefundByOrder = new HashMap<>();
        for (List<Long> chunk : BarReportService.chunks(paidIds)) {
            refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                            .in(BarRefundDO::getOrderId, chunk)
                            .eq(BarRefundDO::getAfterSettle, true))
                    .forEach(r -> {
                        if (r.getOrderId() != null) {
                            afterRefundByOrder.merge(r.getOrderId(), (long) Math.max(0, nz(r.getAmount())), Long::sum);
                        }
                    });
        }

        Map<Long, Boolean> openBatchPrepay = new HashMap<>();
        Map<Long, Boolean> openBatchCanceled = new HashMap<>();
        Map<Long, List<BarOrderItemDO>> openItemsByOrder = new HashMap<>();
        if (!openIds.isEmpty()) {
            for (List<Long> chunk : BarReportService.chunks(openIds)) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk))
                        .forEach(b -> {
                            openBatchPrepay.put(b.getId(), Boolean.TRUE.equals(b.getPrepayPending()));
                            openBatchCanceled.put(b.getId(), Boolean.TRUE.equals(b.getPrepayCanceled()));
                        });
                itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .in(BarOrderItemDO::getOrderId, chunk)
                                .orderByAsc(BarOrderItemDO::getId))
                        .forEach(it -> {
                            if (!Boolean.TRUE.equals(openBatchCanceled.get(it.getBatchId()))) {
                                openItemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
                            }
                        });
            }
        }

        Map<Long, Long> out = new HashMap<>();
        for (Long oid : paidIds) {
            BarOrderDO o = orderMap.get(oid);
            long netPaid = Math.max(0L, (long) nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
            long creditAmt = Math.max(0L, (long) nz(o.getCreditAmount()));
            long afterRefund = afterRefundByOrder.getOrDefault(oid, 0L);
            long settledPayable = o.getPayAmount() != null
                    ? Math.max(0L, o.getPayAmount())
                    : Math.max(0L, (long) payService.quote(o).getPayable());
            out.put(oid, Math.min(Math.max(0L, settledPayable - afterRefund), netPaid + creditAmt));
        }
        for (Long oid : openIds) {
            BarOrderDO o = orderMap.get(oid);
            BarPayService.Quote q = payService.quote(o);
            long totalPayable = Math.max(0L, (long) q.getPayable());
            List<BarOrderItemDO> oItems = openItemsByOrder.getOrDefault(oid, List.of());
            boolean hasPrepay = oItems.stream().anyMatch(it -> Boolean.TRUE.equals(openBatchPrepay.get(it.getBatchId())));
            if (!hasPrepay) {
                out.put(oid, totalPayable);
            } else {
                Map<Long, Integer> shares = BarWaiterPerfService.allocateOpenOrderShares(o, oItems, false);
                long prepayAmt = 0L;
                for (BarOrderItemDO it : oItems) {
                    if (Boolean.TRUE.equals(openBatchPrepay.get(it.getBatchId()))) {
                        prepayAmt += Math.max(0L, shares.getOrDefault(it.getId(), 0));
                    }
                }
                out.put(oid, Math.max(0L, totalPayable - prepayAmt));
            }
        }
        return out;
    }

    // =========================================================================
    // 工具辅助
    // =========================================================================

    private String resolvePromoterName(Long promoterId, String snapName, String itemName, Map<Long, String> nameCache) {
        if (promoterId == null || promoterId <= 0L) {
            return "未指派促销员";
        }
        String liveName = reportService.userName(promoterId, nameCache);
        return firstNonBlank(liveName, snapName, itemName, "员工#" + promoterId);
    }

    private CouponItemRow toCouponItemRow(BarMemberCouponDO c, Map<Long, BarCouponTemplateDO> tplById,
                                          String memberName, String displayPhone, LocalDate today,
                                          Map<Long, String> nameCache, boolean maskSensitive) {
        CouponItemRow row = new CouponItemRow();
        row.setCouponId(c.getId());
        // Helium P1-4：非店主只读报表严禁明文下发完整礼券码，防盗核销
        row.setCode(maskSensitive ? maskCodeTail(c.getCode()) : c.getCode());
        int cType = c.getCouponType() == null ? BarCouponTemplateDO.TYPE_PRODUCT : c.getCouponType();
        row.setCouponType(cType);
        row.setCouponTypeText(cType == BarCouponTemplateDO.TYPE_VOUCHER ? "代金券" : "商品券");
        row.setCouponName(resolveCouponName(c, tplById));
        row.setFaceValue(nz(c.getFaceValue()));
        row.setUsedDiscountAmount(nz(c.getUsedDiscountAmount()));
        boolean isManual = Integer.valueOf(BarMemberCouponDO.ISSUE_MANUAL).equals(c.getIssueSource())
                || (c.getIssueSource() == null && c.getTopupTxnId() == null);
        row.setIssueSource(isManual ? BarMemberCouponDO.ISSUE_MANUAL : BarMemberCouponDO.ISSUE_TOPUP);
        row.setIssueSourceText(isManual ? "手动发券" : "充值赠券");
        row.setIssueReason(c.getIssueReason() == null ? "" : c.getIssueReason());
        row.setMemberName(memberName);
        row.setPhone(displayPhone);
        row.setIssuedAt(c.getCreateTime());
        row.setExpireDate(c.getExpireDate() == null ? "" : c.getExpireDate().toString());
        row.setUsedAt(c.getUsedAt());
        row.setUsedOrderId(c.getUsedOrderId());
        row.setUsedOrderNo(c.getUsedOrderId() == null ? "" : String.format("%05d", c.getUsedOrderId() % 100000));
        row.setUsedByName(c.getUsedBy() == null ? "" : reportService.userName(c.getUsedBy(), nameCache));
        int st = c.getStatus() == null ? BarMemberCouponDO.STATUS_UNUSED : c.getStatus();
        row.setStatus(st);
        if (st == BarMemberCouponDO.STATUS_USED) {
            row.setStatusText("已核销");
        } else if (st == BarMemberCouponDO.STATUS_VOIDED) {
            row.setStatusText("已作废");
        } else if (st == BarMemberCouponDO.STATUS_UNDO_FROZEN) {
            row.setStatusText("退款冻结");
        } else if (c.getExpireDate() != null && c.getExpireDate().isBefore(today)) {
            row.setStatusText("已过期");
        } else {
            row.setStatusText("未核销");
        }
        return row;
    }

    private static String resolveCouponName(BarMemberCouponDO c, Map<Long, BarCouponTemplateDO> tplById) {
        if (c.getTemplateId() != null) {
            BarCouponTemplateDO tpl = tplById.get(c.getTemplateId());
            if (tpl != null && tpl.getName() != null && !tpl.getName().isBlank()) {
                return tpl.getName().trim();
            }
        }
        if (Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(c.getCouponType())) {
            int fv = Math.max(0, nz(c.getFaceValue()));
            return fv > 0 ? ("代金券 ¥" + fmtYuanShort(fv)) : "门店代金券";
        }
        if (c.getProductName() != null && !c.getProductName().isBlank()) {
            return c.getProductName().trim();
        }
        return "商品礼券";
    }

    private static String summarizeVoucherNames(List<BarMemberCouponDO> vouchers, Map<Long, BarCouponTemplateDO> tplById, String fallback) {
        if (vouchers == null || vouchers.isEmpty()) {
            return fallback;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (BarMemberCouponDO c : vouchers) {
            counts.merge(resolveCouponName(c, tplById), 1, Integer::sum);
        }
        return counts.entrySet().stream()
                .map(e -> e.getValue() > 1 ? (e.getKey() + " ×" + e.getValue()) : e.getKey())
                .collect(Collectors.joining(" + "));
    }

    private static String summarizeGrouponNames(List<BarPaymentDO> pays) {
        if (pays == null || pays.isEmpty()) {
            return "团购代金券让利";
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (BarPaymentDO p : pays) {
            String nm = firstNonBlank(p.getGrouponName(),
                    BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform()),
                    "团购代金券", "团购代金券");
            counts.merge(nm, 1, Integer::sum);
        }
        return counts.entrySet().stream()
                .map(e -> e.getValue() > 1 ? (e.getKey() + " ×" + e.getValue()) : e.getKey())
                .collect(Collectors.joining(" + "));
    }

    private static String formatManualRateName(Integer rate) {
        if (rate == null || rate <= 0 || rate >= 100) {
            return "手动打折";
        }
        if (rate % 10 == 0) {
            return "手动 " + (rate / 10) + " 折";
        }
        return "手动 " + String.format(Locale.ROOT, "%.1f", rate / 10.0) + " 折";
    }

    private static String fmtYuanShort(int fen) {
        if (fen % 100 == 0) {
            return String.valueOf(fen / 100);
        }
        return String.format(Locale.ROOT, "%.2f", fen / 100.0).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static DiscountItemRow discountRow(Long orderId, String tableNo, String bizDate, LocalDateTime operatedAt,
                                               String sourceTag, String schemeName, long amount, boolean reversed) {
        DiscountItemRow r = new DiscountItemRow();
        r.setOrderId(orderId);
        r.setOrderNo(orderId == null ? "" : String.format("%05d", orderId % 100000));
        r.setTableNo(tableNo);
        r.setBizDate(bizDate);
        r.setOperatedAt(operatedAt);
        r.setSourceTag(sourceTag);
        r.setSchemeName(schemeName);
        r.setAmount(amount);
        r.setReversed(reversed);
        return r;
    }

    private static PromoLineRow toPromoLineRow(PromoLineCalc c, boolean showComm) {
        PromoLineRow r = new PromoLineRow();
        r.setOrderId(c.orderId);
        r.setOrderNo(c.orderNo);
        r.setTableNo(c.tableNo);
        r.setSubNo(c.subNo);
        r.setSettled(c.settled);
        r.setBizDate(c.bizDate);
        r.setOrderedAt(c.orderedAt);
        r.setItemId(c.itemId);
        r.setProductId(c.productId);
        r.setProductName(c.productName);
        r.setSpecText(c.specText);
        r.setPromoterId(c.promoterId);
        r.setPromoterName(c.promoterName);
        r.setQuantity(c.qty);
        r.setPromoAmount(c.promoAmount);
        r.setPromoCommMode(c.promoCommMode);
        if (showComm) {
            r.setFixedCommission(c.fixedComm);
            r.setRateCommission(c.rateComm);
            r.setTotalCommission(c.totalComm);
        } else {
            r.setFixedCommission(null);
            r.setRateCommission(null);
            r.setTotalCommission(null);
        }
        return r;
    }

    private static FilterOptionVO filterOpt(Long id, String label) {
        FilterOptionVO o = new FilterOptionVO();
        o.setId(id);
        o.setLabel(label);
        return o;
    }

    private static boolean shouldMaskOrderAmount(BarPermService.Perms p) {
        if (p == null) {
            return true;
        }
        if (p.isOwner() || p.isReadOnly()) {
            return false;
        }
        return p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getHideOrderAmount());
    }

    private static String maskCodeTail(String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        String s = code.trim();
        if (s.length() > 4) {
            return "****" + s.substring(s.length() - 4);
        }
        return "****";
    }

    private static String maskPhoneTail(String ph) {
        if (ph == null || ph.isBlank()) {
            return "";
        }
        String s = ph.trim();
        if (s.length() >= 4) {
            return "****" + s.substring(s.length() - 4);
        }
        return "****";
    }

    /** 会员姓名/手机号关键词匹配：非店主严格仅匹配姓名或后 4 位尾号/脱敏串，防前 7 位子串枚举完整手机号 */
    private static boolean matchMemberKeyword(String kwLower, String name, String rawPhone, String displayPhone, boolean maskPhone) {
        if (name != null && name.toLowerCase(Locale.ROOT).contains(kwLower)) {
            return true;
        }
        if (maskPhone) {
            String tail = rawPhone != null && rawPhone.length() >= 4 ? rawPhone.substring(rawPhone.length() - 4) : "";
            return (!tail.isEmpty() && tail.contains(kwLower))
                    || (displayPhone != null && displayPhone.toLowerCase(Locale.ROOT).contains(kwLower));
        }
        return rawPhone != null && rawPhone.toLowerCase(Locale.ROOT).contains(kwLower);
    }

    /** BigInteger 安全整数四舍五入 round(value * numerator / denominator)，杜绝大额乘法溢出 long */
    static long scaleRatio(long value, long numerator, long denominator) {
        if (value <= 0L || numerator <= 0L || denominator <= 0L) {
            return 0L;
        }
        BigInteger prod = BigInteger.valueOf(value).multiply(BigInteger.valueOf(numerator));
        BigInteger den = BigInteger.valueOf(denominator);
        BigInteger[] qr = prod.divideAndRemainder(den);
        BigInteger q = qr[0];
        if (qr[1].shiftLeft(1).compareTo(den) >= 0) {
            q = q.add(BigInteger.ONE);
        }
        return q.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
    }

    private static String firstNonBlank(String a, String b, String c, String fallback) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        if (c != null && !c.isBlank()) return c.trim();
        return fallback;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // =========================================================================
    // 内部累加器
    // =========================================================================

    private static final class DailyAcc {
        final LocalDate bizDate;
        int orderCount;
        long wxRev;
        long aliRev;
        long cashRev;
        long meituanRev;
        long douyinRev;
        long otherRev;
        long cardTopup;
        long memberSpend;
        long memberGiftSpend;
        long nonRevAmount;
        boolean touched;

        DailyAcc(LocalDate bizDate) {
            this.bizDate = bizDate;
        }

        DailySummaryRow toRow() {
            DailySummaryRow r = new DailySummaryRow();
            r.setBizDate(bizDate.toString());
            r.setOrderCount(orderCount);
            r.setWxRev(wxRev);
            r.setAliRev(aliRev);
            r.setCashRev(cashRev);
            r.setMeituanRev(meituanRev);
            r.setDouyinRev(douyinRev);
            r.setOtherRev(otherRev);
            long actualRev = wxRev + aliRev + cashRev + meituanRev + douyinRev + otherRev;
            long turnover = actualRev + memberSpend;
            long totalReceived = actualRev + cardTopup;
            r.setActualRev(actualRev);
            r.setCardTopup(cardTopup);
            r.setMemberSpend(memberSpend);
            r.setMemberGiftSpend(memberGiftSpend);
            r.setMemberPrincipalSpend(memberSpend - memberGiftSpend);
            r.setTurnover(turnover);
            r.setTotalReceived(totalReceived);
            r.setNonRevAmount(nonRevAmount);
            r.setHasData(touched || actualRev != 0L || cardTopup != 0L || memberSpend != 0L || nonRevAmount != 0L || orderCount != 0);
            return r;
        }
    }

    record PromoCommCalc(int netQty, long fixedComm, long rateComm) {
    }

    private record PromoLineCalc(
            Long orderId,
            String orderNo,
            String tableNo,
            int subNo,
            boolean settled,
            String bizDate,
            LocalDateTime orderedAt,
            Long itemId,
            Long productId,
            String productName,
            String specText,
            Long promoterId,
            String promoterName,
            int qty,
            long promoAmount,
            int promoCommMode,
            long fixedComm,
            long rateComm,
            long totalComm) {
    }

    private static final class PromoTableAcc {
        final String tableNo;
        final Set<Long> orderIds = new LinkedHashSet<>();
        int itemCount;
        long promoAmount;
        long fixedComm;
        long rateComm;
        final List<PromoLineRow> items = new ArrayList<>();

        PromoTableAcc(String tableNo) {
            this.tableNo = tableNo;
        }
    }

    private static final class PromoStaffAcc {
        final Long staffId;
        final String staffName;
        final boolean owner;
        final String staffNo;
        final Long deptId;
        final String deptName;
        final String deptPath;
        final Set<Long> orderIds = new LinkedHashSet<>();
        final Set<String> tables = new LinkedHashSet<>();
        int itemCount;
        long promoAmount;
        long fixedComm;
        long rateComm;
        final List<PromoLineRow> items = new ArrayList<>();

        PromoStaffAcc(Long staffId, String staffName, boolean owner, String staffNo,
                      Long deptId, String deptName, String deptPath) {
            this.staffId = staffId;
            this.staffName = staffName;
            this.owner = owner;
            this.staffNo = staffNo;
            this.deptId = deptId;
            this.deptName = deptName;
            this.deptPath = deptPath;
        }
    }

    private static final class DeptTreeNode {
        final Long deptId;
        final String deptName;
        final String fullPath;
        final Long parentId;
        final int sort;
        final List<DeptTreeNode> children = new ArrayList<>();
        List<DeptTreeNode> activeChildren = List.of();
        final List<PromoStaffRow> directMembers = new ArrayList<>();
        final Set<Long> directOrderIds = new LinkedHashSet<>();
        int directItemCount;
        long directPromoAmount;
        long directFixedComm;
        long directRateComm;
        final Set<Long> totalOrderIds = new LinkedHashSet<>();
        int totalMemberCount;
        int totalItemCount;
        long totalPromoAmount;
        long totalFixedComm;
        long totalRateComm;

        DeptTreeNode(Long deptId, String deptName, String fullPath, Long parentId, int sort) {
            this.deptId = deptId;
            this.deptName = deptName;
            this.fullPath = fullPath;
            this.parentId = parentId;
            this.sort = sort;
        }
    }

    private static final class NonRevVoucherAcc {
        final Long orderId;
        final String name;
        final LocalDate bizDate;
        final LocalDateTime operatedAt;
        long amount;

        NonRevVoucherAcc(Long orderId, String name, LocalDate bizDate, LocalDateTime operatedAt) {
            this.orderId = orderId;
            this.name = name;
            this.bizDate = bizDate;
            this.operatedAt = operatedAt;
        }
    }

    private static final class IssuedMemberAcc {
        final Long cardId;
        final String memberName;
        final String phone;
        int issuedCount;
        int topupIssuedCount;
        int manualIssuedCount;
        int usedCount;
        int unusedCount;
        int otherCount;
        LocalDateTime latestIssuedAt;
        final List<CouponItemRow> usedCoupons = new ArrayList<>();
        final List<CouponItemRow> unusedCoupons = new ArrayList<>();

        IssuedMemberAcc(Long cardId, String memberName, String phone) {
            this.cardId = cardId;
            this.memberName = memberName;
            this.phone = phone;
        }

        DiscountCouponMemberRow toRow() {
            DiscountCouponMemberRow r = new DiscountCouponMemberRow();
            r.setCardId(cardId);
            r.setMemberName(memberName);
            r.setPhone(phone);
            r.setIssuedCount(issuedCount);
            r.setTopupIssuedCount(topupIssuedCount);
            r.setManualIssuedCount(manualIssuedCount);
            r.setUsedCount(usedCount);
            r.setUnusedCount(unusedCount);
            r.setOtherCount(otherCount);
            r.setLatestIssuedAt(latestIssuedAt);
            r.setUsedCoupons(usedCoupons);
            r.setUnusedCoupons(unusedCoupons);
            return r;
        }
    }

    private static final class RedeemOrderAcc {
        final Long orderId;
        final String orderNo;
        final String tableNo;
        final String bizDate;
        final long orderConsumeAmount;
        int couponCount;
        int productCouponCount;
        int voucherCouponCount;
        long voucherDiscountAmount;
        LocalDateTime latestUsedAt;
        final LinkedHashSet<String> memberNames = new LinkedHashSet<>();
        final LinkedHashSet<String> memberPhones = new LinkedHashSet<>();
        final List<CouponItemRow> coupons = new ArrayList<>();

        RedeemOrderAcc(Long orderId, String orderNo, String tableNo, String bizDate, long orderConsumeAmount) {
            this.orderId = orderId;
            this.orderNo = orderNo;
            this.tableNo = tableNo;
            this.bizDate = bizDate;
            this.orderConsumeAmount = orderConsumeAmount;
        }

        DiscountCouponRedeemOrderRow toRow() {
            DiscountCouponRedeemOrderRow r = new DiscountCouponRedeemOrderRow();
            r.setOrderId(orderId);
            r.setOrderNo(orderNo);
            r.setTableNo(tableNo);
            r.setBizDate(bizDate);
            r.setOrderConsumeAmount(orderConsumeAmount);
            r.setCouponCount(couponCount);
            r.setProductCouponCount(productCouponCount);
            r.setVoucherCouponCount(voucherCouponCount);
            r.setVoucherDiscountAmount(voucherDiscountAmount);
            r.setUsedAt(latestUsedAt);
            r.setMemberName(String.join("、", memberNames));
            r.setPhone(String.join("、", memberPhones));
            r.setCoupons(coupons);
            return r;
        }
    }

    // =========================================================================
    // 响应 VO 定义
    // =========================================================================

    @Data
    public static class DailySummaryReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private int totalDays;
        private int activeDays;
        private boolean memberModuleOn;
        private DailySummaryRow summary = new DailySummaryRow();
        private List<DailySummaryRow> days = List.of();
    }

    @Data
    public static class DailySummaryRow {
        private String bizDate;
        private int orderCount;
        /** 营业额（折后，分）= actualRev + memberSpend */
        private long turnover;
        /** 营业实收（分）= wxRev + aliRev + cashRev + meituanRev + douyinRev + otherRev */
        private long actualRev;
        /** 会员实收（会员充值净本金，分） */
        private long cardTopup;
        /** 会员消费（扣卡净额，分） */
        private long memberSpend;
        private long memberPrincipalSpend;
        private long memberGiftSpend;
        /** 收款总额（分）= actualRev + cardTopup */
        private long totalReceived;
        /** 营业实收 6 渠道（恒等：六渠道之和 == actualRev） */
        private long wxRev;
        private long aliRev;
        private long cashRev;
        private long meituanRev;
        private long douyinRev;
        private long otherRev;
        /** 非实收方式单列（分，不计入 actualRev） */
        private long nonRevAmount;
        private boolean hasData;
    }

    @Data
    public static class FilterOptionVO {
        private Long id;
        private String label;
    }

    @Data
    public static class PromoReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private long maxRangeDays;
        private boolean deptRestricted;
        private boolean perfModuleOn;
        private boolean showCommission;
        private boolean orderAmountMasked;
        /** 总促销金额（分） */
        private long totalPromoAmount;
        /** 总促销净份数 */
        private int totalPromoQty;
        /** 总提成金额（分；无 canSeeBooks 权限或提成模块未开时为 null） */
        private Long totalCommission = 0L;
        private Long totalFixedCommission = 0L;
        private Long totalRateCommission = 0L;
        private int tableCount;
        private int staffCount;
        private int orderCount;
        private List<String> tableOptions = List.of();
        private List<FilterOptionVO> staffOptions = List.of();
        private List<FilterOptionVO> productOptions = List.of();
        private List<PromoTableRow> tables = List.of();
        private List<PromoStaffRow> staffList = List.of();
        private List<PromoTeamRow> teamTree = List.of();
    }

    @Data
    public static class PromoTableRow {
        private String tableNo;
        private int orderCount;
        private int itemCount;
        private long promoAmount;
        private Long fixedCommission;
        private Long rateCommission;
        private Long totalCommission;
        private List<PromoLineRow> items = List.of();
        private List<BarReportService.TableStatusOrderRow> orders = List.of();
    }

    @Data
    public static class PromoStaffRow {
        private Long staffId;
        private String staffName;
        private boolean owner;
        private String staffNo;
        private Long deptId;
        private String deptName;
        private String deptPath;
        private int orderCount;
        private int tableCount;
        private int itemCount;
        private long promoAmount;
        private Long fixedCommission;
        private Long rateCommission;
        private Long totalCommission;
        private List<PromoLineRow> items = List.of();
    }

    @Data
    public static class PromoTeamRow {
        private Long deptId;
        private String deptName;
        private String fullPath;
        private Long parentId;
        private int depth;
        private List<Long> ancestorIds = List.of();
        private boolean hasChildren;
        private int memberCount;
        private int directMemberCount;
        private int orderCount;
        private int itemCount;
        private long promoAmount;
        private Long fixedCommission;
        private Long rateCommission;
        private Long totalCommission;
        private List<PromoStaffRow> directMembers = List.of();
    }

    @Data
    public static class PromoLineRow {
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
        private String specText;
        private Long promoterId;
        private String promoterName;
        private int quantity;
        private long promoAmount;
        private int promoCommMode;
        private Long fixedCommission;
        private Long rateCommission;
        private Long totalCommission;
    }

    @Data
    public static class DiscountReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private long maxRangeDays;
        private boolean phoneMasked;
        private boolean orderAmountMasked;
        /** 优惠总额（分）= voucherTotal + discountTotal + wipeTotal */
        private long totalDiscountAmount;
        /** 实体/代金券优惠合计（分） */
        private long voucherTotal;
        /** 折扣优惠合计（分） */
        private long discountTotal;
        /** 抹零/手动减免优惠合计（分） */
        private long wipeTotal;
        /** 区间内礼券核销总张数 */
        private int couponRedeemCount;
        /** 礼券核销拉动消费总额（分，按核销主单严格去重） */
        private long couponDrivenConsumeAmount;
        /** 区间内发券总张数 */
        private int couponIssuedCount;
        private int couponIssuedTopupCount;
        private int couponIssuedManualCount;
        /** 区间内礼券核销代金券抵扣总额（分） */
        private long couponRedeemVoucherAmount;
        private List<DiscountItemRow> voucherItems = List.of();
        private List<DiscountItemRow> discountItems = List.of();
        private List<DiscountItemRow> wipeItems = List.of();
        private List<DiscountCouponMemberRow> issuedMembers = List.of();
        private List<DiscountCouponRedeemOrderRow> redeemedOrders = List.of();
    }

    @Data
    public static class DiscountItemRow {
        private Long orderId;
        private String orderNo;
        private String tableNo;
        private String bizDate;
        private LocalDateTime operatedAt;
        /** 来源标签：门店代金券 / 团购代金券 / 自定义非实收券 / 手动打折 / 活动折扣 / 会员价 / 手动减免 / 自动抹零 / 手动抹零 */
        private String sourceTag;
        private String schemeName;
        /** 优惠金额（分；跨日反结账冲回为负） */
        private long amount;
        private boolean reversed;
    }

    @Data
    public static class CouponItemRow {
        private Long couponId;
        private String code;
        private int couponType;
        private String couponTypeText;
        private String couponName;
        private int faceValue;
        private int usedDiscountAmount;
        private int issueSource;
        private String issueSourceText;
        private String issueReason;
        private String memberName;
        private String phone;
        private LocalDateTime issuedAt;
        private String expireDate;
        private LocalDateTime usedAt;
        private Long usedOrderId;
        private String usedOrderNo;
        private String usedByName;
        private int status;
        private String statusText;
    }

    @Data
    public static class DiscountCouponMemberRow {
        private Long cardId;
        private String memberName;
        private String phone;
        private int issuedCount;
        private int topupIssuedCount;
        private int manualIssuedCount;
        private int usedCount;
        private int unusedCount;
        private int otherCount;
        private LocalDateTime latestIssuedAt;
        private List<CouponItemRow> usedCoupons = List.of();
        private List<CouponItemRow> unusedCoupons = List.of();
    }

    @Data
    public static class DiscountCouponRedeemOrderRow {
        private Long orderId;
        private String orderNo;
        private String tableNo;
        private String bizDate;
        private long orderConsumeAmount;
        private int couponCount;
        private int productCouponCount;
        private int voucherCouponCount;
        private long voucherDiscountAmount;
        private LocalDateTime usedAt;
        private String memberName;
        private String phone;
        private List<CouponItemRow> coupons = List.of();
    }

}
