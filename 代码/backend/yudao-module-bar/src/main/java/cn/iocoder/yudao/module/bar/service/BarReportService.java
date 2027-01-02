package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED;

/**
 * 1.3.0 Slice 5A · 独立财务报表核心服务（只读，全整数「分」与 long 累计防溢出）：
 * 1. #6 营业报表（bizReport）：支持任意营业日单日或区间（默认今日），严格保持：
 *    - 营业实收 = 微信 + 支付宝 + 现金 + 美团券 + 抖音券 + 其他团购(老单) + 其他自定义计入实收
 *    - 营业额（折后）= 营业实收 + 会员本金扣卡 + 会员赠送扣卡
 *    - 收款总额 = 营业实收 + 会员充值净本金 = 营业额 + 会员充值 − 会员扣卡消费
 *    - 非实收（count_in_rev=0）单列、优惠让利与实时在桌未结/累计签单未回独立展示
 * 2. #5 商品售卖状况（goodsSalesReport）：
 *    - 自动套用当前员工 allowedCategoryIds(perm) 分类数据范围权限
 *    - sales 态：区分单品与套餐（店内套餐 + 团购套餐），按折后销售金额降序；精算销售/赠送/验券/总数量与折前/折后/赠送金额
 *    - output 态：纯单品出品数量排行（复用 BarOrderItemDO.countsForOps 拆包还原无套餐），按出品总数量降序
 * 3. #9 桌台状况（tableStatusReport）：
 *    - 单日营业日查询（默认今日），顶部 9 项指标（消费总金额/已付款/待付款/后结未付/总桌数/开台数/开台率/翻台数/翻台率）
 *    - 严格按 K5 口径：总桌数排除 temp_reopen=1；开台/翻台仅计有真实消费物理桌，搭台子单(subNo>0)不计翻台，无消费撤台不计入，
 *      已结留桌续点(takeOver 链)合并为同一轮主单不重复计翻台
 */
@Service
public class BarReportService {

    /** 报表区间查询最大跨度上限（天），生产环境通过 bar.report.max-days 缩紧至 93 天防止极端大跨度慢查询拖库 */
    private static final long MAX_RANGE_DAYS_HARD_CAP = 366L;

    @Value("${bar.report.max-days:${BARPOS_REPORT_MAX_DAYS:366}}")
    private long maxRangeDays = MAX_RANGE_DAYS_HARD_CAP;
    /** 批量 IN 查询分片大小 */
    private static final int CHUNK_SIZE = 500;
    /** 单桌详情最多返回订单数 */
    private static final int TABLE_ORDERS_MAX = 40;
    /** 营业报表零散支出明细最多返回条数 */
    private static final int EXPENSE_ITEMS_MAX = 200;
    /** 虚拟分类 ID：团购套餐（仅无分类权限限制时出现；避开 BarPermService.FAIL_CLOSED_SENTINEL_ID = -1L） */
    private static final long GROUPON_CATEGORY_ID = -2L;

    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarShareService shareService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarLedgerService ledgerService;
    @Resource
    private BarMemberCouponService memberCouponService;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarWaiterPerfService waiterPerfService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarCreditTabMapper creditTabMapper;
    @Resource
    private BarMemberTxnMapper memberTxnMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarCashExpenseMapper cashExpenseMapper;
    @Resource
    private BarLedgerExpenseMapper ledgerExpenseMapper;

    /** 1.4.0 Slice 6：收银日结内部单日财务快照（与 bizReport 严格同源 0 分误差，不卡 rpt_biz 报表看数权限） */
    record DayFinancialSnap(long turnoverFen, long actualRevFen, long totalReceivedFen) {}

    private static final int SNAP_DATE_CHUNK_SIZE = 31;

    DayFinancialSnap computeDayFinancialSnapshot(LocalDate bizDate) {
        LocalDate day = bizDate != null ? bizDate : bizDayService.today();
        return computeDayFinancialSnapshotsBatch(List.of(day))
                .getOrDefault(day, new DayFinancialSnap(0L, 0L, 0L));
    }

