package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import cn.iocoder.yudao.module.bar.service.BarMemberHook.TopupPerf;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 销售业绩排行（0.6.4，2026-12-11 老板定稿的新口径；界面是母本里的 openV63TeamModal、renderV63RankExpanded）。只读，不改任何东西。
 *
 * 一段营业日里每个人的：
 * - 实收业绩 amount：就是 BarStatsService.performance 的那个数（看板 pulse 上的排行也是它，所以两边一定对得上）——
 *   非扣卡的酒水实收（照旧记在点单人名下：桌上有负责员工就是他，没有就是下单的人）+ 会员充值的本金（撤回的减掉）；
 *   会员卡扣卡的那一截不算（BarShareService 开头第四部分）。
 * - 销售业绩 salesAmount：折前的出品原价（收钱的份数 × 单价，加上送出去的那几份的原价），扣卡的那一截同样按比例剔掉，再加充值的本金。
 *   结清的加、反结账的减；结清之后的退款不减（退的是钱，酒是卖出去了的）。
 * - 笔数 orderCount：结清的单数（他的酒全是扣卡付的那一张不算）+ 充值的笔数，反结账、撤回的减。
 * - 订了几桌 bookedTables：预订的是这一段里的日子、负责员工是他的预订（退了定金释台的不算）。
 *   （送了几份读的是单上现在的样子，不是结清时的快照：已知的，见 ordersOf 里的说明。）
 * - 明细 bills：一张结清的单一条（kind order）；单上有会员卡扣的，扣卡那一截另出一条（kind member_spend，不计业绩），
 *   整张都是扣卡付的就只有 member_spend 那一条；桌台内充卡并到同一个人、同一桌、同一个营业日的那张单上（并不上的自己一条 kind topup）；
 *   无桌散充合成一条"吧台"，排在最后。新的在前，每人最多 {@link #BILL_LIMIT} 条。
 *   明细是给人看"钱是哪来的"：这一段里结清又反结账的单不列（两条抵掉了）；这一段里充了又撤的不列；
 *   退款只在它扣的那张单也在这一段里时，体现在那一条上。跨了天的反结账、退款、撤回只体现在上面几个合计里，所以明细加起来不一定等于合计。
 *
 * 钱都是查库现算的。业绩怎么摊只在 BarShareService，提成只在 BarPerfService（这里只调它们，自己不摊、不算提成）。
 * "每人卖了多少"是业绩和提成模块里的：没开通的店，每个人那一栏是空的（跟看板、老板工作台一样），只回订台数。
 * 提成要"看账和提成"才看得到，没有就是空（跟业绩排行 /bar/perf/board 一个规矩）。
 */
@Service
public class BarTeamRankService {

    /** 每个人的明细最多回几条 */
    public static final int BILL_LIMIT = 30;
    /** 无桌散充那一条的"桌号" */
    public static final String COUNTER = "吧台";

    public static final String KIND_ORDER = "order";
    public static final String KIND_TOPUP = "topup";
    public static final String KIND_MEMBER_SPEND = "member_spend";

    @Resource
    private BarStatsService statsService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarPerfService perfService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarReservationService reservationService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarRefundMapper refundMapper;

    /** 一段营业日里（两头都含）的销售业绩排行 */
    public Rank rank(DateRange range) {
        Rank out = new Rank();
        out.setFrom(range.from());
        out.setTo(range.to());
        // 1.4.0 #6a（K2）：今日总订台 = 统计区间内营销实际带台开台桌数（预订到店 + 现场选营销开台） + 未到店锁定预订，按 reservation.orderId 与 (tableId, sitId) 严格去重
        Map<Long, Integer> booked = new HashMap<>();
        List<BarReservationDO> reservations = reservationService.bookedOf(range.from(), range.to());
        LocalDateTime fromTime = range.from().atTime(BarBizDayService.CUT_HOUR, 0);
        LocalDateTime toTime = range.to().plusDays(1).atTime(BarBizDayService.CUT_HOUR, 0);
        List<BarOrderDO> openedOrders = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .ge(BarOrderDO::getOpenedAt, fromTime)
                .lt(BarOrderDO::getOpenedAt, toTime)
                .gt(BarOrderDO::getTableId, BarOrderDO.QUICK_TABLE_ID)
                .ne(BarOrderDO::getStatus, BarOrderDO.STATUS_CANCELED)
                .orderByAsc(BarOrderDO::getId));
        Set<Long> forfeitOrderIds = new HashSet<>();
        for (BarReservationDO r : reservations) {
            if (Integer.valueOf(BarReservationDO.STATUS_FORFEITED).equals(r.getStatus()) && r.getOrderId() != null) {
                forfeitOrderIds.add(r.getOrderId());
            }
        }
        // 1.4.0 #6a（Carbon P1-5）：补充按开台订单 ID 查跨日提前爽约没收单，避免今日没收明日预订漏排
        if (!openedOrders.isEmpty()) {
            forfeitOrderIds.addAll(reservationService.forfeitOrderIds(
                    openedOrders.stream().map(BarOrderDO::getId).toList()));
        }
        Map<Long, BarOrderDO> openedById = new HashMap<>(openedOrders.size() * 2);
        // 1.4.0 #6a（Carbon P1-5）：已结留桌续点（takeOver：old.nextOrderId = new.id，且两者 sitId 均为 null）归并同一落座根单，防双计订台
        Map<Long, Long> takeOverParent = new HashMap<>();
        for (BarOrderDO o : openedOrders) {
            openedById.put(o.getId(), o);
            if (o.getNextOrderId() != null) {
                takeOverParent.put(o.getNextOrderId(), o.getId());
            }
        }
        Set<Long> countedOrderIds = new HashSet<>();
        Set<Long> arrivedOrderIds = new HashSet<>();
        Set<String> countedTableSits = new HashSet<>();
        int totalBooked = 0;
        for (BarOrderDO o : openedOrders) {
            if (forfeitOrderIds.contains(o.getId())) {
                continue;
            }
            // 先把所有真实到店（非爽约/非取消）订单记入 arrivedOrderIds，防止到店后改回「自来客」在循环 2 回退误计给原预订营销
            arrivedOrderIds.add(o.getId());
            if (o.getStaffId() == null) {
                continue;
            }
            Long rootId = o.getId();
            int guard = 0;
            while (takeOverParent.containsKey(rootId) && guard++ < 64) {
                rootId = takeOverParent.get(rootId);
            }
            BarOrderDO rootOrder = openedById.getOrDefault(rootId, o);
            Long effSitId = o.getSitId() != null ? o.getSitId() : rootOrder.getSitId();
            String sitKey = effSitId != null ? (o.getTableId() + ":" + effSitId) : ("ord:" + rootId);
            countedOrderIds.add(o.getId());
            if (countedTableSits.add(sitKey)) {
                totalBooked++;
                booked.merge(o.getStaffId(), 1, Integer::sum);
            }
        }
        Set<Long> missingResOrderIds = new HashSet<>();
        for (BarReservationDO r : reservations) {
            if (Integer.valueOf(BarReservationDO.STATUS_FORFEITED).equals(r.getStatus())
                    || Integer.valueOf(BarReservationDO.STATUS_REFUNDED).equals(r.getStatus())) {
                continue;
            }
            if (r.getOrderId() != null && !openedById.containsKey(r.getOrderId())) {
                missingResOrderIds.add(r.getOrderId());
            }
        }
        Map<Long, BarOrderDO> extraOrders = missingResOrderIds.isEmpty() ? Map.of()
                : orderMapper.selectBatchIds(missingResOrderIds).stream()
                .collect(java.util.stream.Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
        for (BarReservationDO r : reservations) {
            // 1.4.0 #6a（Helium P1-1 / Carbon P1-5）：爽约没收定金单与已退订一律不计订台
            if (Integer.valueOf(BarReservationDO.STATUS_FORFEITED).equals(r.getStatus())
                    || Integer.valueOf(BarReservationDO.STATUS_REFUNDED).equals(r.getStatus())) {
                continue;
            }
            Long oid = r.getOrderId();
            if (oid != null) {
                if (countedOrderIds.contains(oid) || arrivedOrderIds.contains(oid)) {
                    continue;
                }
                BarOrderDO ord = openedById.getOrDefault(oid, extraOrders.get(oid));
                if (ord != null && Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(ord.getStatus())) {
                    continue;
                }
                // 已到店订单严格以订单当前营销归属为准；若已被改回自来客（staffId == null），不再回退计原预订营销
                if (ord != null && ord.getStaffId() == null) {
                    continue;
                }
                if (ord != null && ord.getTableId() != null && ord.getSitId() != null) {
                    String sitKey = ord.getTableId() + ":" + ord.getSitId();
                    if (!countedTableSits.add(sitKey)) {
                        continue;
                    }
                }
                countedOrderIds.add(oid);
                totalBooked++;
                Long staffId = (ord != null && ord.getStaffId() != null) ? ord.getStaffId() : r.getStaffId();
                if (staffId != null) {
                    booked.merge(staffId, 1, Integer::sum);
                }
            } else if (Integer.valueOf(BarReservationDO.STATUS_LOCKED).equals(r.getStatus())) {
                totalBooked++;
                if (r.getStaffId() != null) {
                    booked.merge(r.getStaffId(), 1, Integer::sum);
                }
            }
        }
        out.setBookedTables(totalBooked);
        if (!moduleService.isOn(BarModules.PERF)) {
            return out;
        }
        boolean showCommission = permService.current().isCanSeeBooks();

        // 这一段里的结清和反结账、结清之后的退款、会员充值和撤回：跟 BarStatsService.performance 取的是同一批
        List<BarOrderSettleDO> settles = settleService.listByDates(range);
        List<BarRefundDO> refunds = statsService.afterSettleRefunds(range);
        List<TopupPerf> topups = statsService.topupsOf(range);
        Map<Long, BarStatsService.Perf> perf = statsService.performance(range);
        // 0.9.3 每人的计提商品金额、不计提商品金额（P计、P不）；有提成权限的再取提成表（有效业绩的提成、充值提成）
        Map<Long, int[]> commSplit = statsService.commissionSplit(range);
        BarPerfService.Sheet sheet = showCommission ? perfService.sheet(range) : null;

        // 这一段里结清又反结账的那几条不列明细（两条抵掉了）
        Set<Long> reversedHere = new HashSet<>();
        settles.stream().filter(BarSettleService::isReopen).map(BarOrderSettleDO::getRefId).filter(Objects::nonNull).forEach(reversedHere::add);
        List<BarOrderSettleDO> shown = settles.stream()
                .filter(s -> BarSettleService.isSettle(s) && !reversedHere.contains(s.getId())).toList();

        Orders orders = ordersOf(settles);
        Map<Long, BarPerfService.RowPay> pays = showCommission ? perfService.rowPays(shown) : Map.of();
        Map<Long, Integer> topupPay = showCommission ? perfService.topupCommissions(topups) : Map.of();
        Map<Long, List<BarStatsService.RefundCut>> cuts = new HashMap<>();
        statsService.refundCuts(refunds).values().forEach(c -> cuts.computeIfAbsent(c.settle().getId(), k -> new ArrayList<>()).add(c));

        // 每个人的销售业绩（折前）：结清的加、反结账的减
        Map<Long, Integer> sales = new HashMap<>();
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            BarShareService.Split split = BarShareService.split(s);
            for (Long userId : usersOf(split, orders.gifts(s.getOrderId()))) {
                sales.merge(userId, sign * salesOf(s, split, userId, orders.gifts(s.getOrderId())), Integer::sum);
            }
        }
        topups.forEach(t -> {
            if (t.staffId() != null) {
                sales.merge(t.staffId(), t.principal(), Integer::sum);
            }
        });

        // 每个人的明细（1.4.0 #6b K2：保留 SELF_ORDER=0L 作为「自来客」独立行明细，无提成）
        Map<Long, List<Bill>> bills = new HashMap<>();
        for (BarOrderSettleDO s : shown) {
            BarShareService.Split split = BarShareService.split(s);
            for (Long userId : usersOf(split, orders.gifts(s.getOrderId()))) {
                boolean isWalkIn = Objects.equals(userId, BarShareService.SELF_ORDER);
                bills.computeIfAbsent(userId, k -> new ArrayList<>())
                        .addAll(billsOf(s, split, userId, orders, isWalkIn ? null : pays.get(s.getId()), cuts.get(s.getId()), showCommission));
            }
        }
        addTopups(bills, topups, topupPay, showCommission);

        // 列谁：这一段里有业绩、有明细或者订了台的人；1.4.0 #6b（K2）保留 SELF_ORDER (0L) 作为「自来客」独立行（无提成、排末尾、计入总额）
        Set<Long> users = new TreeSet<>();
        users.addAll(perf.keySet());
        users.addAll(sales.keySet());
        users.addAll(bills.keySet());
        users.addAll(booked.keySet());
        List<Staff> staff = new ArrayList<>();
        for (Long userId : users) {
            boolean isWalkIn = Objects.equals(userId, BarShareService.SELF_ORDER);
            BarStatsService.Perf p = perf.getOrDefault(userId, new BarStatsService.Perf());
            List<Bill> mine = bills.getOrDefault(userId, List.of());
            int booking = booked.getOrDefault(userId, 0);
            int sold = sales.getOrDefault(userId, 0);
            if (p.getAmount() == 0 && p.getOrderCount() == 0 && sold == 0 && booking == 0 && mine.isEmpty()) {
                continue;
            }
            Staff st = new Staff();
            st.setUserId(userId);
            st.setName(isWalkIn ? "自来客" : staffNameService.getNickname(userId));
            st.setAmount(p.getAmount());
            st.setSalesAmount(sold);
            st.setOrderCount(p.getOrderCount());
            st.setTopupAmount(p.getTopupAmount());
            // 0.9.3 五项（交接单 #12）：有效业绩 = 业绩 − 充值；扣减 = 计提金额 − 有效业绩（所以 有效 = 计提 − 扣减 恒成立）
            int[] cs = commSplit.getOrDefault(userId, new int[2]);
            int effective = p.getAmount() - p.getTopupAmount();
            st.setCommissionableAmount(cs[0]);
            st.setNonCommissionableAmount(cs[1]);
            // 0.9.4 #4 销售金额 = 计提 + 不计提，不含充值
            st.setOrderSalesAmount(cs[0] + cs[1]);
            st.setEffectiveAmount(effective);
            st.setDeductAmount(cs[0] - effective);
            if (sheet != null) {
                if (isWalkIn) {
                    st.setTopupCommission(0);
                    st.setEffectiveCommission(0);
                } else {
                    BarPerfService.Line line = sheet.of(userId);
                    st.setTopupCommission(line.getTopupCommission());
                    st.setEffectiveCommission(line.getCommission() - line.getTopupCommission());
                }
            }
            st.setBookedTables(booking);
            st.setBills(sorted(mine));
            staff.add(st);
        }
        // 0.9.4 #4 & 1.4.0 #6b：真实员工按有效业绩降序排（同额按充值业绩、再按人），「自来客」(0L) 排末尾不抢占真实员工排名位
        staff.sort(Comparator.comparing((Staff s) -> Objects.equals(s.getUserId(), BarShareService.SELF_ORDER))
                .thenComparing(Comparator.comparingInt(Staff::getEffectiveAmount).reversed())
                .thenComparing(Comparator.comparingInt(Staff::getTopupAmount).reversed())
                .thenComparing(Staff::getUserId));
        out.setStaff(staff);
        out.setTotalAmount(staff.stream().mapToInt(Staff::getAmount).sum());
        out.setTotalSales(staff.stream().mapToInt(Staff::getSalesAmount).sum());
        out.setTotalEffective(staff.stream().mapToInt(Staff::getEffectiveAmount).sum());
        out.setTotalOrderSales(staff.stream().mapToInt(Staff::getOrderSalesAmount).sum());
        return out;
    }

    // ========== 一张结清的单 ==========

    /**
     * 一条结清记录里，记在这个人名下的那一部分变成明细：非扣卡的一条（order），会员卡扣的另一条（member_spend）。
     * pay 是这条记录每一行的提成（看不了提成时是空），cuts 是这一段里从这条记录上扣的退款（按先后）
     */
    private List<Bill> billsOf(BarOrderSettleDO s, BarShareService.Split split, long userId, Orders orders,
                               BarPerfService.RowPay pay, List<BarStatsService.RefundCut> cuts, boolean showCommission) {
        List<BarShareService.ItemShare> rows = split.linesOf(userId).stream()
                .filter(x -> x.chargeQty() > 0 || x.share() > 0).toList();
        List<BarOrderItemDO> gifts = orders.gifts(s.getOrderId()).stream().filter(g -> ownerOf(g) == userId).toList();
        // 这一段里的退款从每一行的业绩里扣了多少、之前之后各累计扣了多少（提成按行扣回用）
        Map<Long, Integer> before = Map.of(), after = Map.of();
        if (cuts != null && !cuts.isEmpty()) {
            BarStatsService.RefundCut first = cuts.get(0), last = cuts.get(cuts.size() - 1);
            before = first.replay().perfCumulativeBefore(first.refund().getId());
            after = last.replay().perfCumulativeAfter(last.refund().getId());
        }
        int card = 0, perfSum = 0, basePerfSum = 0, thresholdDeduct = 0, refunded = 0, sold = 0, commission = 0;
        List<Item> orderItems = new ArrayList<>();
        List<Item> cardItems = new ArrayList<>();
        for (BarShareService.ItemShare x : rows) {
            int rowPerf = split.perfOf(x.key());
            int rowBasePerf = split.basePerfOf(x.key());
            int rowCard = split.cardOf(x.key());
            int rowThrDed = Math.max(0, rowBasePerf - rowPerf);
            int cutBefore = before.getOrDefault(x.key(), 0), cutAfter = after.getOrDefault(x.key(), 0);
            int back = cutAfter - cutBefore;
            if (rowCard > 0) {
                Item it = item(nameOf(x), x.chargeQty(), 0, part(x.amount(), rowCard, x.share()), showCommission ? 0 : null, false, "");
                it.setCardPaid(rowCard);
                it.setCommissionable(x.commissionable());
                cardItems.add(it);
                card += rowCard;
            }
            if (rowCard > 0 && rowBasePerf <= 0) {
                // 这一行全是会员卡扣的：只在扣卡那一条里
                continue;
            }
            int rowSales = part(x.amount(), rowBasePerf, x.share());
            Integer rowPay = null;
            if (showCommission) {
                rowPay = pay == null ? 0 : pay.commission(x.key()) - (pay.claw(x.key(), cutAfter) - pay.claw(x.key(), cutBefore));
                commission += rowPay;
            }
            Item row = item(nameOf(x), x.chargeQty(), rowPerf - back, rowSales, rowPay, false, "");
            row.setCommissionable(x.commissionable());
            orderItems.add(row);
            perfSum += rowPerf;
            basePerfSum += rowBasePerf;
            thresholdDeduct += rowThrDed;
            refunded += back;
            sold += rowSales;
        }
        // 送出去的那几份：原价算进销售业绩（单上有扣卡的，跟着整张单的比例剔）
        int giftValue = 0;
        for (BarOrderItemDO g : gifts) {
            int value = part(Math.multiplyExact(nz(g.getUnitPrice()), nz(g.getGiftQuantity())), nz(s.getPayAmount()) - split.deduct(), nz(s.getPayAmount()));
            giftValue += value;
            Item gi = item(g.getProductName(), nz(g.getGiftQuantity()), 0, value, showCommission ? 0 : null, false, "赠");
            gi.setCommissionable(false);
            orderItems.add(gi);
        }
        List<Bill> out = new ArrayList<>();
        boolean allCard = card > 0 && basePerfSum <= 0;
        if (!allCard && !(rows.isEmpty() && gifts.isEmpty())) {
            Bill b = bill(KIND_ORDER, s);
            b.setPayText(orders.payText(s.getOrderId()));
            b.setSelfOrder(orders.selfOrder(s.getOrderId()));
            b.setAmount(perfSum - refunded);
            b.setSalesAmount(sold + giftValue);
            b.setCommission(showCommission ? commission : null);
            b.setItems(orderItems);
            b.setPayMethods(payMethodsOf(s, orders, false));
            // 说明：送了多少、优惠了多少、满额门槛扣了多少、退了多少、另有多少是扣卡的（充卡那一段在并充值时加在最前面）
            List<String> notes = new ArrayList<>();
            if (giftValue > 0) {
                notes.add("赠酒 " + yuan(-giftValue));
            }
            if (sold - basePerfSum > 0) {
                notes.add("优惠 " + yuan(-(sold - basePerfSum)));
            }
            if (thresholdDeduct > 0 && split.mktThreshold() > 0) {
                notes.add("满 " + yuan(split.mktThreshold()) + " 起算扣减 " + yuan(-thresholdDeduct));
            }
            if (refunded != 0) {
                notes.add("退款 " + yuan(-refunded));
            }
            if (card > 0) {
                notes.add("另有会员卡扣款 " + yuan(card) + " 不计业绩");
            }
            b.setNote(String.join(" · ", notes));
            out.add(b);
        }
        if (card > 0) {
            Bill b = bill(KIND_MEMBER_SPEND, s);
            b.setPayText("会员卡扣款");
            b.setSelfOrder(false);
            b.setCardPaid(card);
            b.setCommission(showCommission ? 0 : null);
            b.setItems(cardItems);
            b.setPayMethods(payMethodsOf(s, orders, true));
            b.setNote("会员卡消费不计业绩（充卡时已计）");
            out.add(b);
        }
        return out;
    }

    /** 一个人在这条结清记录里的销售业绩（折前）：他那几行的金额加上他送出去的那几份的原价，扣卡的那一截按比例剔掉 */
    private static int salesOf(BarOrderSettleDO s, BarShareService.Split split, long userId, List<BarOrderItemDO> gifts) {
        int sum = 0;
        for (BarShareService.ItemShare x : split.linesOf(userId)) {
            sum += part(x.amount(), split.basePerfOf(x.key()), x.share());
        }
        for (BarOrderItemDO g : gifts) {
            if (ownerOf(g) == userId) {
                sum += part(Math.multiplyExact(nz(g.getUnitPrice()), nz(g.getGiftQuantity())), nz(s.getPayAmount()) - split.deduct(), nz(s.getPayAmount()));
            }
        }
        return sum;
    }

    /** 这条结清记录里有谁：有酒记在名下的人，加上送过酒的人 */
    private static Set<Long> usersOf(BarShareService.Split split, List<BarOrderItemDO> gifts) {
        Set<Long> users = new TreeSet<>(split.byUser().keySet());
        split.items().forEach(x -> users.add(x.userId()));
        gifts.forEach(g -> users.add(ownerOf(g)));
        return users;
    }

    /** value 里算数的那几成：value × 算数的 ÷ 全部，四舍五入。全部是 0（没收钱的）或者没剔过的，原样 */
    private static int part(int value, int counted, int whole) {
        if (whole <= 0 || counted >= whole) {
            return value;
        }
        long v = (long) value * Math.max(counted, 0);
        return (int) ((2 * v + whole) / (2L * whole));
    }

    // ========== 会员充值 ==========

    /**
     * 把充值并进明细：桌台内充卡并到同一个人、同一桌、同一个营业日的那张单上（并不上的，同一桌同一天的合成一条 topup）；
     * 无桌散充合成一条"吧台"。这一段里充了又撤的那一对不列；撤的是这一段之前充的，自己单出一条 topup
     * （金额、提成是负数，那一行叫"撤回充卡（称呼 尾号）"），不并进消费单、不跟别的充值合
     */
    private void addTopups(Map<Long, List<Bill>> bills, List<TopupPerf> topups, Map<Long, Integer> pays, boolean showCommission) {
        Set<Long> here = new HashSet<>();
        topups.forEach(t -> here.add(t.txnId()));
        Set<Long> undoneHere = new HashSet<>();
        topups.stream().filter(t -> t.undo() && t.refTxnId() != null && here.contains(t.refTxnId())).forEach(t -> undoneHere.add(t.refTxnId()));
        // 并不上单的：键是 人 | 桌号 | 营业日（无桌散充的桌号是空）
        Map<String, Bill> loose = new LinkedHashMap<>();
        for (TopupPerf t : topups) {
            if (t.staffId() == null || undoneHere.contains(t.txnId()) || (t.undo() && t.refTxnId() != null && here.contains(t.refTxnId()))) {
                continue;
            }
            Integer pay = showCommission ? pays.getOrDefault(t.txnId(), 0) : null;
            Item it = item(BarPerfService.topupName(t), 1, t.principal(), t.principal(), pay, true, "充卡");
            List<Bill> mine = bills.computeIfAbsent(t.staffId(), k -> new ArrayList<>());
            Bill target = null;
            // 撤回的不并进消费单（Gemini 0.6.4 验收 P1-3）：撤的是以前充的，并进去会塞到今天同一桌别人的单里
            if (t.tableNo() != null && !t.undo()) {
                for (Bill b : mine) {
                    if (KIND_ORDER.equals(b.getKind()) && t.tableNo().equals(b.getTableNo()) && Objects.equals(t.bizDate(), b.bizDate)
                            && (target == null || later(b.getAt(), target.getAt()))) {
                        target = b;
                    }
                }
            }
            if (target == null) {
                // 撤回的一笔自己一条（金额、提成是负数），不跟别的充值合在一起
                String key = t.staffId() + "|" + (t.tableNo() == null ? "" : t.tableNo()) + "|" + (t.tableNo() == null ? "" : t.bizDate())
                        + (t.undo() ? "|undo" + t.txnId() : "");
                target = loose.get(key);
                if (target == null) {
                    target = new Bill();
                    target.setKind(KIND_TOPUP);
                    target.setTableNo(t.tableNo() == null ? COUNTER : t.tableNo());
                    target.counter = t.tableNo() == null;
                    target.bizDate = t.bizDate();
                    target.setSelfOrder(false);
                    target.setCommission(showCommission ? 0 : null);
                    target.setNote("");
                    target.setItems(new ArrayList<>());
                    target.setPayMethods(new ArrayList<>());
                    loose.put(key, target);
                    mine.add(target);
                }
                if (target.getAt() == null || later(t.at(), target.getAt())) {
                    target.setAt(t.at());
                }
                target.methods.add(t.payMethod());
                target.setPayText(payText(target.methods));
            }
            // 充卡那一行排在这一条的最前面（几笔充值按先后）
            int at = 0;
            while (at < target.getItems().size() && Boolean.TRUE.equals(target.getItems().get(at).getTopup())) {
                at++;
            }
            target.getItems().add(at, it);
            addPay(target.getPayMethods(), t.payMethod(), "充值·", t.principal(), false);
            target.setAmount(target.getAmount() + t.principal());
            target.setSalesAmount(target.getSalesAmount() + t.principal());
            target.setTopupAmount(target.getTopupAmount() + t.principal());
            if (showCommission) {
                target.setCommission(target.getCommission() + pay);
            }
        }
        // 并了充值的单：说明最前面加一段"含本桌充卡 ¥1,200"
        bills.values().forEach(list -> list.forEach(b -> {
            if (KIND_ORDER.equals(b.getKind()) && b.getTopupAmount() != 0) {
                String head = "含本桌充卡 " + yuan(b.getTopupAmount());
                b.setNote(b.getNote() == null || b.getNote().isEmpty() ? head : head + " · " + b.getNote());
            }
        }));
    }

    // ========== 单上的东西：怎么收的钱、送了什么、是不是客人自己点的 ==========

    /** 这几条结清记录的单子上：到账的收款、送出去的酒、有没有客人扫码自己点的那几轮。一次查齐 */
    private Orders ordersOf(List<BarOrderSettleDO> settles) {
        Orders o = new Orders();
        Set<Long> ids = new HashSet<>();
        settles.forEach(s -> ids.add(s.getOrderId()));
        if (ids.isEmpty()) {
            return o;
        }
        paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .in(BarPaymentDO::getOrderId, ids).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .orderByAsc(BarPaymentDO::getId))
                .forEach(p -> {
                    if (!Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod())) {
                        o.methods.computeIfAbsent(p.getOrderId(), k -> new LinkedHashSet<>()).add(p.getMethod());
                        // 0.9.4 #4：每种方式实收多少（下面再减掉退款）
                        o.paid.computeIfAbsent(p.getOrderId(), k -> new LinkedHashMap<>()).merge(p.getMethod(), nz(p.getAmount()), Integer::sum);
                    }
                });
        refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>().in(BarRefundDO::getOrderId, ids))
                .forEach(r -> {
                    if (r.getMethod() != null && r.getMethod() != BarPaymentDO.METHOD_MEMBER) {
                        o.paid.computeIfAbsent(r.getOrderId(), k -> new LinkedHashMap<>()).merge(r.getMethod(), -nz(r.getAmount()), Integer::sum);
                    }
                });
        itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getOrderId, ids).gt(BarOrderItemDO::getGiftQuantity, 0)
                        // 0.6.7 开台例送的那一行不算谁送的（店里的规则送的，单价 0），不进销售业绩的明细
                        .eq(BarOrderItemDO::getOpenGift, false)
                        .orderByAsc(BarOrderItemDO::getId))
                .forEach(i -> {
                    // 已知的（Gemini 0.6.4 验收登记的 P2，这一版不改）：送了几份读的是单上现在的样子，不是结清那一刻的快照。
                    // 历史的单后来被反结账、增删了赠送，那一天的销售业绩（折前）会跟着现在的样子变；实收业绩走结清快照，不受影响。
                    // 以后要严格审计，再把赠送的份数记进结清记录（BarOrderSettleDO.Item）。
                    // 套餐里的杯不带钱，不算送
                    if (BarOrderItemDO.kindOf(i.getKind()) != BarOrderItemDO.KIND_IN_SET) {
                        o.gifts.computeIfAbsent(i.getOrderId(), k -> new ArrayList<>()).add(i);
                    }
                });
        batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .in(BarOrderBatchDO::getOrderId, ids).eq(BarOrderBatchDO::getSelfOrder, true))
                .forEach(b -> o.self.add(b.getOrderId()));
        return o;
    }

    private static final class Orders {
        final Map<Long, Set<Integer>> methods = new HashMap<>();
        /** 0.9.4 每张单每种方式（不含会员卡）收到的净额：到账的减退掉的 */
        final Map<Long, Map<Integer, Integer>> paid = new HashMap<>();
        final Map<Long, List<BarOrderItemDO>> gifts = new HashMap<>();
        final Set<Long> self = new HashSet<>();

        List<BarOrderItemDO> gifts(Long orderId) {
            return gifts.getOrDefault(orderId, List.of());
        }

        boolean selfOrder(Long orderId) {
            return self.contains(orderId);
        }

        /** 这张单非扣卡的钱是怎么收的 */
        String payText(Long orderId) {
            return BarTeamRankService.payText(methods.getOrDefault(orderId, Set.of()));
        }
    }

    /** 收款方式的中文：一种就写它，几种写"混合支付"，没收过钱是空串 */
    static String payText(Collection<Integer> methods) {
        Set<Integer> distinct = new LinkedHashSet<>();
        methods.forEach(m -> {
            if (m != null) {
                distinct.add(m);
            }
        });
        if (distinct.isEmpty()) {
            return "";
        }
        if (distinct.size() > 1) {
            return "混合支付";
        }
        return switch (distinct.iterator().next()) {
            case BarPaymentDO.METHOD_WECHAT -> "微信";
            case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
            case BarPaymentDO.METHOD_CASH -> "现金";
            // 界面上叫"团购券"不叫"团购核销"（用户 2026-12-01 定：系统只记下这张券、不去平台核销，见 BarPayService 开头）
            case BarPaymentDO.METHOD_GROUPON -> "团购券";
            case BarPaymentDO.METHOD_MEMBER -> "会员卡扣款";
            default -> "";
        };
    }

    // ========== 小工具 ==========

    /** 新的在前；"吧台"那一条排最后；最多 {@link #BILL_LIMIT} 条（超了留着"吧台"那一条，去掉最早的） */
    private static List<Bill> sorted(List<Bill> bills) {
        List<Bill> list = new ArrayList<>(bills);
        list.sort(Comparator.comparing((Bill b) -> b.counter)
                .thenComparing(Bill::getAt, Comparator.nullsLast(Comparator.reverseOrder())));
        while (list.size() > BILL_LIMIT) {
            int drop = list.size() - 1;
            if (list.get(drop).counter) {
                drop--;
            }
            list.remove(drop);
        }
        return list;
    }

    private static Bill bill(String kind, BarOrderSettleDO s) {
        Bill b = new Bill();
        b.setKind(kind);
        b.setOrderId(s.getOrderId());
        b.setTableNo(s.getTableNo());
        b.setAt(s.getOperatedAt());
        b.bizDate = s.getBizDate();
        return b;
    }

    /**
     * 0.9.4 #4 一张单按收款方式拆开：微信、支付宝、现金、团购券各一路（到账的减掉这张单所有退回这一路的钱），会员卡拆成本金、赠送两路
     * （取结清快照，跟 0.9.3 #17 一个口径）。每一路计不计提取这条结清记录冻结的开关（老记录按默认开关），不拿店里现在的开关改历史单。
     * cardOnly：扣卡消费那一条只列会员卡的两路。净额是 0 的不列
     */
    private static List<PayMethod> payMethodsOf(BarOrderSettleDO s, Orders orders, boolean cardOnly) {
        BarEffectivePerf.Frozen f = BarEffectivePerf.Frozen.of(s, nz(s.getPayAmount()));
        List<PayMethod> out = new ArrayList<>();
        if (f.hasSnaps()) {
            // 1.3.0 Slice 3：优先按逐笔冻结快照汇总展示真实支付方式名称、业绩占比与计提状态
            Map<String, PayMethod> merged = new LinkedHashMap<>();
            for (BarEffectivePerf.PaymentSnap sn : f.snaps()) {
                if (sn == null || sn.netAmt() <= 0) {
                    continue;
                }
                if (sn.legacyMethod() == BarPaymentDO.METHOD_MEMBER) {
                    if (sn.memberPrincipal() > 0) {
                        mergeSnapPay(merged, "mp:" + sn.perfRatio(), METHOD_MEMBER_PRINCIPAL, "会员本金", sn.memberPrincipal(), sn.perfRatio());
                    }
                    if (sn.memberGift() > 0) {
                        mergeSnapPay(merged, "mg:" + sn.memberGiftPerfRatio(), METHOD_MEMBER_GIFT, "会员赠送", sn.memberGift(), sn.memberGiftPerfRatio());
                    }
                } else if (!cardOnly) {
                    String lbl = BarPayMethodService.displayName(sn.name(), sn.legacyMethod(), sn.grouponPlatform());
                    String key = (sn.payMethodId() != null ? "id:" + sn.payMethodId() : "m:" + sn.legacyMethod() + ":" + lbl) + ":" + sn.perfRatio();
                    mergeSnapPay(merged, key, sn.legacyMethod(), lbl, sn.netAmt(), sn.perfRatio());
                }
            }
            out.addAll(merged.values());
            return out;
        }
        if (!cardOnly) {
            orders.paid.getOrDefault(s.getOrderId(), Map.of()).forEach((method, amount) -> {
                if (amount != 0) {
                    addPay(out, method, "", amount, f.rules().comm(method));
                }
            });
        }
        if (f.principal() != 0) {
            out.add(payMethod(METHOD_MEMBER_PRINCIPAL, "会员本金", f.principal(), f.rules().memberPrincipal()));
        }
        if (f.gift() != 0) {
            out.add(payMethod(METHOD_MEMBER_GIFT, "会员赠送", f.gift(), f.rules().memberGift()));
        }
        return out;
    }

    private static void mergeSnapPay(Map<String, PayMethod> merged, String key, int method, String label, int amount, int perfRatio) {
        PayMethod pm = merged.computeIfAbsent(key, k -> {
            PayMethod x = payMethod(method, label, 0, perfRatio > 0);
            x.setPerfRatio(perfRatio);
            return x;
        });
        pm.setAmount(pm.getAmount() + amount);
    }

    /** 会员卡拆开后的两路的方式码（交接单 0.9.4 第 ⑥ 项：5 会员本金、6 会员赠送） */
    static final int METHOD_MEMBER_PRINCIPAL = 5;
    static final int METHOD_MEMBER_GIFT = 6;

    /** 把一路钱加进列表：同一种方式、同一个前缀的合在一起 */
    private static void addPay(List<PayMethod> list, Integer method, String prefix, int amount, boolean commissionable) {
        String label = prefix + methodLabel(method);
        for (PayMethod pm : list) {
            if (Objects.equals(pm.getMethod(), method) && label.equals(pm.getLabel())) {
                pm.setAmount(pm.getAmount() + amount);
                return;
            }
        }
        list.add(payMethod(method == null ? 0 : method, label, amount, commissionable));
    }

    private static PayMethod payMethod(int method, String label, int amount, boolean commissionable) {
        PayMethod pm = new PayMethod();
        pm.setMethod(method);
        pm.setLabel(label);
        pm.setAmount(amount);
        pm.setCommissionable(commissionable);
        return pm;
    }

    private static String methodLabel(Integer method) {
        if (method == null) {
            return "";
        }
        return switch (method) {
            case BarPaymentDO.METHOD_WECHAT -> "微信";
            case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
            case BarPaymentDO.METHOD_CASH -> "现金";
            case BarPaymentDO.METHOD_GROUPON -> "团购券";
            case BarPaymentDO.METHOD_MEMBER -> "会员卡";
            default -> "其他";
        };
    }

    private static Item item(String name, int quantity, int amount, int salesAmount, Integer commission, boolean topup, String tag) {
        Item it = new Item();
        it.setName(name);
        it.setQuantity(quantity);
        it.setAmount(amount);
        it.setSalesAmount(salesAmount);
        it.setCommission(commission);
        it.setTopup(topup);
        it.setTag(tag);
        return it;
    }

    private static String nameOf(BarShareService.ItemShare x) {
        return x.productName() == null ? "" : x.productName();
    }

    /** 这一样记在谁名下：点单的人；客人自己扫码点的记在"客人自助"名下 */
    private static long ownerOf(BarOrderItemDO item) {
        return item.getOrderedBy() == null ? BarShareService.SELF_ORDER : item.getOrderedBy();
    }

    private static boolean later(LocalDateTime a, LocalDateTime b) {
        return a != null && (b == null || a.isAfter(b));
    }

    /** 分写成给人看的钱：¥1,200、¥12.50；负数的减号放在 ¥ 前面（−¥68） */
    static String yuan(int fen) {
        long abs = Math.abs((long) fen);
        String text = String.format("%,d", abs / 100);
        if (abs % 100 != 0) {
            text += String.format(".%02d", abs % 100);
        }
        return (fen < 0 ? "−" : "") + "¥" + text;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    // ========== 结果 ==========

    /** 销售业绩排行。金额单位都是分 */
    @Data
    public static class Rank {
        /** 营业日范围（两头都含） */
        private LocalDate from;
        private LocalDate to;
        /** 所有人实收业绩合计 */
        private int totalAmount;
        /** 所有人销售业绩（折前）合计 */
        private int totalSales;
        /** 0.9.4 所有人有效业绩合计 */
        private int totalEffective;
        /** 0.9.4 所有人销售金额合计（计提 + 不计提，不含充值） */
        private int totalOrderSales;
        /** 这一段里一共订了几桌（没写负责员工的预订也算） */
        private int bookedTables;
        /** 每个人一行，实收业绩高的在前。没开通业绩和提成是空列表 */
        private List<Staff> staff = new ArrayList<>();
    }

    @Data
    public static class Staff {
        private Long userId;
        private String name;
        /** 实收业绩：非扣卡的酒水实收 + 充值的本金（撤回的减掉）。跟看板 pulse 的 staff 是同一个数 */
        private int amount;
        /** 销售业绩：折前的出品原价（含送出去的）+ 充值的本金 */
        private int salesAmount;
        /** 笔数：结清的单数 + 充值的笔数（反结账、撤回的减掉；全是扣卡付的单不算） */
        private int orderCount;
        /** 其中充值的本金（0.9.3 五项里的"充值业绩"） */
        private int topupAmount;
        /** 0.9.3 计提金额（P计）：计提商品分到的钱，结清后退掉的减掉，不含充值 */
        private int commissionableAmount;
        /** 0.9.3 不计提金额（P不）：不计提商品分到的钱 */
        private int nonCommissionableAmount;
        /** 0.9.4 销售金额 = 计提金额 + 不计提金额，不含充值 */
        private int orderSalesAmount;
        /** 0.9.3 扣减业绩 = 计提金额 − 有效业绩（默认开关下就是会员卡扣的那一截） */
        private int deductAmount;
        /** 0.9.3 有效业绩 = 计提金额 − 扣减业绩 = 实收业绩 amount − 充值业绩 topupAmount */
        private int effectiveAmount;
        /** 0.9.3 有效业绩那部分的提成（按比例 + 指定酒款 + 套餐，退款、反结账扣回后）。看不了提成的人是空 */
        private Integer effectiveCommission;
        /** 0.9.3 充值提成（撤回的减掉）。看不了提成的人是空 */
        private Integer topupCommission;
        /** 这个人订了几桌 */
        private int bookedTables;
        /** 明细，新的在前，"吧台"在最后，最多 30 条 */
        private List<Bill> bills = new ArrayList<>();
    }

    @Data
    public static class Bill {
        /** order 一张消费单里非扣卡的那部分（可含本桌充卡）；topup 没并到消费单上的充卡；member_spend 扣卡消费（不计业绩） */
        private String kind;
        /** 哪张单；充卡那一条是空 */
        private Long orderId;
        /** 桌号；无桌散充是"吧台" */
        private String tableNo;
        /** 时间：单子是结清的时间，充卡那一条是最后一笔充值的时间 */
        private LocalDateTime at;
        /** 怎么收的钱：微信、支付宝、现金、团购券、混合支付、会员卡扣款；没收过钱是空串 */
        private String payText;
        /** 单上有客人扫码自己点的酒 */
        private Boolean selfOrder;
        /** 这一条算进实收业绩的钱（扣卡消费那一条是 0） */
        private int amount;
        /** 折前（扣卡消费那一条是 0：不计） */
        private int salesAmount;
        /** 这一条里含的本桌充卡的本金 */
        private int topupAmount;
        /** 扣卡消费那一条：扣了多少卡 */
        private int cardPaid;
        /** 一句说明，没有是空串 */
        private String note;
        /** 这一条的提成合计。看不了提成的人是空 */
        private Integer commission;
        private List<Item> items;
        /** 0.9.4 这张单按收款方式拆开（见 payMethodsOf）；充卡那一条列充值的方式，都不计提 */
        private List<PayMethod> payMethods = new ArrayList<>();

        /** 下面三样只在算的时候用，不回给界面 */
        @com.fasterxml.jackson.annotation.JsonIgnore
        private transient boolean counter;
        @com.fasterxml.jackson.annotation.JsonIgnore
        private transient LocalDate bizDate;
        @com.fasterxml.jackson.annotation.JsonIgnore
        private transient List<Integer> methods = new ArrayList<>();
    }

    @Data
    public static class Item {
        private String name;
        private Integer quantity;
        /** 算进实收业绩的钱（折后，剔掉扣卡那一截、减掉这一段里退的）；送的、扣卡的那一条里是 0 */
        private Integer amount;
        /** 折前的原价 */
        private Integer salesAmount;
        /** 扣卡消费那一条里：这一样扣了多少卡。别的是空 */
        private Integer cardPaid;
        /** 提成。看不了提成的人是空 */
        private Integer commission;
        /** 是不是充卡那一行 */
        private Boolean topup;
        /** 充卡、赠，或者空串 */
        private String tag;
        /** 0.9.4 这一样计不计提：计提商品 true，不计提商品和送的 false，充卡那一行空 */
        private Boolean commissionable;
    }

    /** 0.9.4 → 1.3.0 单上的一路收款。method：1 微信 2 支付宝 3 现金 4 团购券 5 会员本金 6 会员赠送 90 自定义；金额单位分 */
    @Data
    public static class PayMethod {
        private int method;
        private String label;
        private int amount;
        private boolean commissionable;
        /** 1.3.0 Slice 3：冻结的业绩占比 0~100（老单为 null，前端按 commissionable 回退 100/0） */
        private Integer perfRatio;
    }

}