    /**
     * 1.5.0 Slice 4（Helium P1-3）：按最多 31 个活跃营业日分批汇总单日三大财务快照，
     * 复用与 computeDayFinancialSnapshot 完全一致的 countsInRevenue / origPayById / TYPE_TOPUP+TYPE_UNDO 规则（0 分误差），
     * 将 366 天活跃一键补日结查询数从 ~1500 次压至 <= 36 次，同时限定单批内存占用。
     */
    Map<LocalDate, DayFinancialSnap> computeDayFinancialSnapshotsBatch(Collection<LocalDate> activeDates) {
        if (activeDates == null || activeDates.isEmpty()) {
            return Map.of();
        }
        List<LocalDate> sorted = activeDates.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        if (sorted.isEmpty()) {
            return Map.of();
        }
        Map<LocalDate, DayFinancialSnap> out = new HashMap<>(sorted.size() * 2);
        for (int start = 0; start < sorted.size(); start += SNAP_DATE_CHUNK_SIZE) {
            List<LocalDate> dateChunk = sorted.subList(start, Math.min(start + SNAP_DATE_CHUNK_SIZE, sorted.size()));
            List<BarPaymentDO> payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .select(BarPaymentDO::getBizDate, BarPaymentDO::getAmount,
                            BarPaymentDO::getMethod, BarPaymentDO::getCountInRev)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .in(BarPaymentDO::getBizDate, dateChunk));
            List<BarRefundDO> refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                    .select(BarRefundDO::getBizDate, BarRefundDO::getPaymentId,
                            BarRefundDO::getAmount, BarRefundDO::getMethod, BarRefundDO::getCountInRev)
                    .in(BarRefundDO::getBizDate, dateChunk));
            Set<Long> refPayIds = refunds.stream()
                    .filter(r -> r.getPaymentId() != null && r.getCountInRev() == null)
                    .map(BarRefundDO::getPaymentId)
                    .collect(Collectors.toSet());
            Map<Long, BarPaymentDO> origPayById = new HashMap<>();
            if (!refPayIds.isEmpty()) {
                for (List<Long> chunk : chunks(refPayIds)) {
                    paymentMapper.selectBatchIds(chunk).forEach(p -> {
                        if (p != null && p.getId() != null) {
                            origPayById.put(p.getId(), p);
                        }
                    });
                }
            }
            List<BarMemberTxnDO> topupTxns = memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .select(BarMemberTxnDO::getBizDate, BarMemberTxnDO::getPrincipalDelta)
                    .in(BarMemberTxnDO::getBizDate, dateChunk)
                    .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO));

            Map<LocalDate, Long> actualRevByDay = new HashMap<>();
            Map<LocalDate, Long> memberSpendByDay = new HashMap<>();
            Map<LocalDate, Long> cardTopupByDay = new HashMap<>();

            for (BarPaymentDO p : payments) {
                LocalDate d = p.getBizDate();
                if (d == null) continue;
                long amt = nz(p.getAmount());
                int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
                if (m == BarPaymentDO.METHOD_MEMBER) {
                    memberSpendByDay.merge(d, amt, Long::sum);
                } else if (p.countsInRevenue()) {
                    actualRevByDay.merge(d, amt, Long::sum);
                }
            }
            for (BarRefundDO r : refunds) {
                LocalDate d = r.getBizDate();
                if (d == null) continue;
                long amt = nz(r.getAmount());
                int m = r.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : r.getMethod();
                if (m == BarPaymentDO.METHOD_MEMBER) {
                    memberSpendByDay.merge(d, -amt, Long::sum);
                } else {
                    BarPaymentDO orig = r.getPaymentId() == null ? null : origPayById.get(r.getPaymentId());
                    boolean inRev = r.getCountInRev() != null
                            ? r.countsInRevenue()
                            : (orig != null ? orig.countsInRevenue() : r.countsInRevenue());
                    if (inRev) {
                        actualRevByDay.merge(d, -amt, Long::sum);
                    }
                }
            }
            for (BarMemberTxnDO t : topupTxns) {
                LocalDate d = t.getBizDate();
                if (d == null) continue;
                cardTopupByDay.merge(d, (long) nz(t.getPrincipalDelta()), Long::sum);
            }
            for (LocalDate d : dateChunk) {
                long actualRev = actualRevByDay.getOrDefault(d, 0L);
                long memberSpend = memberSpendByDay.getOrDefault(d, 0L);
                long cardTopup = cardTopupByDay.getOrDefault(d, 0L);
                out.put(d, new DayFinancialSnap(actualRev + memberSpend, actualRev, actualRev + cardTopup));
            }
        }
        return out;
    }

    // =========================================================================
    // 1. #6 营业报表（GET /bar/report/biz）
    // =========================================================================

    public BizReportVO bizReport(String fromDateStr, String toDateStr) {
        requireReportAccess("营业报表", "rpt_biz");
        LocalDate today = bizDayService.today();
        DateRange range = resolveRange(fromDateStr, toDateStr, today);

        BizReportVO vo = new BizReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));

        List<BarPaymentDO> payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ge(BarPaymentDO::getBizDate, range.from())
                .le(BarPaymentDO::getBizDate, range.to())
                .orderByAsc(BarPaymentDO::getId));
        List<BarRefundDO> refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, range.from())
                .le(BarRefundDO::getBizDate, range.to())
                .orderByAsc(BarRefundDO::getId));

        // 为老数据团购退款或 countInRev=null 退款补齐原收款记录的 grouponPlatform / payMethodId / payMethodName / countInRev
        Set<Long> refPayIds = refunds.stream()
                .filter(r -> r.getPaymentId() != null && (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(r.getMethod())
                        || r.getPayMethodId() == null || r.getCountInRev() == null))
                .map(BarRefundDO::getPaymentId)
                .collect(Collectors.toSet());
        Map<Long, BarPaymentDO> origPayById = new HashMap<>();
        if (!refPayIds.isEmpty()) {
            for (List<Long> chunk : chunks(refPayIds)) {
                paymentMapper.selectBatchIds(chunk).forEach(p -> {
                    if (p != null && p.getId() != null) {
                        origPayById.put(p.getId(), p);
                    }
                });
            }
        }

        long wxRev = 0L;
        long aliRev = 0L;
        long cashRev = 0L;
        long meituanRev = 0L;
        long douyinRev = 0L;
        long grouponOtherRev = 0L;
        long otherRev = 0L;
        long nonRevAmount = 0L;
        long memberSpend = 0L;

        Map<String, MethodAcc> customRevMap = new LinkedHashMap<>();
        Map<String, MethodAcc> nonRevMap = new LinkedHashMap<>();
        Map<String, MethodAcc> allMethodMap = new LinkedHashMap<>();

        for (BarPaymentDO p : payments) {
            long amt = nz(p.getAmount());
            int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
            boolean isMem = m == BarPaymentDO.METHOD_MEMBER;
            boolean inRev = p.countsInRevenue();
            Integer gPlat = p.getGrouponPlatform();
            String display = BarPayMethodService.displayName(p.getPayMethodName(), m, gPlat);

            if (isMem) {
                memberSpend += amt;
            } else if (inRev) {
                switch (m) {
                    case BarPaymentDO.METHOD_WECHAT -> wxRev += amt;
                    case BarPaymentDO.METHOD_ALIPAY -> aliRev += amt;
                    case BarPaymentDO.METHOD_CASH -> cashRev += amt;
                    case BarPaymentDO.METHOD_GROUPON -> {
                        if (Integer.valueOf(BarGrouponDO.PLATFORM_MEITUAN).equals(gPlat)) {
                            meituanRev += amt;
                        } else if (Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(gPlat)) {
                            douyinRev += amt;
                        } else {
                            grouponOtherRev += amt;
                        }
                    }
                    default -> {
                        otherRev += amt;
                        addMethodAcc(customRevMap, p.getPayMethodId(), display, m, gPlat, true, amt, 1, 0L);
                    }
                }
            } else {
                nonRevAmount += amt;
                addMethodAcc(nonRevMap, p.getPayMethodId(), display, m, gPlat, false, amt, 1, 0L);
            }
            addMethodAcc(allMethodMap, p.getPayMethodId(), display, m, gPlat, inRev, amt, 1, 0L);
        }

        for (BarRefundDO r : refunds) {
            long amt = nz(r.getAmount());
            int m = r.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : r.getMethod();
            boolean isMem = m == BarPaymentDO.METHOD_MEMBER;
            BarPaymentDO orig = r.getPaymentId() == null ? null : origPayById.get(r.getPaymentId());
            boolean inRev = r.getCountInRev() != null
                    ? r.countsInRevenue()
                    : (orig != null ? orig.countsInRevenue() : r.countsInRevenue());
            Integer gPlat = orig != null ? orig.getGrouponPlatform() : null;
            Long pmId = r.getPayMethodId() != null ? r.getPayMethodId() : (orig != null ? orig.getPayMethodId() : null);
            String pmName = r.getPayMethodName() != null ? r.getPayMethodName() : (orig != null ? orig.getPayMethodName() : null);
            String display = BarPayMethodService.displayName(pmName, m, gPlat);

            if (isMem) {
                memberSpend -= amt;
            } else if (inRev) {
                switch (m) {
                    case BarPaymentDO.METHOD_WECHAT -> wxRev -= amt;
                    case BarPaymentDO.METHOD_ALIPAY -> aliRev -= amt;
                    case BarPaymentDO.METHOD_CASH -> cashRev -= amt;
                    case BarPaymentDO.METHOD_GROUPON -> {
                        if (Integer.valueOf(BarGrouponDO.PLATFORM_MEITUAN).equals(gPlat)) {
                            meituanRev -= amt;
                        } else if (Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(gPlat)) {
                            douyinRev -= amt;
                        } else {
                            grouponOtherRev -= amt;
                        }
                    }
                    default -> {
                        otherRev -= amt;
                        addMethodAcc(customRevMap, pmId, display, m, gPlat, true, -amt, 0, amt);
                    }
                }
            } else {
                nonRevAmount -= amt;
                addMethodAcc(nonRevMap, pmId, display, m, gPlat, false, -amt, 0, amt);
            }
            addMethodAcc(allMethodMap, pmId, display, m, gPlat, inRev, -amt, 0, amt);
        }

        long groupRev = meituanRev + douyinRev + grouponOtherRev;
        long actualRev = wxRev + aliRev + cashRev + groupRev + otherRev;

        // 会员本金 / 赠送拆分（严格与 BarMemberService.giftSpendOf 同口径：仅统计绑定了真实订单收款 paymentId 的扣卡/退卡）
        long memberGiftSpend = -memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .ge(BarMemberTxnDO::getBizDate, range.from())
                        .le(BarMemberTxnDO::getBizDate, range.to())
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK)
                        .isNotNull(BarMemberTxnDO::getPaymentId))
                .stream()
                .mapToLong(t -> nz(t.getGiftDelta()))
                .sum();
        long memberPrincipalSpend = memberSpend - memberGiftSpend;

        // 会员充值净本金与各方式明细（严格仅含 TYPE_TOPUP & TYPE_UNDO，彻底隔离 MIGRATION_INIT 与赠金）
        List<BarMemberTxnDO> topupTxns = memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .ge(BarMemberTxnDO::getBizDate, range.from())
                .le(BarMemberTxnDO::getBizDate, range.to())
                .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO)
                .orderByAsc(BarMemberTxnDO::getId));
        long cardTopup = 0L;
        Map<String, TopupChannelAcc> topupChannelMap = new LinkedHashMap<>();
        for (BarMemberTxnDO t : topupTxns) {
            long principal = nz(t.getPrincipalDelta());
            cardTopup += principal;
            int m = t.getPayMethod() == null ? 0 : t.getPayMethod();
            String label = BarPayMethodService.displayName(t.getPayMethodName(), m, null);
            String key = (m == BarPaymentDO.METHOD_WECHAT || m == BarPaymentDO.METHOD_ALIPAY || m == BarPaymentDO.METHOD_CASH)
                    ? ("m:" + m)
                    : (t.getPayMethodId() != null ? "id:" + t.getPayMethodId() : "name:" + label);
            TopupChannelAcc acc = topupChannelMap.computeIfAbsent(key, k -> new TopupChannelAcc(m, t.getPayMethodId(), label));
            acc.amount += principal;
            acc.count += Integer.valueOf(BarMemberTxnDO.TYPE_UNDO).equals(t.getType()) ? -1 : 1;
        }

        // 核心三大恒等式（0 分尾差）
        long turnover = actualRev + memberSpend;
        long totalReceived = actualRev + cardTopup;

        // 结清记录：订单数与优惠让利（已自动剔除 creditPending=true；1.4.0 #14b 同步汇总独立列 voucherOff 防漏算）
        List<BarOrderSettleDO> settles = settleService.listByDates(range);
        int orderCount = 0;
        long rateOff = 0L;
        long reduceOff = 0L;
        long voucherOff = 0L;
        long promoOff = 0L;
        long wipeOff = 0L;
        long memberPriceOff = 0L;
        long grouponOff = 0L;
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            orderCount += sign;
            rateOff += (long) sign * nz(s.getRateOff());
            reduceOff += (long) sign * nz(s.getReduceOff());
            voucherOff += (long) sign * nz(s.getVoucherOff());
            promoOff += (long) sign * nz(s.getPromoOff());
            wipeOff += (long) sign * nz(s.getWipeOff());
            memberPriceOff += (long) sign * nz(s.getMemberPriceOff());
            grouponOff += (long) sign * nz(s.getGrouponOff());
        }
        long discountAmount = rateOff + reduceOff + voucherOff + promoOff + wipeOff + memberPriceOff + grouponOff;

        // 赠送、退单、退款汇总（复用 BarStatsService.losses 口径）
        BarStatsService.Losses losses = statsService.losses(range);
        long giftAmount = (long) losses.getGiftAmount() + losses.getPromoGiftAmount();
        int giftCount = losses.getGiftCount() + losses.getPromoGiftCount();

        // 实时在桌未结（全店当前口径，复用 BarShiftService.unpaidNow）
        BarShiftService.Unpaid unpaidNow = shiftService.unpaidNow();
        long activeUnpaidAmount = unpaidNow.lines().stream()
                .mapToLong(l -> Math.max(0L, l.getRemaining()))
                .sum();

        // 累计签单未回（全量 STATUS_UNPAID，不截断 LIMIT 200）
        List<BarCreditTabDO> unpaidCredits = creditTabMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID));
        long unpaidCreditAmount = unpaidCredits.stream().mapToLong(c -> Math.max(0L, nz(c.getAmount()))).sum();

        // 组装实收通道列表（加总恒等于 actualRev）
        List<BizMethodRow> revChannels = new ArrayList<>();
        revChannels.add(methodRow(null, "微信支付", BarPaymentDO.METHOD_WECHAT, null, true, wxRev));
        revChannels.add(methodRow(null, "支付宝", BarPaymentDO.METHOD_ALIPAY, null, true, aliRev));
        revChannels.add(methodRow(null, "现金", BarPaymentDO.METHOD_CASH, null, true, cashRev));
        revChannels.add(methodRow(null, "美团券", BarPaymentDO.METHOD_GROUPON, BarGrouponDO.PLATFORM_MEITUAN, true, meituanRev));
        revChannels.add(methodRow(null, "抖音券", BarPaymentDO.METHOD_GROUPON, BarGrouponDO.PLATFORM_DOUYIN, true, douyinRev));
        if (grouponOtherRev != 0L) {
            revChannels.add(methodRow(null, "其他团购券", BarPaymentDO.METHOD_GROUPON, null, true, grouponOtherRev));
        }
        List<BizMethodRow> customRevItems = customRevMap.values().stream()
                .filter(a -> a.amount != 0L)
                .map(MethodAcc::toRow)
                .toList();
        revChannels.addAll(customRevItems);

        List<BizMethodRow> nonRevItems = nonRevMap.values().stream()
                .filter(a -> a.amount != 0L)
                .map(MethodAcc::toRow)
                .toList();

        List<BizMethodRow> methodItems = allMethodMap.values().stream()
                .filter(a -> a.amount != 0L)
                .map(MethodAcc::toRow)
                .toList();

        List<BizTopupChannelRow> topupMethods = topupChannelMap.values().stream()
                .filter(a -> a.amount != 0L)
                .map(a -> {
                    BizTopupChannelRow r = new BizTopupChannelRow();
                    r.setMethod(a.method);
                    r.setPayMethodId(a.payMethodId);
                    r.setLabel(a.label);
                    r.setAmount(a.amount);
                    r.setCount(Math.max(0, a.count));
                    return r;
                })
                .toList();

        vo.setTurnover(turnover);
        vo.setActualRev(actualRev);
        vo.setTotalReceived(totalReceived);
        vo.setCardTopup(cardTopup);
        vo.setMemberSpend(memberSpend);
        vo.setMemberPrincipalSpend(memberPrincipalSpend);
        vo.setMemberGiftSpend(memberGiftSpend);
        vo.setWxRev(wxRev);
        vo.setAliRev(aliRev);
        vo.setCashRev(cashRev);
        vo.setMeituanRev(meituanRev);
        vo.setDouyinRev(douyinRev);
        vo.setGrouponOtherRev(grouponOtherRev);
        vo.setGroupRev(groupRev);
        vo.setOtherRev(otherRev);
        vo.setNonRevAmount(nonRevAmount);
        vo.setOrderCount(orderCount);
        vo.setAvgOrderAmount(orderCount > 0 ? Math.round((double) turnover / orderCount) : 0L);
        vo.setDiscountAmount(discountAmount);
        vo.setRateOff(rateOff);
        vo.setReduceOff(reduceOff);
        vo.setVoucherOff(voucherOff);
        vo.setPromoOff(promoOff);
        vo.setWipeOff(wipeOff);
        vo.setMemberPriceOff(memberPriceOff);
        vo.setGrouponOff(grouponOff);
        vo.setGiftCount(giftCount);
        vo.setGiftAmount(giftAmount);
        vo.setVoidCount(losses.getVoidCount());
        vo.setVoidAmount((long) losses.getVoidAmount());
        vo.setRefundCount(losses.getRefundCount());
        vo.setRefundAmount((long) losses.getRefundAmount());
        vo.setActiveUnpaidCount(unpaidNow.count());
        vo.setActiveUnpaidAmount(activeUnpaidAmount);
        vo.setUnpaidCreditCount(unpaidCredits.size());
        vo.setUnpaidCreditAmount(unpaidCreditAmount);
        vo.setMemberModuleOn(moduleService.isOn(BarModules.MEMBER));
        vo.setRevChannels(revChannels);
        vo.setCustomRevItems(customRevItems);
        vo.setNonRevItems(nonRevItems);
        vo.setMethodItems(methodItems);
        vo.setTopupMethods(topupMethods);

        // v1.7.0 #7：营业报表区间支出与净结余（严格权限脱敏：仅店主或具备账本权限者透出固定日摊/手续费/非现金记账/总支出/净结余）
        fillBizExpenses(vo, range, today, actualRev);
        return vo;
    }

    private void fillBizExpenses(BizReportVO vo, DateRange range, LocalDate today, long actualRev) {
        BarPermService.Perms curPerm = permService.current();
        boolean canSeeBooks = curPerm != null && (curPerm.isOwner() || curPerm.isReadOnly() || curPerm.isCanSeeBooks());
        boolean ledgerOn = moduleService.isOn(BarModules.LEDGER);
        boolean canEditFixed = curPerm != null && curPerm.isOwner() && !curPerm.isReadOnly() && ledgerOn;

        vo.setLedgerModuleOn(ledgerOn);
        vo.setCanSeeBooks(canSeeBooks);
        vo.setCanEditFixed(canEditFixed);

        List<BarCashExpenseDO> cashRows = cashExpenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .ge(BarCashExpenseDO::getBizDate, range.from())
                .le(BarCashExpenseDO::getBizDate, range.to())
                .isNull(BarCashExpenseDO::getRemovedAt)
                .orderByDesc(BarCashExpenseDO::getSpentAt)
                .orderByDesc(BarCashExpenseDO::getId));
        long cashExpense = cashRows.stream().mapToLong(r -> nz(r.getAmount())).sum();
        vo.setCashExpense(cashExpense);

        List<BizExpenseRaw> merged = new ArrayList<>(cashRows.size());
        for (BarCashExpenseDO c : cashRows) {
            int cat = c.getCategory() == null ? BarCashExpenseDO.CATEGORY_OTHER : c.getCategory();
            merged.add(new BizExpenseRaw(
                    c.getId(), BarLedgerService.SOURCE_CASH, cat,
                    nz(c.getAmount()), c.getNote(),
                    c.getBizDate() != null ? c.getBizDate().toString() : "",
                    c.getSpentAt(), c.getSpentBy()));
        }

        if (canSeeBooks) {
            long ledgerExpense = 0L;
            long fixedExpense = 0L;
            long feeExpense = 0L;
            long fixedDailyFen = 0L;
            if (ledgerOn) {
                List<BarLedgerExpenseDO> ledgerRows = ledgerExpenseMapper.selectList(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                        .ge(BarLedgerExpenseDO::getBizDate, range.from())
                        .le(BarLedgerExpenseDO::getBizDate, range.to())
                        .isNull(BarLedgerExpenseDO::getRemovedAt)
                        .orderByDesc(BarLedgerExpenseDO::getSpentAt)
                        .orderByDesc(BarLedgerExpenseDO::getId));
                for (BarLedgerExpenseDO e : ledgerRows) {
                    long amt = nz(e.getAmount());
                    ledgerExpense += amt;
                    int cat = e.getCategory() == null ? BarCashExpenseDO.CATEGORY_OTHER : e.getCategory();
                    merged.add(new BizExpenseRaw(
                            e.getId(), BarLedgerService.SOURCE_LEDGER, cat,
                            amt, e.getNote(),
                            e.getBizDate() != null ? e.getBizDate().toString() : "",
                            e.getSpentAt(), e.getSpentBy()));
                }
                BarLedgerService.FixedFeeRange ff = ledgerService.fixedAndFeeForRange(range);
                fixedExpense = ff.fixedExpense();
                feeExpense = ff.feeExpense();
                fixedDailyFen = ledgerService.fixedDailyRateFen(today);
            }
            long manualExpense = cashExpense + ledgerExpense;
            long totalExpense = fixedExpense + manualExpense + feeExpense;
            vo.setLedgerExpense(ledgerExpense);
            vo.setManualExpense(manualExpense);
            vo.setFixedExpense(fixedExpense);
            vo.setFixedDailyFen(fixedDailyFen);
            vo.setFeeExpense(feeExpense);
            vo.setTotalExpense(totalExpense);
            vo.setNetBalance(actualRev - totalExpense);
        } else {
            // 严格脱敏：非店主且无账本权员工绝不透出固定日摊、手续费、非现金记账、总支出与净结余
            vo.setLedgerExpense(null);
            vo.setManualExpense(cashExpense);
            vo.setFixedExpense(null);
            vo.setFixedDailyFen(null);
            vo.setFeeExpense(null);
            vo.setTotalExpense(null);
            vo.setNetBalance(null);
        }

        merged.sort(Comparator.comparing(BizExpenseRaw::spentAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(BizExpenseRaw::source)
                .thenComparing(BizExpenseRaw::id, Comparator.nullsLast(Comparator.reverseOrder())));
        vo.setExpenseItemCount(merged.size());
        int limit = Math.min(merged.size(), EXPENSE_ITEMS_MAX);
        Map<Long, String> nameCache = new HashMap<>();
        List<BizExpenseRow> rows = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            BizExpenseRaw raw = merged.get(i);
            BizExpenseRow row = new BizExpenseRow();
            row.setId(raw.id());
            row.setSource(raw.source());
            row.setCategory(raw.category());
            row.setCategoryKey(BarLedgerService.keyOf(raw.category()));
            row.setCategoryName(expenseCategoryName(raw.category()));
            row.setAmount(raw.amount());
            row.setNote(raw.note() == null ? "" : raw.note());
            row.setBizDate(raw.bizDate());
            row.setSpentAt(raw.spentAt());
            row.setSpentByName(raw.spentBy() == null ? "" : nameCache.computeIfAbsent(raw.spentBy(), staffNameService::getNickname));
            rows.add(row);
        }
        vo.setExpenseItems(rows);
    }

    private static String expenseCategoryName(int category) {
        return switch (category) {
            case BarCashExpenseDO.CATEGORY_STOCK -> "进货";
            case BarCashExpenseDO.CATEGORY_FRESH -> "冰块水果";
            case BarCashExpenseDO.CATEGORY_REPAIR -> "维修";
            default -> "其他";
        };
    }

    private record BizExpenseRaw(
            Long id,
            String source,
            int category,
            long amount,
            String note,
            String bizDate,
            LocalDateTime spentAt,
            Long spentBy) {
    }

    // =========================================================================
    // 2. #5 商品售卖状况（GET /bar/report/goods-sales）
    // =========================================================================

    public GoodsSalesReportVO goodsSalesReport(String fromDateStr, String toDateStr, String modeRaw, String itemTypeRaw) {
        requireReportAccess("商品状况", "rpt_goods", "rpt_sales", "rpt_output");
        LocalDate today = bizDayService.today();
        DateRange range = resolveRange(fromDateStr, toDateStr, today);

        String mode = (modeRaw == null || modeRaw.isBlank()) ? "sales" : modeRaw.trim().toLowerCase(Locale.ROOT);
        if (!"sales".equals(mode) && !"output".equals(mode)) {
            throw invalidParamException("mode 仅支持 sales 或 output");
        }
        String itemType = (itemTypeRaw == null || itemTypeRaw.isBlank()) ? "all" : itemTypeRaw.trim().toLowerCase(Locale.ROOT);
        if (!"all".equals(itemType) && !"single".equals(itemType) && !"combo".equals(itemType)) {
            throw invalidParamException("itemType 仅支持 all、single 或 combo");
        }
        if ("output".equals(mode)) {
            itemType = "single";
        }

        Set<Long> allowedCats = permService.allowedCategoryIds();

        GoodsSalesReportVO vo = new GoodsSalesReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setMode(mode);
        vo.setItemType(itemType);
        vo.setCategoryRestricted(allowedCats != null);

        List<BarCategoryDO> allCats = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .orderByAsc(BarCategoryDO::getSort)
                .orderByAsc(BarCategoryDO::getId));
        Map<Long, String> catNames = new LinkedHashMap<>();
        for (BarCategoryDO c : allCats) {
            if (allowedCats == null || allowedCats.contains(c.getId())) {
                catNames.put(c.getId(), c.getName());
            }
        }

        Map<Long, BarProductDO> prodById = productMapper.selectList().stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        Map<Long, BarProductSkuDO> mainSkuByProd = loadMainSkuByProduct(skuMapper.selectList());

        // 1) Set A：结清营业日落入区间、已实结（非签单未回款）且未被反结账冲销的有效结清订单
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
        if (!settledInRangeByOrder.isEmpty()) {
            Set<Long> validSettledIds = new HashSet<>();
            for (List<Long> chunk : chunks(settledInRangeByOrder.keySet())) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null
                            && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                            && !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                        validSettledIds.add(o.getId());
                    }
                });
            }
            settledInRangeByOrder.keySet().retainAll(validSettledIds);
        }

        // 2) Set B：区间内有效下单批次中当前仍未结清（无有效结清/签单挂账占位）的在桌进行中订单
        List<BarOrderBatchDO> rangeBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .ge(BarOrderBatchDO::getBizDate, range.from())
                .le(BarOrderBatchDO::getBizDate, range.to()));
        Set<Long> validRangeBatchIds = new HashSet<>();
        Set<Long> candidateOpenOrderIds = new HashSet<>();
        for (BarOrderBatchDO b : rangeBatches) {
            if (Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                continue;
            }
            validRangeBatchIds.add(b.getId());
            if (b.getOrderId() != null && !settledInRangeByOrder.containsKey(b.getOrderId())) {
                candidateOpenOrderIds.add(b.getOrderId());
            }
        }

        Map<Long, BarOrderDO> openOrders = new HashMap<>();
        if (!candidateOpenOrderIds.isEmpty()) {
            Map<Long, BarOrderDO> candMap = new HashMap<>();
            for (List<Long> chunk : chunks(candidateOpenOrderIds)) {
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
                        // 签单未回占位不会被反结账冲销；若订单已回款后反结账回进行中（STATUS_OPEN 且 creditAmount<=0），允许回到 Set B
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

        if (settledInRangeByOrder.isEmpty() && openOrders.isEmpty()) {
            vo.setCategories(buildEmptyGoodsCategories(catNames));
            return vo;
        }

        Map<Long, BarOrderItemDO> allItemById = new HashMap<>();
        List<ItemWithReplay> targetItems = new ArrayList<>();
        Set<Long> giftedNormalIds = new HashSet<>();

        // 3) 处理 Set A：加载有效批次明细 + 结清后退款 BarShareService.replay（严格扣减全额/部分/按杯/退团购券退款）
        if (!settledInRangeByOrder.isEmpty()) {
            Set<Long> settledOrderIds = settledInRangeByOrder.keySet();
            Set<Long> settledValidBatchIds = new HashSet<>();
            for (List<Long> chunk : chunks(settledOrderIds)) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk))
                        .forEach(b -> {
                            if (!Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled())) {
                                settledValidBatchIds.add(b.getId());
                            }
                        });
            }

            List<BarOrderItemDO> settledItems = new ArrayList<>();
            for (List<Long> chunk : chunks(settledValidBatchIds)) {
                settledItems.addAll(itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getBatchId, chunk)
                        .orderByAsc(BarOrderItemDO::getId)));
            }

            List<BarRefundDO> allAfterRefunds = new ArrayList<>();
            for (List<Long> chunk : chunks(settledOrderIds)) {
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
            for (List<Long> chunk : chunks(orphanOrderIds)) {
                settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                                .in(BarOrderSettleDO::getOrderId, chunk)
                                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                                .orderByAsc(BarOrderSettleDO::getId))
                        .forEach(s -> lastSettleIdByOrphanOrder.put(s.getOrderId(), s.getId()));
            }

            Map<Long, BarShareService.Replay> replayByOrder = new HashMap<>(settledInRangeByOrder.size() * 2);
            for (BarOrderSettleDO s : settledInRangeByOrder.values()) {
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
                replayByOrder.put(s.getOrderId(),
                        BarShareService.replay(s, matchedRefunds, refundLines, refundPayments, memberBacks));
            }

            for (BarOrderItemDO it : settledItems) {
                BarShareService.Replay replay = replayByOrder.get(it.getOrderId());
                if (replay == null) {
                    continue;
                }
                allItemById.put(it.getId(), it);
                targetItems.add(new ItemWithReplay(it, replay));
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(it.getGiftQuantity()) > 0) {
                    giftedNormalIds.add(it.getId());
                }
            }
        }

        // 4) 处理 Set B：加载在桌订单全部未取消批次（含 prepayPending）以等比摊开整单减免/代金券/抹零，再仅读取有效区间批次明细
        Map<Long, Integer> openSharesByItemId = new HashMap<>();
        Map<Long, Integer> openGrouponRecordedByItem = new HashMap<>();
        if (!openOrders.isEmpty()) {
            Set<Long> openNonCanceledBatchIds = new HashSet<>();
            for (List<Long> chunk : chunks(openOrders.keySet())) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk))
                        .forEach(b -> {
                            if (!Boolean.TRUE.equals(b.getPrepayCanceled())) {
                                openNonCanceledBatchIds.add(b.getId());
                            }
                        });
            }
            Map<Long, List<BarOrderItemDO>> openItemsByOrder = new HashMap<>();
            for (List<Long> chunk : chunks(openNonCanceledBatchIds)) {
                itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .in(BarOrderItemDO::getBatchId, chunk)
                                .orderByAsc(BarOrderItemDO::getId))
                        .forEach(it -> {
                            if (!openOrders.containsKey(it.getOrderId())) {
                                return;
                            }
                            allItemById.put(it.getId(), it);
                            openItemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
                            if (validRangeBatchIds.contains(it.getBatchId())) {
                                targetItems.add(new ItemWithReplay(it, null));
                                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(it.getGiftQuantity()) > 0) {
                                    giftedNormalIds.add(it.getId());
                                }
                            }
                        });
            }
            for (Map.Entry<Long, List<BarOrderItemDO>> e : openItemsByOrder.entrySet()) {
                BarOrderDO o = openOrders.get(e.getKey());
                if (o != null) {
                    // 传入全部未取消明细且 hasFilteredBatch=false，确保整单减免/代金券/抹零按全单等比摊开，不错压非 prepay 明细
                    openSharesByItemId.putAll(BarWaiterPerfService.allocateOpenOrderShares(o, e.getValue(), false));
                }
            }
            for (List<Long> chunk : chunks(openOrders.keySet())) {
                openGrouponRecordedByItem.putAll(couponQuery.recordedByItem(chunk));
            }
        }

        if (targetItems.isEmpty()) {
            vo.setCategories(buildEmptyGoodsCategories(catNames));
            return vo;
        }

        Map<Long, Integer> netSysCouponQtyByItem = resolveNetSystemCouponQtyByItem(giftedNormalIds);

        // 5) 统计顶部全授权汇总（跨 all/single/combo/output 恒定）与当前筛选列表明细
        boolean salesMode = "sales".equals(mode);
        long summaryGross = 0L;
        long summaryNet = 0L;
        long summaryGift = 0L;
        long filteredGross = 0L;
        long filteredNet = 0L;
        long filteredGift = 0L;
        long summarySoldQty = 0L;
        long summaryGiftQty = 0L;
        long summaryCouponQty = 0L;
        long summaryTotalQty = 0L;

        Map<String, GoodsAcc> rowAccMap = new LinkedHashMap<>();
        Map<Long, CatAcc> catAccMap = new LinkedHashMap<>();
        for (Map.Entry<Long, String> ce : catNames.entrySet()) {
            catAccMap.put(ce.getKey(), new CatAcc(ce.getKey(), ce.getValue()));
        }

        // 5a) 销售口径（用于顶部全授权折前/折后/赠送汇总 + sales 模式筛选列表）
        for (ItemWithReplay ir : targetItems) {
            BarOrderItemDO it = ir.item();
            BarShareService.Replay replay = ir.replay();
            if (!BarOrderItemDO.countsForMoney(it)) {
                continue;
            }
            int activeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
            if (activeQty <= 0) {
                continue;
            }
            int kind = BarOrderItemDO.kindOf(it.getKind());
            boolean isGrouponSet = kind == BarOrderItemDO.KIND_SET;
            boolean isCombo = BarOrderItemDO.isBundleParent(it);

            Long catId;
            String catName;
            if (isGrouponSet) {
                catId = GROUPON_CATEGORY_ID;
                catName = "团购套餐";
            } else {
                BarProductDO p = it.getProductId() != null ? prodById.get(it.getProductId()) : null;
                catId = (p != null && p.getCategoryId() != null) ? p.getCategoryId() : 0L;
                catName = catNames.getOrDefault(catId, "其他");
            }

            if (allowedCats != null && (catId == null || catId <= 0 || !allowedCats.contains(catId))) {
                continue;
            }

            int soldQty;
            int giftQty;
            int couponQty;
            long grossAmt;
            long netAmt;
            long giftAmt;
            if (isGrouponSet) {
                if (replay != null) {
                    BarShareService.ItemShare line = replay.split().line(it.getId());
                    int refundedSets = Math.min(activeQty, Math.max(0, replay.couponSetsOf(it.getId())));
                    if (line != null && line.share() > 0 && replay.left(it.getId()) <= 0) {
                        refundedSets = activeQty;
                    }
                    int netSets = Math.max(0, activeQty - refundedSets);
                    couponQty = netSets;
                    soldQty = 0;
                    giftQty = 0;
                    grossAmt = nz(it.getUnitPrice()) > 0
                            ? (long) nz(it.getUnitPrice()) * netSets
                            : Math.round((double) Math.max(0L, nz(it.getAmount())) * netSets / activeQty);
                    netAmt = (netSets > 0 && line != null)
                            ? Math.min(grossAmt, Math.max(0L, replay.left(it.getId())))
                            : 0L;
                } else {
                    couponQty = Math.min(activeQty, Math.max(0, openGrouponRecordedByItem.getOrDefault(it.getId(), 0)));
                    soldQty = activeQty - couponQty;
                    giftQty = 0;
                    grossAmt = nz(it.getUnitPrice()) > 0
                            ? (long) nz(it.getUnitPrice()) * activeQty
                            : Math.max(0L, nz(it.getAmount()));
                    netAmt = openSharesByItemId.containsKey(it.getId())
                            ? Math.min(grossAmt, Math.max(0L, openSharesByItemId.get(it.getId())))
                            : grossAmt;
                }
                giftAmt = 0L;
            } else {
                int rawGiftQty = Math.min(nz(it.getGiftQuantity()), activeQty);
                int origCharged = activeQty - rawGiftQty;
                couponQty = Math.min(rawGiftQty, Math.max(0, netSysCouponQtyByItem.getOrDefault(it.getId(), 0)));
                giftQty = rawGiftQty - couponQty;
                if (replay != null) {
                    int taken = Math.min(origCharged, Math.max(0, replay.takenCups(it.getId())));
                    soldQty = Math.max(0, origCharged - taken);
                    grossAmt = nz(it.getUnitPrice()) > 0
                            ? (long) nz(it.getUnitPrice()) * soldQty
                            : (origCharged > 0 ? Math.round((double) Math.max(0L, nz(it.getAmount())) * soldQty / origCharged) : 0L);
                    BarShareService.ItemShare line = replay.split().line(it.getId());
                    netAmt = (soldQty > 0 && line != null)
                            ? Math.min(grossAmt, Math.max(0L, replay.left(it.getId())))
                            : 0L;
                } else {
                    soldQty = origCharged;
                    grossAmt = nz(it.getUnitPrice()) > 0
                            ? (long) nz(it.getUnitPrice()) * soldQty
                            : Math.max(0L, nz(it.getAmount()));
                    netAmt = soldQty > 0
                            ? Math.min(grossAmt, Math.max(0L, openSharesByItemId.getOrDefault(it.getId(), 0)))
                            : 0L;
                }
                giftAmt = giftQty > 0 ? (long) nz(it.getUnitPrice()) * giftQty : 0L;
            }

            int netTotalQty = soldQty + giftQty + couponQty;
            if (netTotalQty <= 0) {
                continue;
            }

            // 顶部汇总严格跨 itemType 保持全授权范围口径一致
            summaryGross += grossAmt;
            summaryNet += netAmt;
            summaryGift += giftAmt;

            if (salesMode) {
                if ("single".equals(itemType) && isCombo) {
                    continue;
                }
                if ("combo".equals(itemType) && !isCombo) {
                    continue;
                }
                filteredGross += grossAmt;
                filteredNet += netAmt;
                filteredGift += giftAmt;
                summarySoldQty += soldQty;
                summaryGiftQty += giftQty;
                summaryCouponQty += couponQty;
                summaryTotalQty += netTotalQty;

                String name = it.getProductName() == null || it.getProductName().isBlank() ? "未命名商品" : it.getProductName().trim();
                Long rowProdId = isGrouponSet
                        ? (it.getGrouponId() != null ? it.getGrouponId() : 0L)
                        : (it.getProductId() != null ? it.getProductId() : 0L);
                String key = isGrouponSet
                        ? ("g:" + (it.getGrouponId() != null ? it.getGrouponId() : name))
                        : ("p:" + (rowProdId > 0 ? rowProdId : name) + ":" + (isCombo ? "1" : "0"));
                String comboSource = isGrouponSet ? "groupon" : (isCombo ? "shop" : null);

                String mainUnit = isGrouponSet ? "份" : resolveMainUnit(rowProdId > 0 ? prodById.get(rowProdId) : null,
                        rowProdId > 0 ? mainSkuByProd.get(rowProdId) : null);

                GoodsAcc acc = rowAccMap.computeIfAbsent(key,
                        k -> new GoodsAcc(rowProdId, name, catId, catName, isCombo, comboSource, mainUnit));
                acc.soldQty += soldQty;
                acc.giftQty += giftQty;
                acc.couponQty += couponQty;
                acc.totalQty += netTotalQty;
                acc.grossAmount += grossAmt;
                acc.netAmount += netAmt;
                acc.giftAmount += giftAmt;

                CatAcc ca = catAccMap.computeIfAbsent(catId, k -> new CatAcc(catId, catName));
                ca.soldQty += soldQty;
                ca.giftQty += giftQty;
                ca.couponQty += couponQty;
                ca.totalQty += netTotalQty;
                ca.grossAmount += grossAmt;
                ca.netAmount += netAmt;
                ca.giftAmount += giftAmt;
                ca.itemKeys.add(key);
            }
        }

        // 5b) 出品口径（output 态：复用 BarOrderItemDO.countsForOps，纯单品拆包还原无套餐，
        //     1.4.0 #1c / Helium P1-3：单支数量 100% 复用 BarStockService.accumulateLegacySettles 换算逻辑
        //     [读 it.getUnitRatio()，老单空值回退 skuMap.get(skuId).getUnitRatio()，先扣退杯/退套再乘 ratio，绝不乘金额]）
        if (!salesMode) {
            filteredGross = summaryGross;
            filteredNet = summaryNet;
            filteredGift = summaryGift;
            Set<Long> fallbackSkuIds = new HashSet<>();
            for (ItemWithReplay ir : targetItems) {
                BarOrderItemDO it = ir.item();
                if (BarOrderItemDO.countsForOps(it)
                        && (it.getUnitRatio() == null || it.getUnitRatio() < 1)
                        && it.getSkuId() != null) {
                    fallbackSkuIds.add(it.getSkuId());
                }
            }
            Map<Long, BarProductSkuDO> skuMap = new HashMap<>();
            for (List<Long> chunk : chunks(fallbackSkuIds)) {
                skuMapper.selectBatchIds(chunk).forEach(sk -> {
                    if (sk != null && sk.getId() != null) {
                        skuMap.put(sk.getId(), sk);
                    }
                });
            }
            for (ItemWithReplay ir : targetItems) {
                BarOrderItemDO it = ir.item();
                BarShareService.Replay replay = ir.replay();
                if (!BarOrderItemDO.countsForOps(it)) {
                    continue;
                }
                int activeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                if (activeQty <= 0) {
                    continue;
                }
                BarProductDO p = it.getProductId() != null ? prodById.get(it.getProductId()) : null;
                Long catId = (p != null && p.getCategoryId() != null) ? p.getCategoryId() : 0L;
                String catName = catNames.getOrDefault(catId, "其他");
                if (allowedCats != null && (catId <= 0 || !allowedCats.contains(catId))) {
                    continue;
                }

                int kind = BarOrderItemDO.kindOf(it.getKind());
                int soldQty;
                int giftQty;
                int couponQty;
                long grossAmt = 0L;
                long netAmt = 0L;
                long giftAmt = 0L;

                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    BarOrderItemDO parent = it.getParentId() == null ? null : allItemById.get(it.getParentId());
                    int setQty = Math.max(1, nz(it.getSetQty()));
                    if (parent != null && BarOrderItemDO.kindOf(parent.getKind()) == BarOrderItemDO.KIND_SET) {
                        int parentActive = Math.max(0, nz(parent.getQuantity()) - nz(parent.getVoidQuantity()));
                        if (replay != null) {
                            BarShareService.ItemShare pLine = replay.split().line(parent.getId());
                            int refundedSets = Math.min(parentActive, Math.max(0, replay.couponSetsOf(parent.getId())));
                            if (pLine != null && pLine.share() > 0 && replay.left(parent.getId()) <= 0) {
                                refundedSets = parentActive;
                            }
                            int refundedCups = (int) Math.min((long) activeQty, (long) refundedSets * setQty);
                            couponQty = Math.max(0, activeQty - refundedCups);
                            giftQty = 0;
                            soldQty = 0;
                        } else {
                            int parentCoupon = Math.min(parentActive, Math.max(0, openGrouponRecordedByItem.getOrDefault(parent.getId(), 0)));
                            couponQty = (int) Math.min((long) activeQty, (long) parentCoupon * setQty);
                            giftQty = 0;
                            soldQty = activeQty - couponQty;
                        }
                    } else {
                        int rawGiftQty = Math.min(nz(it.getGiftQuantity()), activeQty);
                        int parentCoupon = parent == null ? 0 : Math.max(0, netSysCouponQtyByItem.getOrDefault(parent.getId(), 0));
                        couponQty = (int) Math.min((long) rawGiftQty, (long) parentCoupon * setQty);
                        giftQty = rawGiftQty - couponQty;
                        int origSoldChild = activeQty - rawGiftQty;
                        int refundedChild = 0;
                        if (replay != null && parent != null) {
                            int pActive = Math.max(0, nz(parent.getQuantity()) - nz(parent.getVoidQuantity()));
                            int pOrigCharged = Math.max(0, pActive - Math.min(nz(parent.getGiftQuantity()), pActive));
                            int pTaken = Math.min(pOrigCharged, Math.max(0, replay.takenCups(parent.getId())));
                            refundedChild = (int) Math.min((long) origSoldChild, (long) pTaken * setQty);
                        }
                        soldQty = Math.max(0, origSoldChild - refundedChild);
                    }
                } else {
                    int rawGiftQty = Math.min(nz(it.getGiftQuantity()), activeQty);
                    int origCharged = activeQty - rawGiftQty;
                    couponQty = Math.min(rawGiftQty, Math.max(0, netSysCouponQtyByItem.getOrDefault(it.getId(), 0)));
                    giftQty = rawGiftQty - couponQty;
                    if (replay != null) {
                        int taken = Math.min(origCharged, Math.max(0, replay.takenCups(it.getId())));
                        soldQty = Math.max(0, origCharged - taken);
                        grossAmt = nz(it.getUnitPrice()) > 0
                                ? (long) nz(it.getUnitPrice()) * soldQty
                                : (origCharged > 0 ? Math.round((double) Math.max(0L, nz(it.getAmount())) * soldQty / origCharged) : 0L);
                        BarShareService.ItemShare line = replay.split().line(it.getId());
                        netAmt = (soldQty > 0 && line != null)
                                ? Math.min(grossAmt, Math.max(0L, replay.left(it.getId())))
                                : 0L;
                    } else {
                        soldQty = origCharged;
                        grossAmt = nz(it.getUnitPrice()) > 0
                                ? (long) nz(it.getUnitPrice()) * soldQty
                                : Math.max(0L, nz(it.getAmount()));
                        netAmt = soldQty > 0
                                ? Math.min(grossAmt, Math.max(0L, openSharesByItemId.getOrDefault(it.getId(), 0)))
                                : 0L;
                    }
                    giftAmt = giftQty > 0 ? (long) nz(it.getUnitPrice()) * giftQty : 0L;
                }

                int netTotalQty = soldQty + giftQty + couponQty;
                if (netTotalQty <= 0) {
                    continue;
                }

                int ratio = it.getUnitRatio() != null && it.getUnitRatio() >= 1 ? it.getUnitRatio()
                        : (it.getSkuId() != null && skuMap.containsKey(it.getSkuId()) && skuMap.get(it.getSkuId()).getUnitRatio() != null
                        ? Math.max(1, skuMap.get(it.getSkuId()).getUnitRatio()) : 1);
                long outSoldQty = (long) soldQty * ratio;
                long outGiftQty = (long) giftQty * ratio;
                long outCouponQty = (long) couponQty * ratio;
                long outTotalQty = outSoldQty + outGiftQty + outCouponQty;

                summarySoldQty += outSoldQty;
                summaryGiftQty += outGiftQty;
                summaryCouponQty += outCouponQty;
                summaryTotalQty += outTotalQty;

                String name = it.getProductName() == null || it.getProductName().isBlank() ? "未命名商品" : it.getProductName().trim();
                Long rowProdId = it.getProductId() != null ? it.getProductId() : 0L;
                String key = "o:" + (rowProdId > 0 ? rowProdId : name);

                String mainUnit = resolveMainUnit(rowProdId > 0 ? prodById.get(rowProdId) : null,
                        rowProdId > 0 ? mainSkuByProd.get(rowProdId) : null);

                GoodsAcc acc = rowAccMap.computeIfAbsent(key,
                        k -> new GoodsAcc(rowProdId, name, catId, catName, false, null, mainUnit));
                acc.soldQty += outSoldQty;
                acc.giftQty += outGiftQty;
                acc.couponQty += outCouponQty;
                acc.totalQty += outTotalQty;
                acc.grossAmount += grossAmt;
                acc.netAmount += netAmt;
                acc.giftAmount += giftAmt;

                CatAcc ca = catAccMap.computeIfAbsent(catId, k -> new CatAcc(catId, catName));
                ca.soldQty += outSoldQty;
                ca.giftQty += outGiftQty;
                ca.couponQty += outCouponQty;
                ca.totalQty += outTotalQty;
                ca.grossAmount += grossAmt;
                ca.netAmount += netAmt;
                ca.giftAmount += giftAmt;
                ca.itemKeys.add(key);
            }
        }

        // 6) 排序输出
        Comparator<GoodsAcc> rowComp = salesMode
                ? Comparator.comparingLong((GoodsAcc a) -> a.netAmount).reversed()
                .thenComparing(Comparator.comparingLong((GoodsAcc a) -> a.totalQty).reversed())
                .thenComparing(a -> a.name)
                : Comparator.comparingLong((GoodsAcc a) -> a.totalQty).reversed()
                .thenComparing(a -> a.name);

        List<GoodsItemRow> rows = rowAccMap.values().stream()
                .sorted(rowComp)
                .map(GoodsAcc::toRow)
                .toList();

        List<GoodsCategoryRow> categories = catAccMap.values().stream()
                .map(CatAcc::toRow)
                .toList();

        vo.setTotalGrossAmount(summaryGross);
        vo.setTotalNetAmount(summaryNet);
        vo.setTotalGiftAmount(summaryGift);
        vo.setFilteredGrossAmount(filteredGross);
        vo.setFilteredNetAmount(filteredNet);
        vo.setFilteredGiftAmount(filteredGift);
        vo.setTotalSoldQty(summarySoldQty);
        vo.setTotalGiftQty(summaryGiftQty);
        vo.setTotalCouponQty(summaryCouponQty);
        vo.setTotalQty(summaryTotalQty);
        vo.setCategories(categories);
        vo.setItems(rows);
        return vo;
    }

    private Map<Long, Integer> resolveNetSystemCouponQtyByItem(Set<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Map.of();
        }
        List<BarOrderAdjustDO> adjusts = new ArrayList<>();
        for (List<Long> chunk : chunks(itemIds)) {
            adjusts.addAll(adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                    .in(BarOrderAdjustDO::getItemId, chunk)
                    .orderByAsc(BarOrderAdjustDO::getId)));
        }
        Set<Long> couponGiftIds = new HashSet<>();
        Map<Long, Integer> netByItem = new HashMap<>();
        for (BarOrderAdjustDO a : adjusts) {
            if (BarAdjustService.isCouponGift(a)) {
                couponGiftIds.add(a.getId());
                if (a.getItemId() != null) {
                    netByItem.merge(a.getItemId(), nz(a.getQuantity()), Integer::sum);
                }
            }
        }
        if (couponGiftIds.isEmpty()) {
            return Map.of();
        }
        for (BarOrderAdjustDO a : adjusts) {
            if (BarStatsService.isGiftReversal(a) && couponGiftIds.contains(a.getRefId()) && a.getItemId() != null) {
                netByItem.merge(a.getItemId(), -nz(a.getQuantity()), Integer::sum);
            }
        }
        netByItem.replaceAll((k, v) -> Math.max(0, v));
        return netByItem;
    }

    private static List<GoodsCategoryRow> buildEmptyGoodsCategories(Map<Long, String> catNames) {
        List<GoodsCategoryRow> list = new ArrayList<>(catNames.size());
        for (Map.Entry<Long, String> e : catNames.entrySet()) {
            GoodsCategoryRow r = new GoodsCategoryRow();
            r.setId(e.getKey());
            r.setName(e.getValue());
            list.add(r);
        }
        return list;
    }

    // =========================================================================
    // 3. #9 桌台状况（GET /bar/report/table-status）
    // =========================================================================

    public TableStatusReportVO tableStatusReport(String dateStr, Long filterAreaId) {
        requireReportAccess("桌台状况", "rpt_table");
        LocalDate today = bizDayService.today();
        LocalDate day = resolveSingleDay(dateStr, today);
        boolean isTodayQuery = day.equals(today);

        // 1.5.0 Carbon P0-2：严守职位金额隐私遮罩（hideOrderAmount / hideTableCardAmount），防明文与金额排序侧信道泄漏
        BarPermService.Perms curP = permService.current();
        boolean maskAmount = curP != null && !curP.isOwner() && curP.getExtPerms() != null
                && (Boolean.TRUE.equals(curP.getExtPerms().getHideOrderAmount())
                || Boolean.TRUE.equals(curP.getExtPerms().getHideTableCardAmount()));

        TableStatusReportVO vo = new TableStatusReportVO();
        vo.setToday(today.toString());
        vo.setDate(day.toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(BarBizDayService.day(day)));
        vo.setAmountMasked(maskAmount);

        List<BarAreaDO> allAreas = areaMapper.selectList(new LambdaQueryWrapperX<BarAreaDO>()
                .orderByAsc(BarAreaDO::getSort)
                .orderByAsc(BarAreaDO::getId));
        Map<Long, String> areaNames = new LinkedHashMap<>();
        for (BarAreaDO a : allAreas) {
            areaNames.put(a.getId(), a.getName());
        }

        List<BarTableDO> allTables = tableMapper.selectList(new LambdaQueryWrapperX<BarTableDO>()
                .orderByAsc(BarTableDO::getSort)
                .orderByAsc(BarTableDO::getId));
        Map<Long, BarTableDO> tableById = new HashMap<>();
        Map<String, BarTableDO> physByNo = new HashMap<>();
        Map<Long, Integer> enabledTableCountByArea = new HashMap<>();
        int storeTotalTables = 0;

        for (BarTableDO t : allTables) {
            tableById.put(t.getId(), t);
            if (!Boolean.TRUE.equals(t.getTempReopen())) {
                if (Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(t.getStatus())) {
                    storeTotalTables++;
                    Long aid = (t.getAreaId() != null && areaNames.containsKey(t.getAreaId())) ? t.getAreaId() : 0L;
                    enabledTableCountByArea.merge(aid, 1, Integer::sum);
                    if (t.getNo() != null) {
                        physByNo.put(t.getNo().trim(), t);
                    }
                } else if (t.getNo() != null) {
                    physByNo.putIfAbsent(t.getNo().trim(), t);
                }
            }
        }

        // 1) 查找该营业日所有非取消的下单批次
        List<BarOrderBatchDO> dayBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getBizDate, day));
        Set<Long> candidateOrderIds = new HashSet<>();
        for (BarOrderBatchDO b : dayBatches) {
            if (!Boolean.TRUE.equals(b.getPrepayCanceled()) && b.getOrderId() != null) {
                candidateOrderIds.add(b.getOrderId());
            }
        }

        Map<Long, BarOrderDO> dayOrders = new LinkedHashMap<>();
        if (!candidateOrderIds.isEmpty()) {
            for (List<Long> chunk : chunks(candidateOrderIds)) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o == null) {
                        return;
                    }
                    if (Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                            || Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                        return;
                    }
                    if (o.isQuickOrder() || o.getTableId() == null || o.getTableId() <= 0) {
                        return;
                    }
                    if (Integer.valueOf(2).equals(o.getReserveKind())) {
                        return;
                    }
                    dayOrders.put(o.getId(), o);
                });
            }
        }
        // 1.5.0 Carbon P1-3：今日查询补全 0 批次但在座带定金/低消的物理桌单（如预订到店已付定金尚未点首轮酒水）
        if (isTodayQuery) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .isNotNull(BarOrderDO::getOpenKey)
                            .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                            .gt(BarOrderDO::getTableId, 0L))
                    .forEach(o -> {
                        if (o == null || dayOrders.containsKey(o.getId()) || o.isQuickOrder() || Integer.valueOf(2).equals(o.getReserveKind())) {
                            return;
                        }
                        boolean hasMoneyOrMin = (nz(o.getPaidAmount()) - nz(o.getRefundAmount()) > 0)
                                || (nz(o.getDepositAmount()) > 0)
                                || (nz(o.getMinSpend()) > 0 && !Boolean.TRUE.equals(o.getMinWaived()));
                        if (hasMoneyOrMin) {
                            dayOrders.put(o.getId(), o);
                        }
                    });
        }

        // 2) 拉取候选订单的全部未取消批次，按首个有效批次营业日单日归属（杜绝跨日订单在多日重复计入消费/开台/翻台）
        Map<Long, List<BarOrderBatchDO>> batchesByOrder = new HashMap<>();
        if (!dayOrders.isEmpty()) {
            for (List<Long> chunk : chunks(dayOrders.keySet())) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getOrderId, chunk)
                                .orderByAsc(BarOrderBatchDO::getId))
                        .forEach(b -> {
                            if (Boolean.TRUE.equals(b.getPrepayCanceled())) {
                                return;
                            }
                            batchesByOrder.computeIfAbsent(b.getOrderId(), k -> new ArrayList<>()).add(b);
                        });
            }
        }

        Set<Long> ownedOrderIds = new LinkedHashSet<>();
        Set<Long> activeBatchIds = new HashSet<>();
        Map<Long, Boolean> batchPrepayMap = new HashMap<>();
        for (Long oid : dayOrders.keySet()) {
            List<BarOrderBatchDO> list = batchesByOrder.getOrDefault(oid, List.of());
            if (list.isEmpty()) {
                // 0 批次定金/低消在座单：仅今日开台归属今日（无跨日重复风险）
                BarOrderDO ord = dayOrders.get(oid);
                LocalDate openDay = (ord != null && ord.getOpenedAt() != null)
                        ? BarBizDayService.naturalDate(ord.getOpenedAt()) : day;
                if (isTodayQuery && (day.equals(openDay) || openDay.isAfter(day))) {
                    ownedOrderIds.add(oid);
                }
                continue;
            }
            LocalDate minValidDay = null;
            LocalDate minAnyDay = null;
            for (BarOrderBatchDO b : list) {
                LocalDate bd = b.getBizDate();
                if (bd == null) {
                    continue;
                }
                if (minAnyDay == null || bd.isBefore(minAnyDay)) {
                    minAnyDay = bd;
                }
                if (!Boolean.TRUE.equals(b.getPrepayPending()) && (minValidDay == null || bd.isBefore(minValidDay))) {
                    minValidDay = bd;
                }
            }
            LocalDate ownerDay = minValidDay != null ? minValidDay : minAnyDay;
            if (!day.equals(ownerDay)) {
                continue;
            }
            ownedOrderIds.add(oid);
            for (BarOrderBatchDO b : list) {
                activeBatchIds.add(b.getId());
                batchPrepayMap.put(b.getId(), Boolean.TRUE.equals(b.getPrepayPending()));
            }
        }
        dayOrders.keySet().retainAll(ownedOrderIds);

        Map<Long, List<BarOrderItemDO>> itemsByOrder = new HashMap<>();
        if (!activeBatchIds.isEmpty()) {
            for (List<Long> chunk : chunks(activeBatchIds)) {
                itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .in(BarOrderItemDO::getBatchId, chunk)
                                .orderByAsc(BarOrderItemDO::getId))
                        .forEach(it -> itemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it));
            }
        }

        // 3) 支付方式名称、分渠道净已付 paidBreakdown（验券标「验券已付」）+ 已结清订单的结清后退款精确合计
        // 1.5.0 #2：同步收集按订单的收款流水、会员本赠精确净拆与门店代金券实抵（0 N+1）
        Map<Long, List<String>> methodNamesByOrder = new HashMap<>();
        Map<Long, Map<String, PaidBreakdownAcc>> paidBreakdownByOrder = new HashMap<>();
        Map<Long, List<BarPaymentDO>> paymentsByOrder = new HashMap<>();
        List<Long> memberPayIds = new ArrayList<>();
        Set<Long> settledDayOrderIds = new HashSet<>();
        for (BarOrderDO o : dayOrders.values()) {
            if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                settledDayOrderIds.add(o.getId());
            }
        }
        if (!dayOrders.isEmpty()) {
            for (List<Long> chunk : chunks(dayOrders.keySet())) {
                paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                                .in(BarPaymentDO::getOrderId, chunk)
                                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                                .orderByAsc(BarPaymentDO::getId))
                        .forEach(p -> {
                            paymentsByOrder.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>()).add(p);
                            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod()) && p.getId() != null) {
                                memberPayIds.add(p.getId());
                            }
                            List<String> ms = methodNamesByOrder.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>());
                            String lbl = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
                            if (!lbl.isEmpty() && !ms.contains(lbl)) {
                                ms.add(lbl);
                            }
                            accumulatePaidBreakdown(paidBreakdownByOrder.computeIfAbsent(p.getOrderId(), k -> new LinkedHashMap<>()), p);
                        });
            }
        }
        Map<Long, int[]> memberSplitByPayId = memberPayIds.isEmpty() ? Map.of() : payService.memberNetSplitByPaymentIds(memberPayIds);
        Map<Long, List<BarMemberCouponService.VoucherRedeemResult>> vouchersByOrder = dayOrders.isEmpty()
                ? Map.of()
                : memberCouponService.listUsedVouchersByOrderIds(dayOrders.keySet());
        Map<Long, Long> afterSettleRefundByOrder = new HashMap<>();
        Set<Long> pureVoucherZeroPayCandidates = new HashSet<>();
        if (!settledDayOrderIds.isEmpty()) {
            for (List<Long> chunk : chunks(settledDayOrderIds)) {
                refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                                .in(BarRefundDO::getOrderId, chunk)
                                .eq(BarRefundDO::getAfterSettle, true))
                        .forEach(r -> {
                            if (r.getOrderId() != null) {
                                afterSettleRefundByOrder.merge(r.getOrderId(), (long) Math.max(0, nz(r.getAmount())), Long::sum);
                            }
                        });
            }
            for (Long sid : settledDayOrderIds) {
                BarOrderDO so = dayOrders.get(sid);
                if (so != null && nz(so.getPayAmount()) == 0
                        && Math.max(0L, (long) nz(so.getPaidAmount()) - nz(so.getRefundAmount())) == 0L
                        && nz(so.getCreditAmount()) == 0
                        && vouchersByOrder.getOrDefault(sid, List.of()).isEmpty()) {
                    pureVoucherZeroPayCandidates.add(sid);
                }
            }
        }
        // 1.5.0 Carbon P0-1：识别「纯门店代金券结清后经 refundAll 原位冲回释放」的作废单，剔除出桌台状况
        Set<Long> pureVoucherReversedOrderIds = new HashSet<>();
        if (!pureVoucherZeroPayCandidates.isEmpty()) {
            for (List<Long> chunk : chunks(pureVoucherZeroPayCandidates)) {
                settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                                .in(BarOrderSettleDO::getOrderId, chunk)
                                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                                .gt(BarOrderSettleDO::getVoucherOff, 0))
                        .forEach(s -> {
                            if (s.getOrderId() != null) {
                                pureVoucherReversedOrderIds.add(s.getOrderId());
                            }
                        });
            }
        }

        // 4) 预解析每张订单的物理桌台键 physKey 与 takeOver 链索引（1.5.0 Carbon P2-1：校验物理桌一致防跨桌换回错合）
        Map<Long, String> physKeyByOrder = new HashMap<>();
        Map<Long, BarTableDO> physTableByOrder = new HashMap<>();
        Map<Long, String> baseNoByOrder = new HashMap<>();
        for (BarOrderDO o : dayOrders.values()) {
            BarTableDO rawTable = tableById.get(o.getTableId());
            BarTableDO physTable;
            String baseNo;
            if (rawTable != null && !Boolean.TRUE.equals(rawTable.getTempReopen())) {
                physTable = rawTable;
                baseNo = rawTable.getNo() != null ? rawTable.getNo().trim() : safeTableNo(o.getTableNo());
            } else {
                String rawNo = rawTable != null && rawTable.getNo() != null ? rawTable.getNo().trim() : safeTableNo(o.getTableNo());
                baseNo = rawNo.replaceFirst("-复\\d+$", "");
                physTable = physByNo.get(baseNo);
            }
            String pk = physTable != null ? ("t:" + physTable.getId()) : ("no:" + baseNo);
            physKeyByOrder.put(o.getId(), pk);
            if (physTable != null) {
                physTableByOrder.put(o.getId(), physTable);
            }
            baseNoByOrder.put(o.getId(), baseNo);
        }
        Map<Long, Long> prevOrderByNext = new HashMap<>();
        for (BarOrderDO o : dayOrders.values()) {
            if (o.getNextOrderId() != null) {
                prevOrderByNext.put(o.getNextOrderId(), o.getId());
            }
        }

        // 5) 聚合到物理桌台
        Map<String, PhysTableAcc> physAccMap = new LinkedHashMap<>();
        Map<Long, String> nameCache = new HashMap<>();

        for (BarOrderDO o : dayOrders.values()) {
            List<BarOrderItemDO> oItems = itemsByOrder.getOrDefault(o.getId(), List.of());
            boolean isPaidOrder = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
            boolean hasPrepayBatch = false;
            for (BarOrderItemDO it : oItems) {
                if (Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId()))) {
                    hasPrepayBatch = true;
                    break;
                }
            }
            Map<Long, Integer> openShares = (!isPaidOrder && hasPrepayBatch)
                    ? BarWaiterPerfService.allocateOpenOrderShares(o, oItems, false)
                    : Map.of();

            long effectiveItemAmt = 0L;
            long prepayPendingItemAmt = 0L;

            for (BarOrderItemDO it : oItems) {
                if (!BarOrderItemDO.countsForMoney(it)) {
                    continue;
                }
                int activeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                if (activeQty <= 0) {
                    continue;
                }
                boolean isPrepay = Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId()));
                if (isPrepay) {
                    if (!openShares.isEmpty()) {
                        prepayPendingItemAmt += Math.max(0L, openShares.getOrDefault(it.getId(), 0));
                    } else {
                        int lineAmt = Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                        prepayPendingItemAmt += lineAmt;
                    }
                } else {
                    int lineAmt = Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                    effectiveItemAmt += lineAmt;
                }
            }

            long netPaid = Math.max(0L, (long) nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
            long creditAmt = Math.max(0L, (long) nz(o.getCreditAmount()));
            long afterSettleRefund = isPaidOrder ? afterSettleRefundByOrder.getOrDefault(o.getId(), 0L) : 0L;
            long orderConsume;
            long orderPending;
            if (isPaidOrder) {
                long settledPayable = o.getPayAmount() != null ? Math.max(0L, o.getPayAmount()) : Math.max(0L, (long) payService.quote(o).getPayable());
                // 签单原位全退作废不写 bar_refund，同步按 netPaid + creditAmt 封顶保证归零
                orderConsume = Math.min(Math.max(0L, settledPayable - afterSettleRefund), netPaid + creditAmt);
                orderPending = 0L;
            } else {
                BarPayService.Quote quote = payService.quote(o);
                orderConsume = Math.max(0L, (long) quote.getPayable());
                orderPending = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())
                        ? Math.max(0L, quote.getRemaining()) : 0L;
            }
            long orderPrepayPending = Math.min(orderPending, prepayPendingItemAmt);
            long orderPostpay = Math.max(0L, orderPending - orderPrepayPending);

            // 结清后全额退款（含纯签单 refundAll 作废 & 1.5.0 Carbon P0-1 纯代金券全退释放作废）：净实收、签单与代金券均归 0，不计入有效消费/开台/翻台
            boolean fullyRefunded = isPaidOrder && netPaid == 0L && creditAmt == 0L
                    && (afterSettleRefund > 0L || nz(o.getPayAmount()) > 0 || pureVoucherReversedOrderIds.contains(o.getId()));

            // 真实有效消费判定：排除全退空单、全额退款已结单、纯开台例送 0 元空台、纯未付先结预占；保留带未付低消补差的单
            boolean hasRealConsume = !fullyRefunded && (
                    effectiveItemAmt > 0L
                            || netPaid > 0L
                            || creditAmt > 0L
                            || (isPaidOrder && orderConsume > 0L)
                            || (!isPaidOrder && orderConsume > 0L && orderPending > 0L && prepayPendingItemAmt < orderConsume)
            );
            if (!hasRealConsume && prepayPendingItemAmt <= 0L) {
                continue;
            }

            BarTableDO physTable = physTableByOrder.get(o.getId());
            String baseNo = baseNoByOrder.getOrDefault(o.getId(), safeTableNo(o.getTableNo()));
            String physKey = physKeyByOrder.getOrDefault(o.getId(), "no:" + baseNo);
            Long areaId = physTable != null && physTable.getAreaId() != null && areaNames.containsKey(physTable.getAreaId())
                    ? physTable.getAreaId() : 0L;
            String areaName = areaId > 0 ? areaNames.get(areaId) : "其他";
            Long physTableId = physTable != null ? physTable.getId() : o.getTableId();

            PhysTableAcc acc = physAccMap.computeIfAbsent(physKey,
                    k -> new PhysTableAcc(physTableId, baseNo, areaId, areaName));
            acc.totalConsumeAmount += orderConsume;
            acc.paidAmount += netPaid;
            acc.pendingPayAmount += orderPending;
            acc.postpayAmount += orderPostpay;
            acc.prepayPendingAmount += orderPrepayPending;
            acc.creditAmount += creditAmt;
            acc.refundedAmount += afterSettleRefund;
            acc.orderCount++;
            acc.guests += nz(o.getGuests());
            acc.orders.add(new OrderWithMeta(o, orderConsume, netPaid, orderPending, orderPostpay, orderPrepayPending, creditAmt,
                    afterSettleRefund, hasRealConsume, oItems, batchPrepayMap));

            if (hasRealConsume) {
                acc.openedWithConsume = true;
                boolean isSubOrder = o.getSubNo() != null && o.getSubNo() > 0;
                if (isSubOrder) {
                    acc.subOrderCount++;
                }
            }
        }

        // 1.5.0 Carbon P2-1：按单桌时间序构建同桌无插客 takeOver 轮次根，严防换桌后又换回原桌跨客错合少算翻台
        Map<String, Map<Long, Long>> waveRootByPhysTable = new HashMap<>();
        for (Map.Entry<String, PhysTableAcc> entry : physAccMap.entrySet()) {
            String pk = entry.getKey();
            PhysTableAcc acc = entry.getValue();
            Map<Long, Long> rootMap = computeTableWaveRoots(acc.orders, pk, physKeyByOrder, prevOrderByNext, dayOrders);
            waveRootByPhysTable.put(pk, rootMap);
            for (OrderWithMeta m : acc.orders) {
                if (m.hasRealConsume) {
                    Long wr = rootMap.getOrDefault(m.order.getId(), m.order.getId());
                    acc.mainSittingRoots.add(wr);
                }
            }
        }

        // 6) 汇总全店及各区域（含未分配区域的「其他」areaId=0）的 9 项指标
        StatusMetricsAcc storeMetrics = new StatusMetricsAcc(storeTotalTables);
        Map<Long, StatusMetricsAcc> areaMetricsMap = new LinkedHashMap<>();
        for (BarAreaDO a : allAreas) {
            areaMetricsMap.put(a.getId(), new StatusMetricsAcc(enabledTableCountByArea.getOrDefault(a.getId(), 0)));
        }
        boolean hasUnassignedArea = enabledTableCountByArea.getOrDefault(0L, 0) > 0
                || physAccMap.values().stream().anyMatch(acc -> Long.valueOf(0L).equals(acc.areaId));
        if (hasUnassignedArea) {
            areaMetricsMap.put(0L, new StatusMetricsAcc(enabledTableCountByArea.getOrDefault(0L, 0)));
        }

        for (PhysTableAcc acc : physAccMap.values()) {
            int turns = Math.max(0, acc.mainSittingRoots.size() - 1);
            acc.mainSittingCount = acc.mainSittingRoots.size();
            acc.turnoverCount = turns;
            storeMetrics.absorb(acc);
            StatusMetricsAcc am = areaMetricsMap.get(acc.areaId);
            if (am != null) {
                am.absorb(acc);
            }
        }

        // 7) 构造区域汇总与桌台排行列表
        List<TableStatusAreaRow> areaRows = new ArrayList<>();
        for (BarAreaDO a : allAreas) {
            StatusMetricsAcc am = areaMetricsMap.get(a.getId());
            TableStatusAreaRow ar = new TableStatusAreaRow();
            ar.setId(a.getId());
            ar.setName(a.getName());
            ar.setSummary(am.toSummary());
            areaRows.add(ar);
        }
        if (hasUnassignedArea) {
            TableStatusAreaRow otherRow = new TableStatusAreaRow();
            otherRow.setId(0L);
            otherRow.setName("其他");
            otherRow.setSummary(areaMetricsMap.get(0L).toSummary());
            areaRows.add(otherRow);
        }

        boolean hasAreaFilter = filterAreaId != null;
        TableStatusSummary topSummary;
        if (!hasAreaFilter) {
            topSummary = storeMetrics.toSummary();
        } else if (areaMetricsMap.containsKey(filterAreaId)) {
            topSummary = areaMetricsMap.get(filterAreaId).toSummary();
        } else {
            topSummary = new TableStatusSummary();
        }

        // 1.5.0 Carbon P0-2：金额脱敏时改按开台轮次+桌号排序，彻底消除金额排序侧信道
        Comparator<PhysTableAcc> tableSort = maskAmount
                ? Comparator.comparingInt((PhysTableAcc a) -> a.mainSittingCount).reversed()
                .thenComparing(a -> a.tableNo)
                : Comparator.comparingLong((PhysTableAcc a) -> a.totalConsumeAmount).reversed()
                .thenComparing(Comparator.comparingInt((PhysTableAcc a) -> a.mainSittingCount).reversed())
                .thenComparing(a -> a.tableNo);
        List<TableStatusRow> tableRows = (hasAreaFilter && !areaMetricsMap.containsKey(filterAreaId))
                ? List.of()
                : physAccMap.entrySet().stream()
                .filter(e -> !hasAreaFilter || Objects.equals(e.getValue().areaId, filterAreaId))
                .sorted((a, b) -> tableSort.compare(a.getValue(), b.getValue()))
                .map(e -> toTableStatusRow(e.getValue(), e.getKey(), waveRootByPhysTable.getOrDefault(e.getKey(), Map.of()),
                        physKeyByOrder, isTodayQuery, dayOrders, prevOrderByNext,
                        methodNamesByOrder, paidBreakdownByOrder, paymentsByOrder, memberSplitByPayId,
                        vouchersByOrder, batchesByOrder, nameCache))
                .toList();

        vo.setSummary(topSummary);
        vo.setAreas(areaRows);
        vo.setTables(tableRows);
        if (maskAmount) {
            applyTableStatusAmountMask(vo);
        }
        return vo;
    }

    // =========================================================================
    // 4. #7 服务员业绩表（GET /bar/report/waiter-perf & /bar/report/waiter-perf/detail）
    // =========================================================================

    public WaiterPerfReportVO waiterPerfReport(String fromDateStr, String toDateStr) {
        requireReportAccess("点单业绩报表", "rpt_staff");
        LocalDate today = bizDayService.today();
        DateRange range = resolveRange(fromDateStr, toDateStr, today);

        BarPermService.Perms curPerms = permService.current();
        Set<Long> allowedUsers = deptService.allowedDeptUserIds(curPerms);
        boolean perfModuleOn = moduleService.isOn(BarModules.PERF);
        boolean showComm = curPerms != null && curPerms.isCanSeeBooks() && perfModuleOn;

        BarWaiterPerfService.Summary raw = waiterPerfService.summarize(range);
        DeptMetaIndex deptIdx = buildDeptMetaIndex();

        WaiterPerfReportVO vo = new WaiterPerfReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setDeptRestricted(allowedUsers != null);
        vo.setPerfModuleOn(perfModuleOn);
        vo.setShowCommission(showComm);
        vo.setTiers(showComm && raw.getTiers() != null ? raw.getTiers() : List.of());

        List<WaiterPerfRow> rows = new ArrayList<>();
        WaiterPerfRow total = new WaiterPerfRow();
        if (!showComm) {
            total.setMatchedTierRateBp(null);
            total.setTierCommission(null);
            total.setFixedCommission(null);
            total.setTotalCommission(null);
        }

        Map<Long, TeamAcc> teamAccMap = new LinkedHashMap<>();
        for (BarWaiterPerfService.Row r : raw.getList()) {
            if (r.getStaffId() == null) {
                continue;
            }
            if (allowedUsers != null && !allowedUsers.contains(r.getStaffId())) {
                continue;
            }
            DeptMeta dm = deptIdx.deptOf(r.getStaffId());
            WaiterPerfRow row = toWaiterPerfRow(r, dm, deptIdx.staffNoOf(r.getStaffId()), showComm);
            rows.add(row);

            total.setOrderCount(total.getOrderCount() + row.getOrderCount());
            total.setItemCount(total.getItemCount() + row.getItemCount());
            total.setAmount(total.getAmount() + row.getAmount());
            total.setCommissionableAmount(total.getCommissionableAmount() + row.getCommissionableAmount());
            total.setNonCommissionableAmount(total.getNonCommissionableAmount() + row.getNonCommissionableAmount());
            if (showComm) {
                total.setTierCommission((total.getTierCommission() == null ? 0L : total.getTierCommission())
                        + (row.getTierCommission() == null ? 0L : row.getTierCommission()));
                total.setFixedCommission((total.getFixedCommission() == null ? 0L : total.getFixedCommission())
                        + (row.getFixedCommission() == null ? 0L : row.getFixedCommission()));
                total.setTotalCommission((total.getTotalCommission() == null ? 0L : total.getTotalCommission())
                        + (row.getTotalCommission() == null ? 0L : row.getTotalCommission()));
            }

            TeamAcc ta = teamAccMap.computeIfAbsent(dm.id, k -> new TeamAcc(dm));
            ta.activeCount++;
            ta.orderCount += row.getOrderCount();
            ta.itemCount += row.getItemCount();
            ta.amount += row.getAmount();
            ta.commissionableAmount += row.getCommissionableAmount();
            ta.nonCommissionableAmount += row.getNonCommissionableAmount();
            if (showComm) {
                ta.tierCommission += row.getTierCommission() == null ? 0L : row.getTierCommission();
                ta.fixedCommission += row.getFixedCommission() == null ? 0L : row.getFixedCommission();
                ta.totalCommission += row.getTotalCommission() == null ? 0L : row.getTotalCommission();
            }
            ta.members.add(row);
        }

        List<WaiterZeroRow> zeroRows = new ArrayList<>();
        for (BarWaiterPerfService.ZeroStaff zs : raw.getZeroList()) {
            if (zs.getStaffId() == null) {
                continue;
            }
            if (allowedUsers != null && !allowedUsers.contains(zs.getStaffId())) {
                continue;
            }
            DeptMeta dm = deptIdx.deptOf(zs.getStaffId());
            WaiterZeroRow zr = new WaiterZeroRow();
            zr.setStaffId(zs.getStaffId());
            zr.setStaffName(zs.getStaffName());
            zr.setStaffNo(deptIdx.staffNoOf(zs.getStaffId()));
            zr.setDeptId(dm.id);
            zr.setDeptName(dm.name);
            zr.setDeptPath(dm.fullPath);
            zeroRows.add(zr);

            TeamAcc ta = teamAccMap.computeIfAbsent(dm.id, k -> new TeamAcc(dm));
            ta.zeroCount++;
            ta.zeroMembers.add(zr);
        }
        zeroRows.sort(Comparator.comparingInt((WaiterZeroRow z) -> deptIdx.sortOf(z.getDeptId()))
                .thenComparing(z -> z.getStaffNo() == null ? "" : z.getStaffNo())
                .thenComparingLong(WaiterZeroRow::getStaffId));

        List<WaiterTeamRow> teams = teamAccMap.values().stream()
                .sorted(Comparator.comparingLong((TeamAcc a) -> a.commissionableAmount).reversed()
                        .thenComparing(Comparator.comparingLong((TeamAcc a) -> a.amount).reversed())
                        .thenComparingInt(a -> a.meta.sort)
                        .thenComparingLong(a -> a.meta.id))
                .map(ta -> {
                    WaiterTeamRow tr = new WaiterTeamRow();
                    tr.setDeptId(ta.meta.id);
                    tr.setDeptName(ta.meta.name);
                    tr.setFullPath(ta.meta.fullPath);
                    tr.setParentId(ta.meta.parentId);
                    tr.setDepth(ta.meta.depth);
                    tr.setActiveCount(ta.activeCount);
                    tr.setZeroCount(ta.zeroCount);
                    tr.setMemberCount(ta.activeCount + ta.zeroCount);
                    tr.setOrderCount(ta.orderCount);
                    tr.setItemCount(ta.itemCount);
                    tr.setAmount(ta.amount);
                    tr.setCommissionableAmount(ta.commissionableAmount);
                    tr.setNonCommissionableAmount(ta.nonCommissionableAmount);
                    if (showComm) {
                        tr.setTierCommission(ta.tierCommission);
                        tr.setFixedCommission(ta.fixedCommission);
                        tr.setTotalCommission(ta.totalCommission);
                    } else {
                        tr.setTierCommission(null);
                        tr.setFixedCommission(null);
                        tr.setTotalCommission(null);
                    }
                    ta.members.sort(Comparator.comparingLong(WaiterPerfRow::getCommissionableAmount).reversed()
                            .thenComparing(Comparator.comparingLong(WaiterPerfRow::getAmount).reversed())
                            .thenComparingLong(WaiterPerfRow::getStaffId));
                    tr.setMembers(ta.members);
                    ta.zeroMembers.sort(Comparator.comparing((WaiterZeroRow z) -> z.getStaffNo() == null ? "" : z.getStaffNo())
                            .thenComparingLong(WaiterZeroRow::getStaffId));
                    tr.setZeroMembers(ta.zeroMembers);
                    return tr;
                }).toList();

        vo.setTotal(total);
        vo.setList(rows);
        vo.setTeams(teams);
        vo.setZeroList(zeroRows);
        return vo;
    }

    public WaiterPerfDetailVO waiterPerfDetail(Long staffId, String fromDateStr, String toDateStr) {
        requireReportAccess("点单业绩报表", "rpt_staff");
        if (staffId == null || staffId <= 0) {
            throw invalidParamException("请选择要查看的服务员");
        }
        LocalDate today = bizDayService.today();
        DateRange range = resolveRange(fromDateStr, toDateStr, today);

        BarPermService.Perms curPerms = permService.current();
        Set<Long> allowedUsers = deptService.allowedDeptUserIds(curPerms);
        if (allowedUsers != null && !allowedUsers.contains(staffId)) {
            throw exception(PERM_DENIED, "查看该点单业绩明细");
        }

        boolean perfModuleOn = moduleService.isOn(BarModules.PERF);
        boolean showComm = curPerms != null && curPerms.isCanSeeBooks() && perfModuleOn;

        BarWaiterPerfService.DetailResult res = waiterPerfService.detail(range, staffId);
        // 防跨店/非法 staffId 探测：目标员工须属于本店账号或在当期存在本店业绩记录
        boolean existsInShop = !res.items().isEmpty();
        if (!existsInShop) {
            for (AdminUserDO u : staffService.getUserList()) {
                if (staffId.equals(u.getId())) {
                    existsInShop = true;
                    break;
                }
            }
        }
        if (!existsInShop) {
            throw invalidParamException("未找到该员工");
        }

        DeptMetaIndex deptIdx = buildDeptMetaIndex();
        DeptMeta dm = deptIdx.deptOf(staffId);
        WaiterPerfRow summaryRow = toWaiterPerfRow(res.staffRow(), dm, deptIdx.staffNoOf(staffId), showComm);

        Map<String, DetailTableAcc> tableMap = new LinkedHashMap<>();
        for (BarWaiterPerfService.DetailItem di : res.items()) {
            String tno = safeTableNo(di.getTableNo());
            DetailTableAcc ta = tableMap.computeIfAbsent(tno, DetailTableAcc::new);
            if (di.getOrderId() != null) {
                ta.orderIds.add(di.getOrderId());
            }
            ta.itemCount += di.getSoldQty();
            ta.amount += di.getNetAmount();
            ta.commissionableAmount += di.getCommissionableAmount();
            ta.nonCommissionableAmount += di.getNonCommissionableAmount();
            if (showComm) {
                ta.fixedCommission += di.getFixedCommission();
            }

            WaiterDetailItemRow itemRow = new WaiterDetailItemRow();
            itemRow.setOrderId(di.getOrderId());
            itemRow.setOrderNo(di.getOrderNo());
            itemRow.setSubNo(di.getSubNo());
            itemRow.setSettled(di.isSettled());
            itemRow.setBizDate(di.getBizDate());
            itemRow.setOrderedAt(di.getOrderedAt());
            itemRow.setItemId(di.getItemId());
            itemRow.setProductId(di.getProductId());
            itemRow.setProductName(di.getProductName());
            itemRow.setCombo(di.isCombo());
            itemRow.setSoldQty(di.getSoldQty());
            itemRow.setNetAmount(di.getNetAmount());
            itemRow.setCommissionableAmount(di.getCommissionableAmount());
            itemRow.setNonCommissionableAmount(di.getNonCommissionableAmount());
            itemRow.setCommissionable(di.getCommissionableAmount() > 0);
            itemRow.setItemCommissionable(di.isItemCommissionable());
            itemRow.setK1Deducted(di.isK1Deducted());
            if (di.isPreRuleOrder()) {
                itemRow.setCommTag("规则前旧单");
            } else if (!di.isItemCommissionable()) {
                itemRow.setCommTag("不计提");
            } else if (di.getCommissionableAmount() <= 0) {
                itemRow.setCommTag("支付扣减不计提");
            } else if (di.isK1Deducted()) {
                itemRow.setCommTag("部分计提");
            } else {
                itemRow.setCommTag("计提");
            }
            if (showComm) {
                itemRow.setUnitFixedCommission(di.getUnitFixedCommission());
                itemRow.setFixedCommission(di.getFixedCommission());
            } else {
                itemRow.setUnitFixedCommission(null);
                itemRow.setFixedCommission(null);
            }
            ta.items.add(itemRow);
        }

        List<WaiterDetailTableRow> tableRows = tableMap.values().stream()
                .sorted(Comparator.comparingLong((DetailTableAcc a) -> a.amount).reversed()
                        .thenComparing(a -> a.tableNo))
                .map(ta -> {
                    WaiterDetailTableRow tr = new WaiterDetailTableRow();
                    tr.setTableNo(ta.tableNo);
                    tr.setOrderCount(ta.orderIds.size());
                    tr.setItemCount(ta.itemCount);
                    tr.setAmount(ta.amount);
                    tr.setCommissionableAmount(ta.commissionableAmount);
                    tr.setNonCommissionableAmount(ta.nonCommissionableAmount);
                    tr.setFixedCommission(showComm ? ta.fixedCommission : null);
                    ta.items.sort(Comparator.comparing((WaiterDetailItemRow x) -> x.getOrderedAt() == null ? LocalDateTime.MIN : x.getOrderedAt()).reversed()
                            .thenComparing(x -> x.getOrderId() == null ? 0L : x.getOrderId(), Comparator.reverseOrder())
                            .thenComparing(x -> x.getItemId() == null ? 0L : x.getItemId()));
                    tr.setItems(ta.items);
                    return tr;
                }).toList();

        WaiterPerfDetailVO vo = new WaiterPerfDetailVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setPerfModuleOn(perfModuleOn);
        vo.setShowCommission(showComm);
        vo.setStaff(summaryRow);
        vo.setTables(tableRows);
        return vo;
    }

    // =========================================================================
    // 5. #8 赠送报表（GET /bar/report/gifts）
    // =========================================================================

    public GiftReportVO giftReport(String fromDateStr, String toDateStr) {
        requireReportAccess("赠送报表", "rpt_gift");
        LocalDate today = bizDayService.today();
        DateRange range = resolveRange(fromDateStr, toDateStr, today);

        BarPermService.Perms curPerms = permService.current();
        Set<Long> allowedUsers = deptService.allowedDeptUserIds(curPerms);

        GiftReportVO vo = new GiftReportVO();
        vo.setToday(today.toString());
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        vo.setBizPeriodLabel(BarStatsService.periodLabel(range));
        vo.setDeptRestricted(allowedUsers != null);

        // 1) 查询区间内全部赠送记录，严格走 BarAdjustService.isManualGift（#8b 排除系统商品券与预设优惠）
        List<BarOrderAdjustDO> rawGifts = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_GIFT)
                .ge(BarOrderAdjustDO::getBizDate, range.from())
                .le(BarOrderAdjustDO::getBizDate, range.to())
                .orderByDesc(BarOrderAdjustDO::getOperatedAt)
                .orderByDesc(BarOrderAdjustDO::getId));

        List<BarOrderAdjustDO> manualGifts = new ArrayList<>();
        for (BarOrderAdjustDO a : rawGifts) {
            if (!BarAdjustService.isManualGift(a)) {
                continue;
            }
            Long sid = a.getOperatedBy() != null ? a.getOperatedBy() : 0L;
            if (allowedUsers != null && !allowedUsers.contains(sid)) {
                continue;
            }
            manualGifts.add(a);
        }

        if (manualGifts.isEmpty()) {
            return vo;
        }

        // 2) 扣除送了又退的 fromGift 退品记录（跨日退赠同样精准冲减，确保仅留净赠送）
        Set<Long> giftIds = manualGifts.stream().map(BarOrderAdjustDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Integer> voidedQtyByRef = new HashMap<>();
        Map<Long, Integer> voidedAmtByRef = new HashMap<>();
        for (List<Long> chunk : chunks(giftIds)) {
            adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                            .eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_VOID)
                            .eq(BarOrderAdjustDO::getFromGift, true)
                            .in(BarOrderAdjustDO::getRefId, chunk))
                    .forEach(v -> {
                        if (v.getRefId() != null) {
                            voidedQtyByRef.merge(v.getRefId(), nz(v.getQuantity()), Integer::sum);
                            voidedAmtByRef.merge(v.getRefId(), nz(v.getAmount()), Integer::sum);
                        }
                    });
        }

        List<NetGiftRecord> netGifts = new ArrayList<>();
        Set<Long> orderIds = new LinkedHashSet<>();
        for (BarOrderAdjustDO a : manualGifts) {
            int netQty = nz(a.getQuantity()) - voidedQtyByRef.getOrDefault(a.getId(), 0);
            int netAmt = nz(a.getAmount()) - voidedAmtByRef.getOrDefault(a.getId(), 0);
            if (netQty <= 0 || netAmt <= 0) {
                continue;
            }
            netGifts.add(new NetGiftRecord(a, netQty, netAmt));
            if (a.getOrderId() != null) {
                orderIds.add(a.getOrderId());
            }
        }
        if (netGifts.isEmpty()) {
            return vo;
        }

        // 3) 批量加载关联订单：先沿 STATUS_MERGED.mergedInto 追踪到最终存活主单（P0-2），再双向展开同坐次 takeOver(nextOrderId) 链（P1-1）
        Map<Long, BarOrderDO> orderMap = new HashMap<>();
        loadOrdersInto(orderIds, orderMap);

        // 3a) 迭代拉取 mergedInto 链路上的目标单（最多 20 层防环）
        for (int depth = 0; depth < 20; depth++) {
            Set<Long> missingTargets = new LinkedHashSet<>();
            for (BarOrderDO o : orderMap.values()) {
                if (Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())
                        && o.getMergedInto() != null && !orderMap.containsKey(o.getMergedInto())) {
                    missingTargets.add(o.getMergedInto());
                }
            }
            if (missingTargets.isEmpty()) {
                break;
            }
            loadOrdersInto(missingTargets, orderMap);
        }

        // 建立 rawOrderId -> 最终存活主单 ID 映射
        Map<Long, Long> effectiveOrderIdMap = new HashMap<>();
        Set<Long> survivingOrderIds = new LinkedHashSet<>();
        for (Long rawId : orderIds) {
            Long cur = rawId;
            Set<Long> visited = new HashSet<>();
            while (cur != null && visited.add(cur)) {
                BarOrderDO o = orderMap.get(cur);
                if (o == null || !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus()) || o.getMergedInto() == null) {
                    break;
                }
                cur = o.getMergedInto();
            }
            if (cur != null) {
                effectiveOrderIdMap.put(rawId, cur);
                survivingOrderIds.add(cur);
            }
        }

        // 3b) 双向展开同坐次 takeOver (nextOrderId) 链（覆盖「先付主单留桌 -> 续单再赠酒」及「首单赠酒 -> 同桌续单消费」）
        Map<Long, Long> prevByNext = new HashMap<>();
        Set<Long> backwardFrontier = new LinkedHashSet<>(survivingOrderIds);
        for (int depth = 0; depth < 20 && !backwardFrontier.isEmpty(); depth++) {
            Set<Long> nextBack = new LinkedHashSet<>();
            for (List<Long> chunk : chunks(backwardFrontier)) {
                orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                                .in(BarOrderDO::getNextOrderId, chunk))
                        .forEach(prev -> {
                            if (prev != null && prev.getId() != null && prev.getNextOrderId() != null) {
                                prevByNext.putIfAbsent(prev.getNextOrderId(), prev.getId());
                                if (orderMap.putIfAbsent(prev.getId(), prev) == null) {
                                    nextBack.add(prev.getId());
                                }
                            }
                        });
            }
            backwardFrontier = nextBack;
        }
        Set<Long> forwardFrontier = new LinkedHashSet<>(orderMap.keySet());
        for (int depth = 0; depth < 20 && !forwardFrontier.isEmpty(); depth++) {
            Set<Long> missingNext = new LinkedHashSet<>();
            for (Long oid : forwardFrontier) {
                BarOrderDO o = orderMap.get(oid);
                if (o != null && o.getNextOrderId() != null) {
                    prevByNext.putIfAbsent(o.getNextOrderId(), o.getId());
                    if (!orderMap.containsKey(o.getNextOrderId())) {
                        missingNext.add(o.getNextOrderId());
                    }
                }
            }
            if (missingNext.isEmpty()) {
                break;
            }
            loadOrdersInto(missingNext, orderMap);
            forwardFrontier = missingNext;
        }

        // 为每个 survivingOrderId 计算其所属整条有效 takeOver 链订单集合（排除 STATUS_CANCELED / STATUS_MERGED）
        Map<Long, List<Long>> chainOrdersBySurviving = new HashMap<>();
        Set<Long> allActiveOrderIds = new LinkedHashSet<>();
        for (Long sid : survivingOrderIds) {
            // 先找链头
            Long head = sid;
            Set<Long> seenBack = new HashSet<>();
            while (head != null && seenBack.add(head)) {
                Long prev = prevByNext.get(head);
                if (prev == null || !orderMap.containsKey(prev)) {
                    break;
                }
                head = prev;
            }
            // 再沿 nextOrderId 向后收集整条链上的有效订单
            List<Long> chain = new ArrayList<>();
            Long cur = head;
            Set<Long> seenFwd = new HashSet<>();
            while (cur != null && seenFwd.add(cur)) {
                BarOrderDO o = orderMap.get(cur);
                if (o == null) {
                    break;
                }
                if (!Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                        && !Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                    chain.add(o.getId());
                    allActiveOrderIds.add(o.getId());
                }
                cur = o.getNextOrderId();
            }
            chainOrdersBySurviving.put(sid, chain);
        }

        Map<Long, Boolean> batchPrepayMap = new HashMap<>();
        Map<Long, Boolean> batchCanceledMap = new HashMap<>();
        Map<Long, List<BarOrderBatchDO>> batchesByOrder = new HashMap<>();
        for (List<Long> chunk : chunks(allActiveOrderIds)) {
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
        for (List<Long> chunk : chunks(allActiveOrderIds)) {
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
        Map<Long, Map<String, PaidBreakdownAcc>> paidBreakdownByOrder = new HashMap<>();
        for (List<Long> chunk : chunks(allActiveOrderIds)) {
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
                        accumulatePaidBreakdown(paidBreakdownByOrder.computeIfAbsent(p.getOrderId(), k -> new LinkedHashMap<>()), p);
                    });
        }

        Map<Long, Long> afterSettleRefundByOrder = new HashMap<>();
        Set<Long> paidOrderIds = allActiveOrderIds.stream()
                .map(orderMap::get)
                .filter(o -> o != null && Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus()))
                .map(BarOrderDO::getId).collect(Collectors.toSet());
        for (List<Long> chunk : chunks(paidOrderIds)) {
            refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                            .in(BarRefundDO::getOrderId, chunk)
                            .eq(BarRefundDO::getAfterSettle, true))
                    .forEach(r -> {
                        if (r.getOrderId() != null) {
                            afterSettleRefundByOrder.merge(r.getOrderId(), (long) Math.max(0, nz(r.getAmount())), Long::sum);
                        }
                    });
        }

        Map<Long, String> nameCache = new HashMap<>();
        Map<Long, OrderWithMeta> orderMetaMap = new HashMap<>();
        for (Long oid : allActiveOrderIds) {
            BarOrderDO o = orderMap.get(oid);
            if (o == null) {
                continue;
            }
            List<BarOrderItemDO> oItems = itemsByOrder.getOrDefault(o.getId(), List.of());
            if (Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                    || Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus())) {
                orderMetaMap.put(o.getId(), new OrderWithMeta(o, 0L, 0L, 0L, 0L, 0L, 0L, 0L, false, oItems, batchPrepayMap));
                continue;
            }
            boolean isPaid = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
            long netPaid = Math.max(0L, (long) nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
            long creditAmt = Math.max(0L, (long) nz(o.getCreditAmount()));
            long afterRefund = isPaid ? afterSettleRefundByOrder.getOrDefault(o.getId(), 0L) : 0L;
            long orderConsume;
            long orderPending;
            long orderPrepayPending = 0L;
            long orderPostpay;
            if (isPaid) {
                // 直接读取结清快照 payAmount 避免逐单 quote(o) N+1；并用 netPaid + creditAmt 封顶处理纯签单原位全退作废（不写 bar_refund）
                long settledPayable = o.getPayAmount() != null
                        ? Math.max(0L, o.getPayAmount())
                        : Math.max(0L, (long) payService.quote(o).getPayable());
                orderConsume = Math.min(Math.max(0L, settledPayable - afterRefund), netPaid + creditAmt);
                orderPending = 0L;
                orderPostpay = 0L;
            } else {
                BarPayService.Quote quote = payService.quote(o);
                long totalPayable = Math.max(0L, (long) quote.getPayable());
                orderPending = Math.max(0L, quote.getRemaining());
                boolean hasPrepay = oItems.stream().anyMatch(it -> Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId())));
                if (!hasPrepay) {
                    orderConsume = totalPayable;
                    orderPostpay = orderPending;
                } else {
                    // 仅剥离未出票 prepayPending 批次的净份额，完整保留在桌真实低消补差 minDiff，不把 minDiff 误塞进 prepayPendingAmount
                    Map<Long, Integer> allShares = BarWaiterPerfService.allocateOpenOrderShares(o, oItems, false);
                    long prepayBatchAmt = 0L;
                    for (BarOrderItemDO it : oItems) {
                        if (Boolean.TRUE.equals(batchPrepayMap.get(it.getBatchId()))) {
                            prepayBatchAmt += Math.max(0L, allShares.getOrDefault(it.getId(), 0));
                        }
                    }
                    orderPrepayPending = Math.min(orderPending, prepayBatchAmt);
                    orderPostpay = Math.max(0L, orderPending - orderPrepayPending);
                    orderConsume = Math.max(0L, totalPayable - prepayBatchAmt);
                }
            }
            orderMetaMap.put(o.getId(), new OrderWithMeta(o, orderConsume, netPaid, orderPending, orderPostpay,
                    orderPrepayPending, creditAmt, afterRefund, orderConsume > 0L, oItems, batchPrepayMap));
        }

        // 4) 批量加载员工月度赠送限额与部门信息（0 次 N+1）
        DeptMetaIndex deptIdx = buildDeptMetaIndex();
        Map<Long, BarPositionDO> posById = positionMapper.selectList().stream()
                .collect(Collectors.toMap(BarPositionDO::getId, p -> p, (a, b) -> a));
        Map<Long, Boolean> ownerCache = new HashMap<>();

        // 5) 聚合：人员 -> 桌台号卡片 -> 赠送明细 & 关联消费订单
        Map<Long, GiftStaffAcc> staffAccMap = new LinkedHashMap<>();
        long totalGiftAmount = 0L;
        int totalGiftQty = 0;
        Set<String> distinctTables = new HashSet<>();

        for (NetGiftRecord rec : netGifts) {
            BarOrderAdjustDO a = rec.adjust;
            Long sid = a.getOperatedBy() != null ? a.getOperatedBy() : 0L;
            String sName = sid == 0L ? "系统" : userName(sid, nameCache);
            GiftStaffAcc sa = staffAccMap.computeIfAbsent(sid, k -> {
                DeptMeta dm = deptIdx.deptOf(k);
                boolean isOwner = k > 0L && ownerCache.computeIfAbsent(k, permService::isOwner);
                Integer monthlyCap = resolveMonthlyGiftCap(k, isOwner, deptIdx.staffOf(k), posById);
                return new GiftStaffAcc(k, sName, isOwner, deptIdx.staffNoOf(k), dm.id, dm.name, monthlyCap);
            });

            Long effOid = a.getOrderId() == null ? null : effectiveOrderIdMap.getOrDefault(a.getOrderId(), a.getOrderId());
            BarOrderDO effOrder = effOid == null ? null : orderMap.get(effOid);
            String tno = effOrder != null ? safeTableNo(effOrder.getTableNo()) : "散客";
            distinctTables.add(tno);

            GiftTableAcc ta = sa.tables.computeIfAbsent(tno, GiftTableAcc::new);
            ta.giftQty += rec.netQty;
            ta.giftAmount += rec.netAmt;
            if (effOid != null) {
                List<Long> chain = chainOrdersBySurviving.get(effOid);
                if (chain != null && !chain.isEmpty()) {
                    ta.orderIds.addAll(chain);
                } else if (orderMetaMap.containsKey(effOid)) {
                    ta.orderIds.add(effOid);
                }
            }

            GiftDetailItemRow item = new GiftDetailItemRow();
            item.setAdjustId(a.getId());
            item.setOrderId(effOid != null ? effOid : a.getOrderId());
            Long displayOid = effOid != null ? effOid : a.getOrderId();
            item.setOrderNo(displayOid == null ? "" : String.format("%05d", displayOid % 100000));
            item.setProductName(a.getProductName() == null ? "" : a.getProductName());
            item.setQuantity(rec.netQty);
            item.setAmount(rec.netAmt);
            item.setReason(a.getReason() == null ? "" : a.getReason());
            item.setOverGiftApproved("超额赠审批".equals(a.getPromoName()));
            item.setOperatedAt(a.getOperatedAt());
            ta.giftItems.add(item);

            sa.totalGiftQty += rec.netQty;
            sa.totalGiftAmount += rec.netAmt;
            totalGiftQty += rec.netQty;
            totalGiftAmount += rec.netAmt;
        }

        List<GiftStaffRow> staffRows = staffAccMap.values().stream()
                .sorted(Comparator.comparingLong((GiftStaffAcc a) -> a.totalGiftAmount).reversed()
                        .thenComparing(Comparator.comparingInt((GiftStaffAcc a) -> a.totalGiftQty).reversed())
                        .thenComparingLong(a -> a.staffId))
                .map(sa -> {
                    GiftStaffRow sr = new GiftStaffRow();
                    sr.setStaffId(sa.staffId);
                    sr.setStaffName(sa.staffName);
                    sr.setOwner(sa.owner);
                    sr.setStaffNo(sa.staffNo);
                    sr.setDeptId(sa.deptId);
                    sr.setDeptName(sa.deptName);
                    sr.setMonthlyGiftCap(sa.monthlyGiftCap);
                    sr.setTotalGiftQty(sa.totalGiftQty);
                    sr.setTotalGiftAmount(sa.totalGiftAmount);
                    sr.setTableCount(sa.tables.size());

                    List<GiftTableCardRow> cards = sa.tables.values().stream()
                            .map(ta -> {
                                long tableConsume = 0L;
                                List<TableStatusOrderRow> orderRows = new ArrayList<>();
                                for (Long oid : ta.orderIds) {
                                    OrderWithMeta meta = orderMetaMap.get(oid);
                                    if (meta == null) {
                                        continue;
                                    }
                                    tableConsume += meta.consumeAmount;
                                    orderRows.add(toTableStatusOrderRow(meta, methodNamesByOrder.get(oid),
                                            paidBreakdownByOrder.get(oid), batchesByOrder.get(oid), nameCache));
                                }
                                orderRows.sort(Comparator.comparing((TableStatusOrderRow r) -> r.getOpenedAt() == null ? LocalDateTime.MIN : r.getOpenedAt())
                                        .thenComparing(TableStatusOrderRow::getOrderId).reversed());
                                if (orderRows.size() > TABLE_ORDERS_MAX) {
                                    orderRows = orderRows.subList(0, TABLE_ORDERS_MAX);
                                }

                                GiftTableCardRow card = new GiftTableCardRow();
                                card.setTableNo(ta.tableNo);
                                card.setGiftQty(ta.giftQty);
                                card.setGiftAmount(ta.giftAmount);
                                card.setOrderCount(ta.orderIds.size());
                                card.setTableConsumeAmount(tableConsume);
                                if (tableConsume <= 0L) {
                                    card.setFullGift(true);
                                    card.setGiftRatioBp(null);
                                    card.setGiftRatioText("全赠送");
                                } else {
                                    int bp = ratioBp(ta.giftAmount, tableConsume);
                                    card.setFullGift(false);
                                    card.setGiftRatioBp(bp);
                                    card.setGiftRatioText(formatRateText(bp));
                                }
                                card.setGiftItems(ta.giftItems);
                                card.setOrders(orderRows);
                                return card;
                            })
                            .sorted(Comparator.comparingLong(GiftTableCardRow::getGiftAmount).reversed()
                                    .thenComparing(Comparator.comparingInt(GiftTableCardRow::getGiftQty).reversed())
                                    .thenComparing(GiftTableCardRow::getTableNo))
                            .toList();
                    sr.setTables(cards);
                    return sr;
                }).toList();

        vo.setTotalGiftAmount(totalGiftAmount);
        vo.setTotalGiftQty(totalGiftQty);
        vo.setStaffCount(staffRows.size());
        vo.setTableCount(distinctTables.size());
        vo.setList(staffRows);
        return vo;
    }

    void loadOrdersInto(Collection<Long> ids, Map<Long, BarOrderDO> target) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (List<Long> chunk : chunks(ids)) {
            orderMapper.selectBatchIds(chunk).forEach(o -> {
                if (o != null && o.getId() != null) {
                    target.putIfAbsent(o.getId(), o);
                }
            });
        }
    }

    private static Integer resolveMonthlyGiftCap(Long staffId, boolean isOwner, BarStaffDO staff, Map<Long, BarPositionDO> posById) {
        if (staffId == null || staffId <= 0L || isOwner || staff == null) {
            return null;
        }
        if (Integer.valueOf(1).equals(staff.getCustomGiftCap())) {
            return staff.getMonthlyGiftCap();
        }
        BarPositionDO pos = staff.getPositionId() == null ? null : posById.get(staff.getPositionId());
        return pos == null ? null : pos.getMonthlyGiftCap();
    }

    private WaiterPerfRow toWaiterPerfRow(BarWaiterPerfService.Row r, DeptMeta dm, String staffNo, boolean showComm) {
        WaiterPerfRow row = new WaiterPerfRow();
        row.setStaffId(r.getStaffId());
        row.setStaffName(r.getStaffName());
        row.setOwner(Boolean.TRUE.equals(r.getOwner()));
        row.setStaffNo(staffNo);
        row.setDeptId(dm.id);
        row.setDeptName(dm.name);
        row.setDeptPath(dm.fullPath);
        row.setOrderCount(r.getOrderCount());
        row.setItemCount(r.getItemCount());
        row.setAmount(r.getAmount());
        row.setCommissionableAmount(r.getCommissionableAmount());
        row.setNonCommissionableAmount(r.getNonCommissionableAmount());
        if (showComm) {
            row.setMatchedTierRateBp(r.getMatchedTierRateBp() == null ? 0 : r.getMatchedTierRateBp());
            row.setTierCommission(r.getTierCommission() == null ? 0L : r.getTierCommission());
            row.setFixedCommission(r.getFixedCommission() == null ? 0L : r.getFixedCommission());
            row.setTotalCommission(r.getTotalCommission() == null ? 0L : r.getTotalCommission());
        } else {
            row.setMatchedTierRateBp(null);
            row.setTierCommission(null);
            row.setFixedCommission(null);
            row.setTotalCommission(null);
        }
        return row;
    }

    DeptMetaIndex buildDeptMetaIndex() {
        List<BarDeptDO> depts = deptService.listAllReadOnly();
        Map<Long, BarDeptDO> byId = new LinkedHashMap<>();
        for (BarDeptDO d : depts) {
            if (d != null && d.getId() != null) {
                byId.put(d.getId(), d);
            }
        }
        Map<Long, DeptMeta> metaMap = new LinkedHashMap<>();
        int idx = 0;
        for (BarDeptDO d : byId.values()) {
            List<String> segs = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            BarDeptDO cur = d;
            int depth = 0;
            while (cur != null && seen.add(cur.getId())) {
                segs.add(cur.getName() == null ? "" : cur.getName());
                depth++;
                Long pid = cur.getParentId();
                cur = (pid != null && pid > 0) ? byId.get(pid) : null;
            }
            Collections.reverse(segs);
            String fullPath = String.join(" / ", segs);
            long pid = d.getParentId() == null ? 0L : d.getParentId();
            metaMap.put(d.getId(), new DeptMeta(d.getId(), d.getName(), fullPath, pid, Math.max(1, depth), idx++));
        }
        DeptMeta defaultMeta = depts.stream()
                .filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                .map(d -> metaMap.get(d.getId()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElseGet(() -> new DeptMeta(0L, "未分配部门", "未分配部门", 0L, 1, Integer.MAX_VALUE));

        Map<Long, BarStaffDO> staffByUser = new HashMap<>();
        for (BarStaffDO st : staffMapper.selectList()) {
            if (st != null && st.getUserId() != null) {
                staffByUser.put(st.getUserId(), st);
            }
        }
        return new DeptMetaIndex(metaMap, defaultMeta, staffByUser);
    }

    private static Long resolveTakeOverRoot(Long orderId, Map<Long, Long> prevOrderByNext, Map<Long, BarOrderDO> dayOrders) {
        Long cur = orderId;
        Set<Long> visited = new HashSet<>();
        while (cur != null && visited.add(cur)) {
            Long prev = prevOrderByNext.get(cur);
            if (prev == null) {
                break;
            }
            BarOrderDO prevOrder = dayOrders.get(prev);
            if (prevOrder == null || (prevOrder.getSubNo() != null && prevOrder.getSubNo() > 0)) {
                break;
            }
            cur = prev;
        }
        return cur;
    }

    static void accumulatePaidBreakdown(Map<String, PaidBreakdownAcc> target, BarPaymentDO p) {
        if (p == null) {
            return;
        }
        long net = Math.max(0L, (long) nz(p.getAmount()) - nz(p.getRefundedAmount()));
        if (net <= 0L) {
            return;
        }
        int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
        boolean isGroupon = m == BarPaymentDO.METHOD_GROUPON;
        String key;
        String label;
        Long pmId = isGroupon ? null : p.getPayMethodId();
        if (isGroupon) {
            key = "groupon";
            label = "验券已付";
        } else if (m == BarPaymentDO.METHOD_WECHAT) {
            key = "m:1";
            label = "微信已付";
        } else if (m == BarPaymentDO.METHOD_ALIPAY) {
            key = "m:2";
            label = "支付宝已付";
        } else if (m == BarPaymentDO.METHOD_CASH) {
            key = "m:3";
            label = "现金已付";
        } else if (m == BarPaymentDO.METHOD_MEMBER) {
            key = "m:5";
            label = "会员卡已付";
        } else {
            String base = BarPayMethodService.displayName(p.getPayMethodName(), m, p.getGrouponPlatform());
            key = p.getPayMethodId() != null ? ("id:" + p.getPayMethodId()) : ("name:" + base);
            label = base.endsWith("已付") ? base : (base + "已付");
        }
        PaidBreakdownAcc acc = target.computeIfAbsent(key, k -> new PaidBreakdownAcc(label, m, pmId, isGroupon));
        acc.amount += net;
    }

    private static List<PaidBreakdownRow> toPaidBreakdownRows(Map<String, PaidBreakdownAcc> map) {
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        List<PaidBreakdownRow> list = new ArrayList<>(map.size());
        for (PaidBreakdownAcc a : map.values()) {
            if (a.amount > 0L) {
                list.add(a.toRow());
            }
        }
        return list;
    }

    private List<String> resolveOrderWaiterNames(BarOrderDO o, List<BarOrderBatchDO> batches, Map<Long, String> nameCache) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (batches != null) {
            for (BarOrderBatchDO b : batches) {
                if (Boolean.TRUE.equals(b.getPrepayCanceled())) {
                    continue;
                }
                if (Boolean.TRUE.equals(b.getSelfOrder())) {
                    names.add("客人自助");
                } else if (b.getOrderedBy() != null) {
                    String nm = userName(b.getOrderedBy(), nameCache);
                    if (nm != null && !nm.isBlank()) {
                        names.add(nm);
                    }
                }
            }
        }
        if (names.isEmpty() && o.getOpenedBy() != null) {
            String nm = userName(o.getOpenedBy(), nameCache);
            if (nm != null && !nm.isBlank()) {
                names.add(nm);
            }
        }
        return new ArrayList<>(names);
    }

    /** 1.5.0 Carbon P2-1：按物理桌时间序计算同桌无插客的 takeOver 轮次根，避免续点换桌又换回原桌跨客错合 */
    private static Map<Long, Long> computeTableWaveRoots(
            List<OrderWithMeta> tableOrders,
            String physKey,
            Map<Long, String> physKeyByOrder,
            Map<Long, Long> prevOrderByNext,
            Map<Long, BarOrderDO> dayOrders) {
        Map<Long, Long> out = new HashMap<>();
        if (tableOrders == null || tableOrders.isEmpty()) {
            return out;
        }
        List<OrderWithMeta> chrono = tableOrders.stream()
                .sorted(Comparator.comparing((OrderWithMeta m) -> m.order.getOpenedAt() == null ? LocalDateTime.MIN : m.order.getOpenedAt())
                        .thenComparing(m -> m.order.getId()))
                .toList();
        // 先记录每个主单（subNo==0）在时间序列里的位置与归属波次根
        Map<Long, Integer> mainIdxByOrderId = new HashMap<>();
        for (int i = 0; i < chrono.size(); i++) {
            BarOrderDO o = chrono.get(i).order;
            if (nz(o.getSubNo()) == 0) {
                mainIdxByOrderId.put(o.getId(), i);
            }
        }
        for (int i = 0; i < chrono.size(); i++) {
            BarOrderDO o = chrono.get(i).order;
            Long oid = o.getId();
            if (nz(o.getSubNo()) == 0) {
                Long prev = prevOrderByNext.get(oid);
                Long inheritedRoot = null;
                if (prev != null && physKey.equals(physKeyByOrder.get(prev))) {
                    Integer prevIdx = mainIdxByOrderId.get(prev);
                    if (prevIdx != null && prevIdx < i) {
                        Long prevRoot = out.getOrDefault(prev, prev);
                        // 检查 (prevIdx, i) 之间是否插了其他独立主单波次
                        boolean interrupted = false;
                        for (int k = prevIdx + 1; k < i; k++) {
                            BarOrderDO mid = chrono.get(k).order;
                            if (nz(mid.getSubNo()) == 0) {
                                Long midRoot = out.getOrDefault(mid.getId(), mid.getId());
                                if (!Objects.equals(midRoot, prevRoot)) {
                                    interrupted = true;
                                    break;
                                }
                            }
                        }
                        if (!interrupted) {
                            inheritedRoot = prevRoot;
                        }
                    }
                }
                out.put(oid, inheritedRoot != null ? inheritedRoot : oid);
            } else {
                // 搭台子单：若同桌存在同 sitId 主单则继承其波次根，否则回溯自身同桌同 subNo 链或自成一波
                Long sitBase = o.getSitId();
                if (sitBase != null && out.containsKey(sitBase)) {
                    out.put(oid, out.get(sitBase));
                } else if (sitBase != null) {
                    Long fallback = resolveTakeOverRoot(sitBase, prevOrderByNext, dayOrders);
                    out.put(oid, out.getOrDefault(fallback, fallback));
                } else {
                    out.put(oid, oid);
                }
            }
        }
        return out;
    }

    /** 1.5.0 Carbon P1-3：统一判定订单是否已有效结清（兼容 K1 #8 关自动清台纯代金券抵清留桌 STATUS_OPEN + settled_mark=1） */
    private static boolean isOrderEffectivelySettled(OrderWithMeta m, List<BarOrderBatchDO> batches, long ordVoucherOff) {
        BarOrderDO o = m.order;
        if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
            return true;
        }
        if (m.pendingAmount > 0L || m.creditAmount > 0L || m.prepayPendingAmount > 0L) {
            return false;
        }
        boolean hasActiveBatches = false;
        boolean allActiveSettled = true;
        if (batches != null) {
            for (BarOrderBatchDO b : batches) {
                if (Boolean.TRUE.equals(b.getPrepayCanceled())) continue;
                hasActiveBatches = true;
                if (Boolean.TRUE.equals(b.getPrepayPending()) || !Boolean.TRUE.equals(b.getSettledMark())) {
                    allActiveSettled = false;
                    break;
                }
            }
        }
        return hasActiveBatches && allActiveSettled && (m.paidAmount > 0L || ordVoucherOff > 0L);
    }

    /** 1.5.0 Carbon P0-2：对 tableStatusReport 全 3 层与汇总执行金额脱敏（零泄漏、保留营运计数与状态） */
    private static void applyTableStatusAmountMask(TableStatusReportVO vo) {
        if (vo == null) return;
        maskTableStatusSummary(vo.getSummary());
        if (vo.getAreas() != null) {
            for (TableStatusAreaRow a : vo.getAreas()) {
                if (a != null) maskTableStatusSummary(a.getSummary());
            }
        }
        if (vo.getTables() != null) {
            for (TableStatusRow tr : vo.getTables()) {
                if (tr == null) continue;
                tr.setTotalConsumeAmount(0L);
                tr.setCurrentOpenConsumeAmount(0L);
                tr.setPaidAmount(0L);
                tr.setPendingPayAmount(0L);
                tr.setPostpayAmount(0L);
                tr.setPrepayPendingAmount(0L);
                tr.setCreditAmount(0L);
                tr.setRefundedAmount(0L);
                tr.setPaidBreakdown(List.of());
                if (tr.getBills() != null) {
                    for (TableStatusBillRow b : tr.getBills()) {
                        if (b == null) continue;
                        b.setConsumeAmount(0L);
                        b.setPaidAmount(0L);
                        b.setPendingPayAmount(0L);
                        b.setPostpayAmount(0L);
                        b.setPrepayPendingAmount(0L);
                        b.setCreditAmount(0L);
                        b.setRefundedAmount(0L);
                        b.setWechatAmount(0L);
                        b.setAlipayAmount(0L);
                        b.setCashAmount(0L);
                        b.setCouponAmount(0L);
                        b.setGrouponAmount(0L);
                        b.setVoucherOffAmount(0L);
                        b.setMemberPrincipalAmount(0L);
                        b.setMemberGiftAmount(0L);
                        b.setOtherAmount(0L);
                        b.setOtherChannels(List.of());
                        if (b.getBatches() != null) {
                            for (TableStatusBatchRow bt : b.getBatches()) {
                                if (bt == null) continue;
                                bt.setAmount(0L);
                                bt.setPayChannels(List.of());
                                if (bt.getItems() != null) {
                                    bt.getItems().forEach(it -> it.setAmount(0L));
                                }
                            }
                        }
                    }
                }
                if (tr.getOrders() != null) {
                    for (TableStatusOrderRow o : tr.getOrders()) {
                        if (o == null) continue;
                        o.setConsumeAmount(0L);
                        o.setPaidAmount(0L);
                        o.setPendingPayAmount(0L);
                        o.setPostpayAmount(0L);
                        o.setPrepayPendingAmount(0L);
                        o.setCreditAmount(0L);
                        o.setRefundedAmount(0L);
                        o.setPaidBreakdown(List.of());
                        if (o.getItems() != null) {
                            o.getItems().forEach(it -> it.setAmount(0L));
                        }
                    }
                }
            }
        }
    }

    private static void maskTableStatusSummary(TableStatusSummary s) {
        if (s == null) return;
        s.setTotalConsumeAmount(0L);
        s.setPaidAmount(0L);
        s.setPendingPayAmount(0L);
        s.setPostpayAmount(0L);
        s.setPrepayPendingAmount(0L);
        s.setCreditAmount(0L);
        s.setRefundedAmount(0L);
    }

    private Long resolveSubTakeOverRoot(Long orderId, int subNo, String physKey, Map<Long, String> physKeyByOrder,
                                        Map<Long, Long> prevOrderByNext, Map<Long, BarOrderDO> dayOrders) {
        Long cur = orderId;
        Set<Long> visited = new HashSet<>();
        while (cur != null && visited.add(cur)) {
            Long prev = prevOrderByNext.get(cur);
            if (prev == null || !physKey.equals(physKeyByOrder.get(prev))) {
                break;
            }
            BarOrderDO prevOrder = dayOrders.get(prev);
            if (prevOrder == null || nz(prevOrder.getSubNo()) != subNo) {
                break;
            }
            cur = prev;
        }
        return cur;
    }

    private TableStatusRow toTableStatusRow(PhysTableAcc acc,
                                            String physKey,
                                            Map<Long, Long> waveRootByOrder,
                                            Map<Long, String> physKeyByOrder,
                                            boolean isTodayQuery,
                                            Map<Long, BarOrderDO> dayOrders,
                                            Map<Long, Long> prevOrderByNext,
                                            Map<Long, List<String>> methodNamesByOrder,
                                            Map<Long, Map<String, PaidBreakdownAcc>> paidBreakdownByOrder,
                                            Map<Long, List<BarPaymentDO>> paymentsByOrder,
                                            Map<Long, int[]> memberSplitByPayId,
                                            Map<Long, List<BarMemberCouponService.VoucherRedeemResult>> vouchersByOrder,
                                            Map<Long, List<BarOrderBatchDO>> batchesByOrder,
                                            Map<Long, String> nameCache) {
        TableStatusRow r = new TableStatusRow();
        r.setTableId(acc.tableId);
        r.setTableNo(acc.tableNo);
        r.setAreaId(acc.areaId);
        r.setAreaName(acc.areaName);
        r.setTotalConsumeAmount(acc.totalConsumeAmount);
        r.setPaidAmount(acc.paidAmount);
        r.setPendingPayAmount(acc.pendingPayAmount);
        r.setPostpayAmount(acc.postpayAmount);
        r.setPrepayPendingAmount(acc.prepayPendingAmount);
        r.setCreditAmount(acc.creditAmount);
        r.setRefundedAmount(acc.refundedAmount);
        r.setOrderCount(acc.orderCount);
        r.setMainSittingCount(acc.mainSittingCount);
        r.setTurnoverCount(acc.turnoverCount);
        r.setSubOrderCount(acc.subOrderCount);
        r.setGuests(acc.guests);

        // 全量聚合本桌所有有效订单（不受 TABLE_ORDERS_MAX 截断影响）：营销、点单人、分渠道净已付、结清状态
        LinkedHashSet<String> tableStaffNames = new LinkedHashSet<>();
        LinkedHashSet<String> tableWaiterNames = new LinkedHashSet<>();
        Map<String, PaidBreakdownAcc> tablePaidMap = new LinkedHashMap<>();
        boolean hasOpenOrder = false;
        for (OrderWithMeta m : acc.orders) {
            BarOrderDO o = m.order;
            long ordVOff = vouchersByOrder.getOrDefault(o.getId(), List.of()).stream()
                    .mapToLong(v -> Math.max(0L, v.actualDiscount())).sum();
            if (!isOrderEffectivelySettled(m, batchesByOrder.get(o.getId()), ordVOff)) {
                hasOpenOrder = true;
            }
            String stName = o.getStaffId() == null ? "自来客" : userName(o.getStaffId(), nameCache);
            tableStaffNames.add(stName == null || stName.isBlank() ? "自来客" : stName);
            tableWaiterNames.addAll(resolveOrderWaiterNames(o, batchesByOrder.get(o.getId()), nameCache));
            Map<String, PaidBreakdownAcc> oBreak = paidBreakdownByOrder.get(o.getId());
            if (oBreak != null) {
                for (Map.Entry<String, PaidBreakdownAcc> e : oBreak.entrySet()) {
                    PaidBreakdownAcc src = e.getValue();
                    if (src.amount <= 0L) continue;
                    PaidBreakdownAcc dst = tablePaidMap.computeIfAbsent(e.getKey(),
                            k -> new PaidBreakdownAcc(src.label, src.method, src.payMethodId, src.groupon));
                    dst.amount += src.amount;
                }
            }
        }
        r.setStaffNames(new ArrayList<>(tableStaffNames));
        r.setWaiterNames(new ArrayList<>(tableWaiterNames));
        r.setPaidBreakdown(toPaidBreakdownRows(tablePaidMap));
        r.setHasOpenOrder(hasOpenOrder);
        r.setSettled(!hasOpenOrder && acc.pendingPayAmount <= 0L && acc.creditAmount <= 0L);

        // 1.5.0 #2：构建第 2 层（按每次开台→清台轮次 sitId + takeOver 链聚合，搭台独立标注）与第 3 层（账单内每次下单批次）
        List<TableStatusBillRow> bills = buildTableBills(acc, physKey, waveRootByOrder, physKeyByOrder, isTodayQuery, dayOrders, prevOrderByNext,
                paymentsByOrder, memberSplitByPayId, vouchersByOrder, batchesByOrder, nameCache);
        boolean hasCurrentOpen = bills.stream().anyMatch(TableStatusBillRow::isOnTable);
        long currentOpenConsume = bills.stream().filter(TableStatusBillRow::isOnTable)
                .mapToLong(TableStatusBillRow::getConsumeAmount).sum();
        r.setHasCurrentOpen(hasCurrentOpen);
        r.setCurrentOpenConsumeAmount(currentOpenConsume);
        r.setBills(bills);

        List<TableStatusOrderRow> orderRows = acc.orders.stream()
                .sorted(Comparator.comparing((OrderWithMeta m) -> m.order.getOpenedAt() == null ? LocalDateTime.MIN : m.order.getOpenedAt())
                        .thenComparing(m -> m.order.getId()).reversed())
                .limit(TABLE_ORDERS_MAX)
                .map(m -> toTableStatusOrderRow(m, methodNamesByOrder.get(m.order.getId()),
                        paidBreakdownByOrder.get(m.order.getId()), batchesByOrder.get(m.order.getId()), nameCache))
                .toList();
        r.setOrders(orderRows);
        return r;
    }

    private List<TableStatusBillRow> buildTableBills(
            PhysTableAcc acc,
            String physKey,
            Map<Long, Long> waveRootByOrder,
            Map<Long, String> physKeyByOrder,
            boolean isTodayQuery,
            Map<Long, BarOrderDO> dayOrders,
            Map<Long, Long> prevOrderByNext,
            Map<Long, List<BarPaymentDO>> paymentsByOrder,
            Map<Long, int[]> memberSplitByPayId,
            Map<Long, List<BarMemberCouponService.VoucherRedeemResult>> vouchersByOrder,
            Map<Long, List<BarOrderBatchDO>> batchesByOrder,
            Map<Long, String> nameCache) {
        if (acc.orders.isEmpty()) {
            return List.of();
        }
        // 按轮次分组：主单(subNo==0)按同桌无插客 waveRoot 聚合；搭台子单(subNo>0)按自身同桌 takeOver 根独立建账单并标注搭台
        Map<String, List<OrderWithMeta>> groups = new LinkedHashMap<>();
        Map<String, Long> groupWaveRoot = new HashMap<>();
        List<OrderWithMeta> chronoOrders = acc.orders.stream()
                .sorted(Comparator.comparing((OrderWithMeta m) -> m.order.getOpenedAt() == null ? LocalDateTime.MIN : m.order.getOpenedAt())
                        .thenComparing(m -> m.order.getId()))
                .toList();
        for (OrderWithMeta m : chronoOrders) {
            BarOrderDO o = m.order;
            int subNo = nz(o.getSubNo());
            Long waveRoot = waveRootByOrder.getOrDefault(o.getId(), o.getId());
            String billKey;
            if (subNo > 0) {
                Long subRoot = resolveSubTakeOverRoot(o.getId(), subNo, physKey, physKeyByOrder, prevOrderByNext, dayOrders);
                billKey = "sub:" + subRoot;
            } else {
                billKey = "main:" + waveRoot;
            }
            groups.computeIfAbsent(billKey, k -> new ArrayList<>()).add(m);
            groupWaveRoot.putIfAbsent(billKey, waveRoot);
        }

        // 先按开台时间正序为每个波次分配 turnNo（1, 2, 3...），搭台子单沿用同波次主单轮次号
        Map<Long, Integer> waveTurnNo = new HashMap<>();
        int nextTurn = 1;
        for (Map.Entry<String, List<OrderWithMeta>> e : groups.entrySet()) {
            Long wr = groupWaveRoot.get(e.getKey());
            if (wr != null && !waveTurnNo.containsKey(wr)) {
                waveTurnNo.put(wr, nextTurn++);
            }
        }

        List<TableStatusBillRow> out = new ArrayList<>(groups.size());
        for (Map.Entry<String, List<OrderWithMeta>> e : groups.entrySet()) {
            String billKey = e.getKey();
            List<OrderWithMeta> list = e.getValue();
            BarOrderDO firstOrd = list.get(0).order;
            int subNo = nz(firstOrd.getSubNo());
            boolean isSub = subNo > 0;

            TableStatusBillRow bill = new TableStatusBillRow();
            bill.setBillKey(billKey);
            bill.setPrimaryOrderId(firstOrd.getId());
            bill.setOrderIds(list.stream().map(m -> m.order.getId()).toList());
            bill.setOrderNo(String.format("%05d", firstOrd.getId() % 100000));
            bill.setTurnNo(waveTurnNo.getOrDefault(groupWaveRoot.get(billKey), 1));
            bill.setTableNo(acc.tableNo);
            bill.setSubNo(subNo);
            bill.setSubBill(isSub);
            bill.setGuests(nz(firstOrd.getGuests()));

            LocalDateTime minOpen = null;
            LocalDateTime maxClear = null;
            boolean onTable = false;
            boolean allOrdersPaid = true;
            LinkedHashSet<String> staffs = new LinkedHashSet<>();
            LinkedHashSet<String> waiters = new LinkedHashSet<>();
            Map<String, PaidBreakdownAcc> otherChannelMap = new LinkedHashMap<>();
            List<TableStatusBatchRow> billBatches = new ArrayList<>();

            long consumeSum = 0L, paidSum = 0L, pendingSum = 0L, postpaySum = 0L, prepaySum = 0L, creditSum = 0L, refundSum = 0L;
            long wxSum = 0L, aliSum = 0L, cashSum = 0L, grouponSum = 0L, voucherOffSum = 0L;
            long memPrincipalSum = 0L, memGiftSum = 0L, otherSum = 0L;

            for (OrderWithMeta m : list) {
                BarOrderDO o = m.order;
                if (o.getOpenedAt() != null && (minOpen == null || o.getOpenedAt().isBefore(minOpen))) {
                    minOpen = o.getOpenedAt();
                }
                LocalDateTime endT = o.getClearedAt() != null ? o.getClearedAt() : o.getClosedAt();
                if (endT != null && (maxClear == null || endT.isAfter(maxClear))) {
                    maxClear = endT;
                }
                if (isTodayQuery && o.getOpenKey() != null) {
                    onTable = true;
                }
                List<BarOrderBatchDO> oBatches = batchesByOrder.getOrDefault(o.getId(), List.of());
                List<BarMemberCouponService.VoucherRedeemResult> oVouchers = vouchersByOrder.getOrDefault(o.getId(), List.of());
                long ordVoucherOff = 0L;
                for (BarMemberCouponService.VoucherRedeemResult v : oVouchers) {
                    ordVoucherOff += Math.max(0L, v.actualDiscount());
                }
                if (!isOrderEffectivelySettled(m, oBatches, ordVoucherOff)) {
                    allOrdersPaid = false;
                }
                String stName = o.getStaffId() == null ? "自来客" : userName(o.getStaffId(), nameCache);
                staffs.add(stName == null || stName.isBlank() ? "自来客" : stName);
                waiters.addAll(resolveOrderWaiterNames(o, oBatches, nameCache));

                consumeSum += m.consumeAmount;
                paidSum += m.paidAmount;
                pendingSum += m.pendingAmount;
                postpaySum += m.postpayAmount;
                prepaySum += m.prepayPendingAmount;
                creditSum += m.creditAmount;
                refundSum += m.refundedAmount;

                List<BarPaymentDO> oPays = paymentsByOrder.getOrDefault(o.getId(), List.of());
                for (BarPaymentDO p : oPays) {
                    int net = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
                    if (net <= 0) continue;
                    int pm = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
                    if (pm == BarPaymentDO.METHOD_WECHAT) {
                        wxSum += net;
                    } else if (pm == BarPaymentDO.METHOD_ALIPAY) {
                        aliSum += net;
                    } else if (pm == BarPaymentDO.METHOD_CASH) {
                        cashSum += net;
                    } else if (pm == BarPaymentDO.METHOD_GROUPON) {
                        grouponSum += net;
                    } else if (pm == BarPaymentDO.METHOD_MEMBER) {
                        int[] split = BarPayService.alignMemberSplit(net, p.getId() == null ? null : memberSplitByPayId.get(p.getId()));
                        memPrincipalSum += split[0];
                        memGiftSum += split[1];
                    } else {
                        otherSum += net;
                        String lbl = BarPayMethodService.displayName(p.getPayMethodName(), pm, p.getGrouponPlatform());
                        String ok = p.getPayMethodId() != null ? ("id:" + p.getPayMethodId()) : ("name:" + lbl);
                        PaidBreakdownAcc oAcc = otherChannelMap.computeIfAbsent(ok, k -> new PaidBreakdownAcc(lbl, pm, p.getPayMethodId(), false));
                        oAcc.amount += net;
                    }
                }
                voucherOffSum += ordVoucherOff;

                // 构造该订单下每次下单批次（第 3 层），同步构建本订单每行商品净额映射供跨批按品付精确分摊
                Map<Long, List<BarOrderItemDO>> itemsByBatch = new HashMap<>();
                Map<Long, Long> orderItemNetMap = new HashMap<>();
                for (BarOrderItemDO it : m.items) {
                    if (it.getBatchId() != null) {
                        itemsByBatch.computeIfAbsent(it.getBatchId(), k -> new ArrayList<>()).add(it);
                    }
                    if (it.getId() != null && BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_IN_SET) {
                        int active = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                        int charged = Math.max(0, active - Math.min(nz(it.getGiftQuantity()), active));
                        if (charged > 0) {
                            long lineNet = Math.max(0L, (long) nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                            orderItemNetMap.put(it.getId(), lineNet);
                        }
                    }
                }
                for (BarOrderBatchDO b : oBatches) {
                    if (Boolean.TRUE.equals(b.getPrepayCanceled())) {
                        continue;
                    }
                    billBatches.add(buildTableStatusBatchRow(o, m, b, itemsByBatch.getOrDefault(b.getId(), List.of()),
                            orderItemNetMap, oPays, memberSplitByPayId, ordVoucherOff, nameCache));
                }
            }

            bill.setOpenedAt(minOpen);
            bill.setClearedAt(onTable ? null : maxClear);
            bill.setOnTable(onTable);
            boolean billSettled = allOrdersPaid && pendingSum <= 0L && creditSum <= 0L;
            bill.setSettled(billSettled);
            if (billSettled) {
                bill.setStatusText(onTable ? "已结未清台" : "已结清");
            } else if (creditSum > 0L && pendingSum <= 0L) {
                bill.setStatusText("签单未回");
            } else if (postpaySum > 0L) {
                bill.setStatusText("后结未付");
            } else if (prepaySum > 0L) {
                bill.setStatusText("待付款");
            } else {
                bill.setStatusText(onTable ? "在座消费" : "已结清");
            }
            bill.setStaffNames(new ArrayList<>(staffs));
            bill.setWaiterNames(new ArrayList<>(waiters));
            bill.setConsumeAmount(consumeSum);
            bill.setPaidAmount(paidSum);
            bill.setPendingPayAmount(pendingSum);
            bill.setPostpayAmount(postpaySum);
            bill.setPrepayPendingAmount(prepaySum);
            bill.setCreditAmount(creditSum);
            bill.setRefundedAmount(refundSum);
            bill.setWechatAmount(wxSum);
            bill.setAlipayAmount(aliSum);
            bill.setCashAmount(cashSum);
            bill.setGrouponAmount(grouponSum);
            bill.setVoucherOffAmount(voucherOffSum);
            bill.setCouponAmount(grouponSum + voucherOffSum);
            bill.setMemberPrincipalAmount(memPrincipalSum);
            bill.setMemberGiftAmount(memGiftSum);
            bill.setOtherAmount(otherSum);
            bill.setOtherChannels(toPaidBreakdownRows(otherChannelMap));
            bill.setBatches(billBatches);
            out.add(bill);
        }

        // 在座轮次置顶，同态按开台时间倒序（最新一轮在前）
        out.sort(Comparator.comparing(TableStatusBillRow::isOnTable).reversed()
                .thenComparing((TableStatusBillRow b) -> b.getOpenedAt() == null ? LocalDateTime.MIN : b.getOpenedAt(), Comparator.reverseOrder())
                .thenComparing(TableStatusBillRow::getPrimaryOrderId, Comparator.reverseOrder()));
        return out;
    }

    private TableStatusBatchRow buildTableStatusBatchRow(
            BarOrderDO o,
            OrderWithMeta m,
            BarOrderBatchDO b,
            List<BarOrderItemDO> bItems,
            Map<Long, Long> orderItemNetMap,
            List<BarPaymentDO> orderPayments,
            Map<Long, int[]> memberSplitByPayId,
            long ordVoucherOff,
            Map<Long, String> nameCache) {
        TableStatusBatchRow row = new TableStatusBatchRow();
        row.setBatchId(b.getId());
        row.setOrderId(o.getId());
        row.setOrderNo(String.format("%05d", o.getId() % 100000));
        row.setBatchNo(nz(b.getBatchNo()));
        row.setOrderedAt(b.getOrderedAt() != null ? b.getOrderedAt() : o.getOpenedAt());
        boolean self = Boolean.TRUE.equals(b.getSelfOrder());
        row.setSelfOrder(self);
        row.setOrderedByName(self ? "客人扫码" : (b.getOrderedBy() != null ? userName(b.getOrderedBy(), nameCache) : userName(o.getOpenedBy(), nameCache)));
        boolean isPrepay = Boolean.TRUE.equals(b.getPrepayPending());
        row.setPrepayPending(isPrepay);

        List<TableStatusOrderItemRow> itemRows = new ArrayList<>();
        Set<Long> batchItemIds = new HashSet<>();
        long batchAmt = 0L;
        boolean hasCharged = false;
        boolean hasGift = false;
        boolean allChargedDirectlyPaid = true;

        // 预统计团购套餐每行已核券份数（按 orderPayments 中的 grouponItemId 精确计算）
        Map<Long, Integer> grouponNetCountByItem = new HashMap<>();
        for (BarPaymentDO p : orderPayments) {
            if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(p.getMethod())
                    && p.getGrouponItemId() != null
                    && Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount())) > 0) {
                grouponNetCountByItem.merge(p.getGrouponItemId(), 1, Integer::sum);
            }
        }

        for (BarOrderItemDO it : bItems) {
            if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            if (it.getId() != null) {
                batchItemIds.add(it.getId());
            }
            int voidQty = nz(it.getVoidQuantity());
            int active = Math.max(0, nz(it.getQuantity()) - voidQty);
            int gift = Math.min(nz(it.getGiftQuantity()), active);
            int charged = active - gift;
            if (charged > 0) {
                hasCharged = true;
                long lineNet = Math.max(0L, (long) nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                batchAmt += lineNet;
                TableStatusOrderItemRow ir = new TableStatusOrderItemRow();
                ir.setName(it.getProductName() == null ? "" : it.getProductName());
                ir.setQuantity(charged);
                ir.setAmount(lineNet);
                ir.setGifted(false);
                ir.setVoided(false);
                ir.setPrepayPending(isPrepay);
                ir.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(ir);

                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET) {
                    if (grouponNetCountByItem.getOrDefault(it.getId(), 0) < charged) {
                        allChargedDirectlyPaid = false;
                    }
                } else if (!Boolean.TRUE.equals(it.getPaidMark())) {
                    allChargedDirectlyPaid = false;
                }
            }
            if (gift > 0) {
                hasGift = true;
                TableStatusOrderItemRow ir = new TableStatusOrderItemRow();
                ir.setName(it.getProductName() == null ? "" : it.getProductName());
                ir.setQuantity(gift);
                ir.setAmount(0L);
                ir.setGifted(true);
                ir.setVoided(false);
                ir.setPrepayPending(isPrepay);
                ir.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(ir);
            }
            if (voidQty > 0) {
                TableStatusOrderItemRow ir = new TableStatusOrderItemRow();
                ir.setName(it.getProductName() == null ? "" : it.getProductName());
                ir.setQuantity(voidQty);
                ir.setAmount((long) nz(it.getUnitPrice()) * voidQty);
                ir.setGifted(false);
                ir.setVoided(true);
                ir.setPrepayPending(isPrepay);
                ir.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(ir);
            }
        }
        row.setAmount(batchAmt);
        row.setItems(itemRows);

        if (!hasCharged) {
            if (hasGift) {
                row.setPayMode("gift_only");
                row.setPayText("赠送免单");
            } else {
                row.setPayMode("voided");
                row.setPayText("已全退");
            }
            return row;
        }

        // 筛选直属本批次的按品付/团购核销流水（1.5.0 Helium P1-1 + Carbon P1-2：跨批按品付按命中商品净额比例精确分摊，绝不误标后结未付）
        List<BarPaymentDO> directPays = new ArrayList<>();
        Map<Long, Integer> directAllocNetByPayId = new HashMap<>();
        for (BarPaymentDO p : orderPayments) {
            int net = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
            if (net <= 0) continue;
            List<Long> marks = BarPayService.parseMarkItemIdList(p.getMarkItems());
            if (!marks.isEmpty()) {
                int alloc = BarPayService.allocateCrossBatchMarkPay(net, marks, batchItemIds, orderItemNetMap);
                if (alloc > 0) {
                    directPays.add(p);
                    if (p.getId() != null) {
                        directAllocNetByPayId.put(p.getId(), alloc);
                    }
                }
            } else if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(p.getMethod())
                    && p.getGrouponItemId() != null && batchItemIds.contains(p.getGrouponItemId())) {
                directPays.add(p);
            }
        }

        boolean isPaidOrder = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
        boolean batchSettled = Boolean.TRUE.equals(b.getSettledMark());

        if (allChargedDirectlyPaid && !directPays.isEmpty()) {
            List<PaidBreakdownRow> chRows = buildDirectBatchPayChannels(directPays, directAllocNetByPayId, memberSplitByPayId);
            row.setPayMode("item_paid");
            row.setPayChannels(chRows);
            row.setPayText(chRows.stream().map(PaidBreakdownRow::getLabel).distinct().collect(Collectors.joining("+")));
        } else if (isPaidOrder || batchSettled || (m.pendingAmount <= 0L && (m.paidAmount > 0L || ordVoucherOff > 0L || m.creditAmount > 0L))) {
            row.setPayMode("whole_order");
            if (!directPays.isEmpty()) {
                row.setPayChannels(buildDirectBatchPayChannels(directPays, directAllocNetByPayId, memberSplitByPayId));
                row.setPayText("部分按品付 · 整单合付");
            } else if (m.paidAmount <= 0L && m.creditAmount <= 0L && ordVoucherOff > 0L) {
                row.setPayText("代金券抵清");
            } else {
                row.setPayText((m.creditAmount > 0L && m.paidAmount <= 0L) ? "整单合付（签单）" : "整单合付");
            }
        } else {
            row.setPayMode("unpaid");
            if (!directPays.isEmpty()) {
                row.setPayChannels(buildDirectBatchPayChannels(directPays, directAllocNetByPayId, memberSplitByPayId));
                row.setPayText(isPrepay ? "部分已付 · 待付款" : "部分已付 · 后结未付");
            } else {
                row.setPayText(isPrepay ? "待付款" : "后结未付");
            }
        }
        return row;
    }

    private static List<PaidBreakdownRow> buildDirectBatchPayChannels(List<BarPaymentDO> pays, Map<Long, Integer> allocNetByPayId,
                                                                      Map<Long, int[]> memberSplitByPayId) {
        Map<String, PaidBreakdownAcc> map = new LinkedHashMap<>();
        for (BarPaymentDO p : pays) {
            int rawNet = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
            Integer alloc = (allocNetByPayId != null && p.getId() != null) ? allocNetByPayId.get(p.getId()) : null;
            int net = alloc != null ? Math.max(0, alloc) : rawNet;
            if (net <= 0) continue;
            int pm = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
            if (pm == BarPaymentDO.METHOD_MEMBER) {
                int[] split = BarPayService.alignMemberSplit(net, p.getId() == null ? null : memberSplitByPayId.get(p.getId()));
                if (split[0] > 0) {
                    PaidBreakdownAcc pAcc = map.computeIfAbsent("m:5:p", k -> new PaidBreakdownAcc("会员本金", pm, null, false));
                    pAcc.amount += split[0];
                }
                if (split[1] > 0) {
                    PaidBreakdownAcc gAcc = map.computeIfAbsent("m:5:g", k -> new PaidBreakdownAcc("会员赠送", pm, null, false));
                    gAcc.amount += split[1];
                }
            } else if (pm == BarPaymentDO.METHOD_GROUPON) {
                PaidBreakdownAcc acc = map.computeIfAbsent("groupon", k -> new PaidBreakdownAcc("验券", pm, null, true));
                acc.amount += net;
            } else if (pm == BarPaymentDO.METHOD_WECHAT) {
                PaidBreakdownAcc acc = map.computeIfAbsent("m:1", k -> new PaidBreakdownAcc("微信", pm, null, false));
                acc.amount += net;
            } else if (pm == BarPaymentDO.METHOD_ALIPAY) {
                PaidBreakdownAcc acc = map.computeIfAbsent("m:2", k -> new PaidBreakdownAcc("支付宝", pm, null, false));
                acc.amount += net;
            } else if (pm == BarPaymentDO.METHOD_CASH) {
                PaidBreakdownAcc acc = map.computeIfAbsent("m:3", k -> new PaidBreakdownAcc("现金", pm, null, false));
                acc.amount += net;
            } else {
                String lbl = BarPayMethodService.displayName(p.getPayMethodName(), pm, p.getGrouponPlatform());
                String key = p.getPayMethodId() != null ? ("id:" + p.getPayMethodId()) : ("name:" + lbl);
                PaidBreakdownAcc acc = map.computeIfAbsent(key, k -> new PaidBreakdownAcc(lbl, pm, p.getPayMethodId(), false));
                acc.amount += net;
            }
        }
        return toPaidBreakdownRows(map);
    }

    TableStatusOrderRow toTableStatusOrderRow(OrderWithMeta m, List<String> methodNames,
                                              Map<String, PaidBreakdownAcc> paidBreakdownMap,
                                              List<BarOrderBatchDO> batches,
                                              Map<Long, String> nameCache) {
        BarOrderDO o = m.order;
        TableStatusOrderRow row = new TableStatusOrderRow();
        row.setOrderId(o.getId());
        row.setOrderNo(String.format("%05d", o.getId() % 100000));
        row.setTableNo(safeTableNo(o.getTableNo()));
        row.setSubNo(nz(o.getSubNo()));
        row.setOpenedAt(o.getOpenedAt());
        row.setClosedAt(o.getClosedAt());
        boolean settled = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
        row.setStatus(settled ? 1 : 0);
        row.setStaffName(o.getStaffId() == null ? "自来客" : userName(o.getStaffId(), nameCache));
        row.setWaiterNames(resolveOrderWaiterNames(o, batches, nameCache));
        row.setPaidBreakdown(toPaidBreakdownRows(paidBreakdownMap));
        row.setConsumeAmount(m.consumeAmount);
        row.setPaidAmount(m.paidAmount);
        row.setPendingPayAmount(m.pendingAmount);
        row.setPostpayAmount(m.postpayAmount);
        row.setPrepayPendingAmount(m.prepayPendingAmount);
        row.setCreditAmount(m.creditAmount);
        row.setRefundedAmount(m.refundedAmount);

        String pay = methodNames == null ? "" : methodNames.stream()
                .filter(x -> x != null && !x.isEmpty())
                .collect(Collectors.joining("·"));
        if (settled) {
            row.setPayText(m.creditAmount > 0 ? (pay.isEmpty() ? "签单" : pay + "·签单") : (pay.isEmpty() ? "已结清" : pay));
            row.setStatusText(m.creditAmount > 0 ? "签单未回" : "已结清");
        } else if (m.postpayAmount > 0) {
            row.setPayText(pay.isEmpty() ? "后结未付" : pay + "·后结未付");
            row.setStatusText("后结未付");
        } else if (m.prepayPendingAmount > 0) {
            row.setPayText(pay.isEmpty() ? "待付款" : pay + "·待付款");
            row.setStatusText("待付款");
        } else {
            row.setPayText(pay.isEmpty() ? "在座消费" : pay);
            row.setStatusText("在座已付");
        }

        List<TableStatusOrderItemRow> itemRows = new ArrayList<>();
        for (BarOrderItemDO it : m.items) {
            if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int voidQty = nz(it.getVoidQuantity());
            int active = Math.max(0, nz(it.getQuantity()) - voidQty);
            int gift = Math.min(nz(it.getGiftQuantity()), active);
            int charged = active - gift;
            boolean isPrepay = Boolean.TRUE.equals(m.batchPrepayMap.get(it.getBatchId()));
            if (charged > 0) {
                TableStatusOrderItemRow r = new TableStatusOrderItemRow();
                r.setName(it.getProductName() == null ? "" : it.getProductName());
                r.setQuantity(charged);
                r.setAmount((long) Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff())));
                r.setGifted(false);
                r.setVoided(false);
                r.setPrepayPending(isPrepay);
                r.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(r);
            }
            if (gift > 0) {
                TableStatusOrderItemRow r = new TableStatusOrderItemRow();
                r.setName(it.getProductName() == null ? "" : it.getProductName());
                r.setQuantity(gift);
                r.setAmount(0L);
                r.setGifted(true);
                r.setVoided(false);
                r.setPrepayPending(isPrepay);
                r.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(r);
            }
            if (voidQty > 0) {
                TableStatusOrderItemRow r = new TableStatusOrderItemRow();
                r.setName(it.getProductName() == null ? "" : it.getProductName());
                r.setQuantity(voidQty);
                r.setAmount((long) nz(it.getUnitPrice()) * voidQty);
                r.setGifted(false);
                r.setVoided(true);
                r.setPrepayPending(isPrepay);
                r.setCombo(BarOrderItemDO.isBundleParent(it));
                itemRows.add(r);
            }
        }
        row.setItems(itemRows);
        return row;
    }

    // =========================================================================
    // 公共辅助方法
    // =========================================================================

    /**
     * 1.3.0 Slice 5A & 1.4.0 #18 (Helium P0-5)：报表统一细权校验。
     * 显式配置 workbenchModules 白名单时严格按命中模块放行（不强卡 canSeeSales，缺项必拦）；未设白名单时回退 requireBoardData。
     */
    void requireReportAccess(String label, String... moduleIds) {
        permService.requireReportModule(label, moduleIds);
    }

    long effectiveMaxRangeDays() {
        return Math.max(1L, Math.min(MAX_RANGE_DAYS_HARD_CAP, maxRangeDays));
    }

    DateRange resolveRange(String fromStr, String toStr, LocalDate today) {
        LocalDate from = parseDay(fromStr);
        LocalDate to = parseDay(toStr);
        if (from == null && to == null) {
            return BarBizDayService.day(today);
        }
        if (from == null) {
            from = to;
        } else if (to == null) {
            to = from;
        }
        long effectiveMaxDays = Math.max(1L, Math.min(MAX_RANGE_DAYS_HARD_CAP, maxRangeDays));
        if (from.isAfter(to) || to.isAfter(today) || from.isBefore(today.minusYears(5))
                || ChronoUnit.DAYS.between(from, to) > effectiveMaxDays) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        return new DateRange(from, to);
    }

    private LocalDate resolveSingleDay(String dateStr, LocalDate today) {
        LocalDate day = parseDay(dateStr);
        if (day == null) {
            return today;
        }
        if (day.isAfter(today) || day.isBefore(today.minusYears(5))) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        return day;
    }

    static LocalDate parseDay(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw exception(OUTPUT_DATE_INVALID);
        }
    }

    String userName(Long uid, Map<Long, String> cache) {
        if (uid == null) {
            return "";
        }
        return cache.computeIfAbsent(uid, staffNameService::getNickname);
    }

    static String safeTableNo(String raw) {
        return raw == null || raw.isBlank() ? "散客" : raw.trim();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    static <T> List<List<T>> chunks(Collection<T> source) {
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

    private static void addMethodAcc(Map<String, MethodAcc> map, Long payMethodId, String name,
                                     int legacyMethod, Integer grouponPlatform, boolean countInRev,
                                     long delta, int payCountDelta, long refundDelta) {
        String key = (payMethodId != null ? "id:" + payMethodId
                : "m:" + legacyMethod + ":" + (grouponPlatform == null ? 0 : grouponPlatform))
                + ":" + (countInRev ? "1" : "0");
        MethodAcc acc = map.computeIfAbsent(key, k -> new MethodAcc(payMethodId, name, legacyMethod, grouponPlatform, countInRev));
        acc.amount += delta;
        acc.payCount += payCountDelta;
        acc.refundAmount += refundDelta;
    }

    private static BizMethodRow methodRow(Long payMethodId, String name, int legacyMethod,
                                          Integer grouponPlatform, boolean countInRev, long amount) {
        BizMethodRow r = new BizMethodRow();
        r.setPayMethodId(payMethodId);
        r.setName(name);
        r.setLegacyMethod(legacyMethod);
        r.setGrouponPlatform(grouponPlatform);
        r.setCountInRev(countInRev);
        r.setAmount(amount);
        return r;
    }

    private static int rateBp(int numerator, int denominator) {
        if (denominator <= 0 || numerator <= 0) {
            return 0;
        }
        return ratioBp(numerator, denominator);
    }

    /** 纯整数万分比四舍五入 round(numerator * 10000 / denominator)，内置 BigInteger 防溢出且不封顶（支持 >100% 赠酒告警） */
    private static int ratioBp(long numerator, long denominator) {
        if (denominator <= 0L || numerator <= 0L) {
            return 0;
        }
        BigInteger prod = BigInteger.valueOf(numerator).multiply(BigInteger.valueOf(10000L));
        BigInteger bDen = BigInteger.valueOf(denominator);
        BigInteger[] qr = prod.divideAndRemainder(bDen);
        BigInteger q = qr[0];
        if (qr[1].shiftLeft(1).compareTo(bDen) >= 0) {
            q = q.add(BigInteger.ONE);
        }
        if (q.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) >= 0) {
            return Integer.MAX_VALUE;
        }
        return q.intValue();
    }

    private static String formatRateText(int bp) {
        if (bp <= 0) {
            return "0%";
        }
        if (bp % 100 == 0) {
            return (bp / 100) + "%";
        }
        return String.format(Locale.ROOT, "%.1f%%", bp / 100.0);
    }

    // =========================================================================
    // 内部累加器
    // =========================================================================

    private static final class MethodAcc {
        final Long payMethodId;
        final String name;
        final int legacyMethod;
        final Integer grouponPlatform;
        final boolean countInRev;
        long amount;
        int payCount;
        long refundAmount;

        MethodAcc(Long payMethodId, String name, int legacyMethod, Integer grouponPlatform, boolean countInRev) {
            this.payMethodId = payMethodId;
            this.name = name;
            this.legacyMethod = legacyMethod;
            this.grouponPlatform = grouponPlatform;
            this.countInRev = countInRev;
        }

        BizMethodRow toRow() {
            BizMethodRow r = new BizMethodRow();
            r.setPayMethodId(payMethodId);
            r.setName(name);
            r.setLegacyMethod(legacyMethod);
            r.setGrouponPlatform(grouponPlatform);
            r.setCountInRev(countInRev);
            r.setAmount(amount);
            r.setPayCount(payCount);
            r.setRefundAmount(refundAmount);
            return r;
        }
    }

    private static final class TopupChannelAcc {
        final int method;
        final Long payMethodId;
        final String label;
        long amount;
        int count;

        TopupChannelAcc(int method, Long payMethodId, String label) {
            this.method = method;
            this.payMethodId = payMethodId;
            this.label = label;
        }
    }

    /** 1.5.3 #8（Helium/Carbon P1）：按商品解析主单位（优先在售/沽清的 unitRatio==1 默认规格，次选任意有效基础规格，降权下架规格，同 rank 按 sort/id 稳定决胜） */
    static Map<Long, BarProductSkuDO> loadMainSkuByProduct(List<BarProductSkuDO> allSkus) {
        Map<Long, BarProductSkuDO> out = new HashMap<>();
        if (allSkus == null || allSkus.isEmpty()) {
            return out;
        }
        for (BarProductSkuDO sk : allSkus) {
            if (sk == null || sk.getProductId() == null) continue;
            BarProductSkuDO prev = out.get(sk.getProductId());
            if (prev == null || compareMainSku(sk, prev) < 0) {
                out.put(sk.getProductId(), sk);
            }
        }
        return out;
    }

    private static int compareMainSku(BarProductSkuDO a, BarProductSkuDO b) {
        int r = Integer.compare(mainSkuRank(a), mainSkuRank(b));
        if (r != 0) return r;
        int sa = a.getSort() == null ? Integer.MAX_VALUE : a.getSort();
        int sb = b.getSort() == null ? Integer.MAX_VALUE : b.getSort();
        int s = Integer.compare(sa, sb);
        if (s != 0) return s;
        long ia = a.getId() == null ? Long.MAX_VALUE : a.getId();
        long ib = b.getId() == null ? Long.MAX_VALUE : b.getId();
        return Long.compare(ia, ib);
    }

    private static int mainSkuRank(BarProductSkuDO sk) {
        int offPenalty = Integer.valueOf(BarProductSkuDO.STATUS_OFF).equals(sk.getStatus()) ? 10 : 0;
        boolean isDef = Boolean.TRUE.equals(sk.getIsDefault());
        boolean isBase = sk.getUnitRatio() == null || sk.getUnitRatio() == 1;
        if (isDef && isBase) return offPenalty;
        if (isBase) return offPenalty + 1;
        if (isDef) return offPenalty + 2;
        return offPenalty + 3;
    }

    static String resolveMainUnit(BarProductDO prod, BarProductSkuDO mainSku) {
        boolean mainIsBase = mainSku != null && (mainSku.getUnitRatio() == null || mainSku.getUnitRatio() == 1);
        if (mainIsBase && mainSku.getUnitName() != null && !mainSku.getUnitName().isBlank()) {
            return mainSku.getUnitName().trim();
        }
        if (prod != null && prod.getUnitName() != null && !prod.getUnitName().isBlank()) {
            return prod.getUnitName().trim();
        }
        return "份";
    }

    private static final class GoodsAcc {
        final Long productId;
        final String name;
        final Long categoryId;
        final String categoryName;
        final boolean combo;
        final String comboSource;
        final String unitName;
        long soldQty;
        long giftQty;
        long couponQty;
        long totalQty;
        long grossAmount;
        long netAmount;
        long giftAmount;

        GoodsAcc(Long productId, String name, Long categoryId, String categoryName, boolean combo, String comboSource, String unitName) {
            this.productId = productId;
            this.name = name;
            this.categoryId = categoryId;
            this.categoryName = categoryName;
            this.combo = combo;
            this.comboSource = comboSource;
            this.unitName = unitName;
        }

        GoodsItemRow toRow() {
            GoodsItemRow r = new GoodsItemRow();
            r.setProductId(productId);
            r.setName(name);
            r.setCategoryId(categoryId);
            r.setCategoryName(categoryName);
            r.setCombo(combo);
            r.setComboSource(comboSource);
            r.setUnitName(unitName);
            r.setSoldQty(soldQty);
            r.setGiftQty(giftQty);
            r.setCouponQty(couponQty);
            r.setTotalQty(totalQty);
            r.setGrossAmount(grossAmount);
            r.setNetAmount(netAmount);
            r.setGiftAmount(giftAmount);
            return r;
        }
    }

    private static final class CatAcc {
        final Long id;
        final String name;
        long soldQty;
        long giftQty;
        long couponQty;
        long totalQty;
        long grossAmount;
        long netAmount;
        long giftAmount;
        final Set<String> itemKeys = new HashSet<>();

        CatAcc(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        GoodsCategoryRow toRow() {
            GoodsCategoryRow r = new GoodsCategoryRow();
            r.setId(id);
            r.setName(name);
            r.setItemCount(itemKeys.size());
            r.setSoldQty(soldQty);
            r.setGiftQty(giftQty);
            r.setCouponQty(couponQty);
            r.setTotalQty(totalQty);
            r.setGrossAmount(grossAmount);
            r.setNetAmount(netAmount);
            r.setGiftAmount(giftAmount);
            return r;
        }
    }

    static final class PaidBreakdownAcc {
        final String label;
        final int method;
        final Long payMethodId;
        final boolean groupon;
        long amount;

        PaidBreakdownAcc(String label, int method, Long payMethodId, boolean groupon) {
            this.label = label;
            this.method = method;
            this.payMethodId = payMethodId;
            this.groupon = groupon;
        }

        PaidBreakdownRow toRow() {
            PaidBreakdownRow r = new PaidBreakdownRow();
            r.setLabel(label);
            r.setMethod(method);
            r.setPayMethodId(payMethodId);
            r.setGroupon(groupon);
            r.setAmount(amount);
            return r;
        }
    }

    private record ItemWithReplay(BarOrderItemDO item, BarShareService.Replay replay) {
    }

    record OrderWithMeta(
            BarOrderDO order,
            long consumeAmount,
            long paidAmount,
            long pendingAmount,
            long postpayAmount,
            long prepayPendingAmount,
            long creditAmount,
            long refundedAmount,
            boolean hasRealConsume,
            List<BarOrderItemDO> items,
            Map<Long, Boolean> batchPrepayMap) {
    }

    private static final class PhysTableAcc {
        final Long tableId;
        final String tableNo;
        final Long areaId;
        final String areaName;
        long totalConsumeAmount;
        long paidAmount;
        long pendingPayAmount;
        long postpayAmount;
        long prepayPendingAmount;
        long creditAmount;
        long refundedAmount;
        int orderCount;
        int guests;
        int subOrderCount;
        int mainSittingCount;
        int turnoverCount;
        boolean openedWithConsume;
        final Set<Long> mainSittingRoots = new LinkedHashSet<>();
        final List<OrderWithMeta> orders = new ArrayList<>();

        PhysTableAcc(Long tableId, String tableNo, Long areaId, String areaName) {
            this.tableId = tableId;
            this.tableNo = tableNo;
            this.areaId = areaId;
            this.areaName = areaName;
        }
    }

    private static final class StatusMetricsAcc {
        final int totalTables;
        long totalConsumeAmount;
        long paidAmount;
        long pendingPayAmount;
        long postpayAmount;
        long prepayPendingAmount;
        long creditAmount;
        long refundedAmount;
        int openedTables;
        int turnoverCount;

        StatusMetricsAcc(int totalTables) {
            this.totalTables = totalTables;
        }

        void absorb(PhysTableAcc acc) {
            this.totalConsumeAmount += acc.totalConsumeAmount;
            this.paidAmount += acc.paidAmount;
            this.pendingPayAmount += acc.pendingPayAmount;
            this.postpayAmount += acc.postpayAmount;
            this.prepayPendingAmount += acc.prepayPendingAmount;
            this.creditAmount += acc.creditAmount;
            this.refundedAmount += acc.refundedAmount;
            if (acc.openedWithConsume) {
                this.openedTables++;
            }
            this.turnoverCount += acc.turnoverCount;
        }

        TableStatusSummary toSummary() {
            TableStatusSummary s = new TableStatusSummary();
            s.setTotalConsumeAmount(totalConsumeAmount);
            s.setPaidAmount(paidAmount);
            s.setPendingPayAmount(pendingPayAmount);
            s.setPostpayAmount(postpayAmount);
            s.setPrepayPendingAmount(prepayPendingAmount);
            s.setCreditAmount(creditAmount);
            s.setRefundedAmount(refundedAmount);
            s.setTotalTables(totalTables);
            s.setOpenedTables(openedTables);
            int openBp = Math.min(10000, rateBp(openedTables, totalTables));
            int turnBp = rateBp(turnoverCount, totalTables);
            s.setOpenRateBp(openBp);
            s.setOpenRateText(formatRateText(openBp));
            s.setTurnoverCount(turnoverCount);
            s.setTurnoverRateBp(turnBp);
            s.setTurnoverRateText(formatRateText(turnBp));
            return s;
        }
    }

    record DeptMeta(Long id, String name, String fullPath, Long parentId, int depth, int sort) {
    }

    static final class DeptMetaIndex {
        final Map<Long, DeptMeta> byId;
        final DeptMeta defaultMeta;
        final Map<Long, BarStaffDO> staffByUser;

        DeptMetaIndex(Map<Long, DeptMeta> byId, DeptMeta defaultMeta, Map<Long, BarStaffDO> staffByUser) {
            this.byId = byId;
            this.defaultMeta = defaultMeta;
            this.staffByUser = staffByUser;
        }

        DeptMeta deptOf(Long userId) {
            BarStaffDO st = userId == null ? null : staffByUser.get(userId);
            if (st != null && st.getDeptId() != null && byId.containsKey(st.getDeptId())) {
                return byId.get(st.getDeptId());
            }
            return defaultMeta;
        }

        BarStaffDO staffOf(Long userId) {
            return userId == null ? null : staffByUser.get(userId);
        }

        String staffNoOf(Long userId) {
            BarStaffDO st = userId == null ? null : staffByUser.get(userId);
            return st == null || st.getStaffNo() == null ? "" : st.getStaffNo();
        }

        int sortOf(Long deptId) {
            DeptMeta dm = deptId == null ? null : byId.get(deptId);
            return dm == null ? Integer.MAX_VALUE : dm.sort;
        }
    }

    private static final class TeamAcc {
        final DeptMeta meta;
        int activeCount;
        int zeroCount;
        int orderCount;
        int itemCount;
        long amount;
        long commissionableAmount;
        long nonCommissionableAmount;
        long tierCommission;
        long fixedCommission;
        long totalCommission;
        final List<WaiterPerfRow> members = new ArrayList<>();
        final List<WaiterZeroRow> zeroMembers = new ArrayList<>();

        TeamAcc(DeptMeta meta) {
            this.meta = meta;
        }
    }

    private static final class DetailTableAcc {
        final String tableNo;
        final Set<Long> orderIds = new LinkedHashSet<>();
        int itemCount;
        long amount;
        long commissionableAmount;
        long nonCommissionableAmount;
        long fixedCommission;
        final List<WaiterDetailItemRow> items = new ArrayList<>();

        DetailTableAcc(String tableNo) {
            this.tableNo = tableNo;
        }
    }

    private record NetGiftRecord(BarOrderAdjustDO adjust, int netQty, int netAmt) {
    }

    private static final class GiftStaffAcc {
        final Long staffId;
        final String staffName;
        final boolean owner;
        final String staffNo;
        final Long deptId;
        final String deptName;
        final Integer monthlyGiftCap;
        int totalGiftQty;
        long totalGiftAmount;
        final Map<String, GiftTableAcc> tables = new LinkedHashMap<>();

        GiftStaffAcc(Long staffId, String staffName, boolean owner, String staffNo, Long deptId, String deptName, Integer monthlyGiftCap) {
            this.staffId = staffId;
            this.staffName = staffName;
            this.owner = owner;
            this.staffNo = staffNo;
            this.deptId = deptId;
            this.deptName = deptName;
            this.monthlyGiftCap = monthlyGiftCap;
        }
    }

    private static final class GiftTableAcc {
        final String tableNo;
        int giftQty;
        long giftAmount;
        final Set<Long> orderIds = new LinkedHashSet<>();
        final List<GiftDetailItemRow> giftItems = new ArrayList<>();

        GiftTableAcc(String tableNo) {
            this.tableNo = tableNo;
        }
    }

    // =========================================================================
    // 响应 VO 定义
    // =========================================================================

    @Data
    public static class BizReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        /** 折后营业额（分）= 营业实收 actualRev + 会员扣卡消费 memberSpend */
        private long turnover;
        /** 营业实收（分）= wxRev + aliRev + cashRev + groupRev + otherRev */
        private long actualRev;
        /** 收款总额（分）= 营业实收 actualRev + 会员充值净本金 cardTopup */
        private long totalReceived;
        /** 会员充值净本金（分，已扣撤回，不含赠金与 MIGRATION_INIT） */
        private long cardTopup;
        /** 会员扣卡消费净额（分）= memberPrincipalSpend + memberGiftSpend */
        private long memberSpend;
        /** 会员本金扣卡（分） */
        private long memberPrincipalSpend;
        /** 会员赠送扣卡（分） */
        private long memberGiftSpend;
        private long wxRev;
        private long aliRev;
        private long cashRev;
        private long meituanRev;
        private long douyinRev;
        private long grouponOtherRev;
        /** 团购券实收合计（分）= meituanRev + douyinRev + grouponOtherRev */
        private long groupRev;
        /** 其他自定义计入实收合计（分） */
        private long otherRev;
        /** 非实收支付方式合计（分，count_in_rev=0 且非会员卡） */
        private long nonRevAmount;
        /** 结清订单数（反结账冲减，不含签单未回） */
        private int orderCount;
        /** 单均消费（分） */
        private long avgOrderAmount;
        /** 优惠让利合计（分） */
        private long discountAmount;
        private long rateOff;
        private long reduceOff;
        /** 1.4.0 #14b：门店会员代金券抵扣总额（分） */
        private long voucherOff;
        private long promoOff;
        private long wipeOff;
        private long memberPriceOff;
        private long grouponOff;
        /** 赠送份数与原价金额（手动+活动赠酒，扣掉送了又退） */
        private int giftCount;
        private long giftAmount;
        private int voidCount;
        private long voidAmount;
        private int refundCount;
        private long refundAmount;
        /** 当前实时在桌未结单数与金额（分） */
        private int activeUnpaidCount;
        private long activeUnpaidAmount;
        /** 累计签单未回笔数与金额（分，全店全量未回款签单） */
        private int unpaidCreditCount;
        private long unpaidCreditAmount;
        private boolean memberModuleOn;
        /** 全部计入实收通道明细（总和严格等于 actualRev） */
        private List<BizMethodRow> revChannels = List.of();
        /** 自定义计入实收明细（总和严格等于 otherRev） */
        private List<BizMethodRow> customRevItems = List.of();
        /** 非实收支付方式明细（总和严格等于 nonRevAmount） */
        private List<BizMethodRow> nonRevItems = List.of();
        /** 全部发生交易的支付方式明细 */
        private List<BizMethodRow> methodItems = List.of();
        /** 会员充值按支付方式明细 */
        private List<BizTopupChannelRow> topupMethods = List.of();
        /** v1.7.0 #7：记账模块是否开通 */
        private boolean ledgerModuleOn;
        /** v1.7.0 #7：当前账号是否具备固定日摊/账本/净结余查看权（店主 / 平台只读 / canSeeBooks） */
        private boolean canSeeBooks;
        /** v1.7.0 #7：当前账号是否可原地编辑固定开销日摊（仅店主非只读且已开记账模块） */
        private boolean canEditFixed;
        /** v1.7.0 #7：区间现金支出合计（分） */
        private long cashExpense;
        /** v1.7.0 #7：区间记账非现金零散开销合计（分；无账本权脱敏为 null） */
        private Long ledgerExpense;
        /** v1.7.0 #7：区间零散支出合计（分；有账本权=现金+记账，无账本权仅含现金） */
        private long manualExpense;
        /** v1.7.0 #7：区间分摊固定开销（分；无账本权脱敏为 null） */
        private Long fixedExpense;
        /** v1.7.0 #7：当前营业日所在月固定开销日摊参考额（分/天；无账本权脱敏为 null） */
        private Long fixedDailyFen;
        /** v1.7.0 #7：区间支付手续费（分；无账本权脱敏为 null） */
        private Long feeExpense;
        /** v1.7.0 #7：区间总支出（分；无账本权脱敏为 null 防反推固定日摊） */
        private Long totalExpense;
        /** v1.7.0 #7：区间净结余 = 营业实收 − 总支出（分；无账本权脱敏为 null） */
        private Long netBalance;
        /** v1.7.0 #7：区间零散支出总笔数 */
        private int expenseItemCount;
        /** v1.7.0 #7：区间零散支出明细列表（无账本权仅返回现金支出） */
        private List<BizExpenseRow> expenseItems = List.of();
    }

    @Data
    public static class BizExpenseRow {
        private Long id;
        /** cash 钱箱现金支出；ledger 记账零散开销 */
        private String source;
        private int category;
        private String categoryKey;
        private String categoryName;
        /** 金额（分） */
        private long amount;
        private String note;
        private String bizDate;
        private LocalDateTime spentAt;
        private String spentByName;
    }

    @Data
    public static class BizMethodRow {
        private Long payMethodId;
        private String name;
        private int legacyMethod;
        private Integer grouponPlatform;
        private boolean countInRev;
        /** 净额（分） */
        private long amount;
        private int payCount;
        private long refundAmount;
    }

    @Data
    public static class BizTopupChannelRow {
        private int method;
        private Long payMethodId;
        private String label;
        private long amount;
        private int count;
    }

    @Data
    public static class GoodsSalesReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        /** sales | output */
        private String mode;
        /** all | single | combo */
        private String itemType;
        /** 当前登录员工是否受 viewCategoryIds 分类权限过滤 */
        private boolean categoryRestricted;
        /** 顶部汇总：全授权范围折前金额（分，跨 all/single/combo/output 恒定） */
        private long totalGrossAmount;
        /** 顶部汇总：全授权范围折后金额（分，跨 all/single/combo/output 恒定） */
        private long totalNetAmount;
        /** 顶部汇总：全授权范围赠送金额（分，跨 all/single/combo/output 恒定） */
        private long totalGiftAmount;
        /** 当前 itemType 筛选范围内折前金额（分） */
        private long filteredGrossAmount;
        /** 当前 itemType 筛选范围内折后金额（分） */
        private long filteredNetAmount;
        /** 当前 itemType 筛选范围内赠送金额（分） */
        private long filteredGiftAmount;
        private long totalSoldQty;
        private long totalGiftQty;
        private long totalCouponQty;
        private long totalQty;
        private List<GoodsCategoryRow> categories = List.of();
        private List<GoodsItemRow> items = List.of();
    }

    @Data
    public static class GoodsCategoryRow {
        private Long id;
        private String name;
        private int itemCount;
        private long soldQty;
        private long giftQty;
        private long couponQty;
        private long totalQty;
        private long grossAmount;
        private long netAmount;
        private long giftAmount;
    }

    @Data
    public static class GoodsItemRow {
        private Long productId;
        private String name;
        private Long categoryId;
        private String categoryName;
        /** 是否套餐（sales 态有效：店内套餐或团购套餐均为 true；output 态恒 false） */
        private boolean combo;
        /** shop | groupon | null */
        private String comboSource;
        /** 1.5.3 #8 商品主单位（优先默认基础规格单位，兜底「份」） */
        private String unitName;
        /** 销售数量（sales 态为售卖份数；output 态为按 unitRatio 换算后的单支数量） */
        private long soldQty;
        /** 赠送数量（手动/活动/例送，不含系统商品券核销） */
        private long giftQty;
        /** 验券数量（团购套餐已核销份数 / 系统商品券核销份数） */
        private long couponQty;
        /** 总数量 = soldQty + giftQty + couponQty */
        private long totalQty;
        /** 折前金额（分） */
        private long grossAmount;
        /** 折后金额（分） */
        private long netAmount;
        /** 赠送金额（分） */
        private long giftAmount;
    }

    @Data
    public static class TableStatusReportVO {
        private String today;
        private String date;
        private String bizPeriodLabel;
        /** 1.5.0 Carbon P0-2：职位开启 hideOrderAmount 或 hideTableCardAmount 时置 true 并归零全部金额 */
        private boolean amountMasked;
        private TableStatusSummary summary = new TableStatusSummary();
        private List<TableStatusAreaRow> areas = List.of();
        private List<TableStatusRow> tables = List.of();
    }

    @Data
    public static class TableStatusSummary {
        /** 1. 桌台消费总金额（分） */
        private long totalConsumeAmount;
        /** 2. 已付款金额（分） */
        private long paidAmount;
        /** 3. 待付款金额（分）= 先结待付 + 后结未付 */
        private long pendingPayAmount;
        /** 4. 后结（后结未付金额，分） */
        private long postpayAmount;
        /** 其中先结未出票待付款金额（分） */
        private long prepayPendingAmount;
        /** 其中签单挂账金额（分） */
        private long creditAmount;
        /** 结清后退款金额（分，已从消费总金额与已付金额中扣除） */
        private long refundedAmount;
        /** 5. 总桌数（启用物理桌数，排除 temp_reopen=1） */
        private int totalTables;
        /** 6. 开台数（当日有消费不同物理桌数） */
        private int openedTables;
        /** 7. 开台率（万分比，如 5000 = 50%） */
        private int openRateBp;
        private String openRateText = "0%";
        /** 8. 翻台数（Σ max(0, 单物理桌有消费主单数 - 1)，排除搭台子单与无消费撤台） */
        private int turnoverCount;
        /** 9. 翻台率（万分比） */
        private int turnoverRateBp;
        private String turnoverRateText = "0%";
    }

    @Data
    public static class TableStatusAreaRow {
        private Long id;
        private String name;
        private TableStatusSummary summary = new TableStatusSummary();
    }

    @Data
    public static class PaidBreakdownRow {
        private String label;
        private int method;
        private Long payMethodId;
        private boolean groupon;
        /** 该渠道净已付金额（分，已扣除同渠道退款） */
        private long amount;
    }

    @Data
    public static class TableStatusRow {
        private Long tableId;
        private String tableNo;
        private Long areaId;
        private String areaName;
        private long totalConsumeAmount;
        private long paidAmount;
        private long pendingPayAmount;
        private long postpayAmount;
        private long prepayPendingAmount;
        private long creditAmount;
        private long refundedAmount;
        /** 当日全部有效订单数（含主单与搭台子单） */
        private int orderCount;
        /** 当日有消费主单轮数（合并同客续点 takeOver） */
        private int mainSittingCount;
        /** 当日翻台次数 = max(0, mainSittingCount - 1) */
        private int turnoverCount;
        /** 当日搭台子单数 */
        private int subOrderCount;
        private int guests;
        /** 1.4.0 #7c：本桌涉及营销名单（无营销为「自来客」） */
        private List<String> staffNames = List.of();
        /** 1.4.0 #7b：本桌涉及点单人名单 */
        private List<String> waiterNames = List.of();
        /** 1.4.0 #7a：本桌各支付方式净已付明细（加总恒等于 paidAmount；验券标「验券已付」） */
        private List<PaidBreakdownRow> paidBreakdown = List.of();
        /** 1.4.0 #7d：当前是否存在未结清在座订单（用于区分混合态桌台「未结」与纯「签单未回」） */
        private boolean hasOpenOrder;
        /** 1.4.0 #7d：当前结清状态（true=本桌全部有效订单均已实结且无未回签单与待付） */
        private boolean settled;
        /** 1.5.0 #2：今日是否当前在座（存在 openKey != null 的有效单；历史日恒为 false） */
        private boolean hasCurrentOpen;
        /** 1.5.0 #2：当前在座开台消费额（分，仅统计当前在座轮次；空台/历史日为 0） */
        private long currentOpenConsumeAmount;
        /** 1.5.0 #2：第 2 层消费账单列表（按每次开台→清台轮次聚合，搭台独立标注，含 6 渠道汇总与第 3 层 batches） */
        private List<TableStatusBillRow> bills = List.of();
        private List<TableStatusOrderRow> orders = List.of();
    }

    /** 1.5.0 #2：第 2 层 — 桌台单次开台→清台消费账单（合并 takeOver 续点，搭台独立标注） */
    @Data
    public static class TableStatusBillRow {
        private String billKey;
        private Long primaryOrderId;
        private List<Long> orderIds = List.of();
        private String orderNo;
        private int turnNo;
        private String tableNo;
        private int subNo;
        private boolean subBill;
        private LocalDateTime openedAt;
        private LocalDateTime clearedAt;
        private boolean onTable;
        private boolean settled;
        private String statusText;
        private List<String> staffNames = List.of();
        private List<String> waiterNames = List.of();
        private int guests;
        private long consumeAmount;
        private long paidAmount;
        private long pendingPayAmount;
        private long postpayAmount;
        private long prepayPendingAmount;
        private long creditAmount;
        private long refundedAmount;
        /** 必齐 6 大支付方式 + 自定义扩展（分）：wechat + alipay + cash + groupon + memberPrincipal + memberGift + other === paidAmount */
        private long wechatAmount;
        private long alipayAmount;
        private long cashAmount;
        /** 验券总额 = grouponAmount + voucherOffAmount */
        private long couponAmount;
        /** 团购券净已付（计入 paidAmount） */
        private long grouponAmount;
        /** 门店代金券实抵（纯优惠抵扣，绝不计入 paidAmount 或实收） */
        private long voucherOffAmount;
        /** 会员本金净扣（计入 paidAmount） */
        private long memberPrincipalAmount;
        /** 会员赠送金额净扣（计入 paidAmount） */
        private long memberGiftAmount;
        /** 自定义支付方式净已付（计入 paidAmount） */
        private long otherAmount;
        private List<PaidBreakdownRow> otherChannels = List.of();
        /** 第 3 层：账单内每次下单订单明细 */
        private List<TableStatusBatchRow> batches = List.of();
    }

    /** 1.5.0 #2：第 3 层 — 账单内单次下单批次明细 */
    @Data
    public static class TableStatusBatchRow {
        private Long batchId;
        private Long orderId;
        private String orderNo;
        private int batchNo;
        private LocalDateTime orderedAt;
        private String orderedByName;
        private boolean selfOrder;
        private boolean prepayPending;
        private long amount;
        /** item_paid | whole_order | unpaid | gift_only | voided */
        private String payMode;
        private String payText;
        private List<PaidBreakdownRow> payChannels = List.of();
        private List<TableStatusOrderItemRow> items = List.of();
    }

    @Data
    public static class TableStatusOrderRow {
        private Long orderId;
        private String orderNo;
        private String tableNo;
        /** 0=主单，>0=搭台子单序号 */
        private int subNo;
        private LocalDateTime openedAt;
        private LocalDateTime closedAt;
        /** 0=在座未结，1=已结清 */
        private int status;
        private String statusText;
        private String staffName;
        /** 1.4.0 #7b：该单所有非取消轮次点单人名单 */
        private List<String> waiterNames = List.of();
        /** 1.4.0 #7a：该单各支付方式净已付明细（加总恒等于 paidAmount；验券标「验券已付」） */
        private List<PaidBreakdownRow> paidBreakdown = List.of();
        private long consumeAmount;
        private long paidAmount;
        private long pendingPayAmount;
        private long postpayAmount;
        private long prepayPendingAmount;
        private long creditAmount;
        private long refundedAmount;
        private String payText;
        private List<TableStatusOrderItemRow> items = List.of();
    }

    @Data
    public static class TableStatusOrderItemRow {
        private String name;
        private int quantity;
        private long amount;
        private boolean gifted;
        private boolean voided;
        private boolean prepayPending;
        private boolean combo;
    }

    // ---------- #7 服务员业绩表 VO ----------

    @Data
    public static class WaiterPerfReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private boolean deptRestricted;
        private boolean perfModuleOn;
        /** 是否有权查看提成（canSeeBooks && perfModuleOn）；false 时提成相关字段与阶梯规则一律置空脱敏 */
        private boolean showCommission;
        private List<BarCommissionRuleDO.WaiterTier> tiers = List.of();
        private WaiterPerfRow total = new WaiterPerfRow();
        private List<WaiterPerfRow> list = List.of();
        private List<WaiterTeamRow> teams = List.of();
        private List<WaiterZeroRow> zeroList = List.of();
    }

    @Data
    public static class WaiterPerfRow {
        private Long staffId;
        private String staffName;
        private boolean owner;
        private String staffNo;
        private Long deptId;
        private String deptName;
        private String deptPath;
        private int orderCount;
        private int itemCount;
        /** 销售总金额（分）= 计提业绩 + 不计提业绩 */
        private long amount;
        /** 有效计提业绩（分） */
        private long commissionableAmount;
        /** 不计提业绩（分） */
        private long nonCommissionableAmount;
        /** 命中阶梯提成比例（万分比）；无提成权限时为 null */
        private Integer matchedTierRateBp = 0;
        /** 阶梯业绩提成（分）；无提成权限时为 null */
        private Long tierCommission = 0L;
        /** 单品固定提成（分）；无提成权限时为 null */
        private Long fixedCommission = 0L;
        /** 总提成 = 业绩提成 + 固定提成（分）；无提成权限时为 null */
        private Long totalCommission = 0L;
    }

    @Data
    public static class WaiterTeamRow {
        private Long deptId;
        private String deptName;
        private String fullPath;
        private Long parentId;
        private int depth;
        private int activeCount;
        private int zeroCount;
        private int memberCount;
        private int orderCount;
        private int itemCount;
        private long amount;
        private long commissionableAmount;
        private long nonCommissionableAmount;
        private Long tierCommission;
        private Long fixedCommission;
        private Long totalCommission;
        private List<WaiterPerfRow> members = List.of();
        private List<WaiterZeroRow> zeroMembers = List.of();
    }

    @Data
    public static class WaiterZeroRow {
        private Long staffId;
        private String staffName;
        private String staffNo;
        private Long deptId;
        private String deptName;
        private String deptPath;
    }

    @Data
    public static class WaiterPerfDetailVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private boolean perfModuleOn;
        private boolean showCommission;
        private WaiterPerfRow staff = new WaiterPerfRow();
        private List<WaiterDetailTableRow> tables = List.of();
    }

    @Data
    public static class WaiterDetailTableRow {
        private String tableNo;
        private int orderCount;
        private int itemCount;
        private long amount;
        private long commissionableAmount;
        private long nonCommissionableAmount;
        private Long fixedCommission;
        private List<WaiterDetailItemRow> items = List.of();
    }

    @Data
    public static class WaiterDetailItemRow {
        private Long orderId;
        private String orderNo;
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
        private boolean commissionable;
        private boolean itemCommissionable;
        private boolean k1Deducted;
        /** 计提 / 部分计提 / 支付扣减不计提 / 不计提 */
        private String commTag;
        private Long unitFixedCommission;
        private Long fixedCommission;
    }

    // ---------- #8 赠送报表 VO ----------

    @Data
    public static class GiftReportVO {
        private String today;
        private String fromDate;
        private String toDate;
        private String bizPeriodLabel;
        private boolean deptRestricted;
        private long totalGiftAmount;
        private int totalGiftQty;
        private int staffCount;
        private int tableCount;
        private List<GiftStaffRow> list = List.of();
    }

    @Data
    public static class GiftStaffRow {
        private Long staffId;
        private String staffName;
        private boolean owner;
        private String staffNo;
        private Long deptId;
        private String deptName;
        /** 月度赠送限额（分）；null 表示不限 */
        private Integer monthlyGiftCap;
        private int totalGiftQty;
        private long totalGiftAmount;
        private int tableCount;
        private List<GiftTableCardRow> tables = List.of();
    }

    @Data
    public static class GiftTableCardRow {
        private String tableNo;
        private int giftQty;
        private long giftAmount;
        private int orderCount;
        /** 该桌对应订单的总买单消费（分） */
        private long tableConsumeAmount;
        /** 买单消费为 0 时为 true（前端显示「全赠送」防除零） */
        private boolean fullGift;
        /** 赠送占比（万分比，如 2000 = 20%）；全赠送时为 null */
        private Integer giftRatioBp;
        /** 格式化文案：如 "20%" 或 "全赠送" */
        private String giftRatioText;
        private List<GiftDetailItemRow> giftItems = List.of();
        /** 该桌完整消费订单明细，供「查看消费」切换展示 */
        private List<TableStatusOrderRow> orders = List.of();
    }

    @Data
    public static class GiftDetailItemRow {
        private Long adjustId;
        private Long orderId;
        private String orderNo;
        private String productName;
        private int quantity;
        private long amount;
        private String reason;
        private boolean overGiftApproved;
        private LocalDateTime operatedAt;
    }

}
