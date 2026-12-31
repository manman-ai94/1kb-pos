package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID;

/**
 * 工作台、交班单、员工页、小结上的数：收了多少、每个人的业绩、送了退了多少、优惠让了多少。只读，不改任何东西。
 *
 * 一、实收：这段营业日里真正落袋的钱 = 收到的 − 退掉的。每一笔钱到账、退出去的时候记下了它属于哪个营业日，按这个算。
 *
 * 二、业绩：从结清记录算（见 BarSettleService），不看单子现在的样子。怎么摊只在 BarShareService 里算，这里只调它、自己不摊；
 *   提成表（BarPerfService）也只调它，所以工作台、员工页、交班单、小结上每个人的业绩跟提成表上是同一个数（测试里核对）：
 *   - 结清记一条正的：那一刻的应收摊到每个人头上（BarShareService.split：套餐那一行整份给点它的人，单点按折后底数摊，
 *     预设优惠只落在打了折的那几杯上；手动打折、减免、抹零、团购优惠按折后底数的比例落到每个人头上）；
 *   - 反结账记一条负的：把那次结清给每个人的原样减掉（反结账记录是那次结清的原样抄件，摊出来一模一样）；
 *   - 结清之后又退的钱：按它挂的那次结清，连同之前的退款一笔一笔扣（BarShareService.replay：按杯退的只扣点那几杯的人，
 *     退套餐券只扣点那份套餐的人，别的只从单点里按还没被扣掉的摊），见 {@link #refundCuts}。
 *   三样各按自己的营业日或班次落在哪一段：原来那天那班的数不动，改的差额落在改的那天那班。挂着没结的单不算业绩。
 *   0.6.4（2026-12-11 老板定的新口径）：会员卡扣卡的那一截不算业绩（充卡时已经算过了，怎么剔见 BarShareService 开头第四部分）；
 *   会员充值的本金算业绩归属员工的业绩，一笔充值算一笔，撤回的冲减（问 BarMemberHook）。交班单、小结上每个人的业绩也是这个口径。
 *   点单人是空的（客人自己扫码点的）记在 0 号"客人自助"名下（BarShareService.SELF_ORDER），界面上排最后。
 *   单数：结清记录的条数 − 反结账记录的条数。每个人的单数：结清记录里有他收钱的酒就算一张，反结账减回去。
 *
 * 三、送、退（{@link #losses}，整改 D）：
 *   - 赠送只算手动送的；按预设优惠送的算在"优惠"里（第四条）。
 *   - 送了又退只算一次，算退单：退单记录里退掉的是送出去的那几份（from_gift），靠 ref_id 找回原来那条赠送，从赠送里冲掉，
 *     冲回原来送的那个人头上（按优惠送的冲掉让利的钱、不减次数）。送在前一段（比如上一班，已经交了）、退在这一段的，
 *     这一段的赠送是负的，几段加起来只算一次。不知道退的是哪一条赠送的（ref_id 空：整改 B 之前的老账对不上时才有）不冲，
 *     分不清是谁送的、是不是按优惠送的（老的赠送没有"送了又退"的冲抵，Claude 定）。
 *   - 退单全算（含退掉送出去的那几份），其中出品后退（退单那一刻这一轮已出品，见 BarAdjustService）单列。都记在动手退的人头上。
 *   - 退款：几笔、多少（结清前、结清后的都算），记在退的人头上。
 *
 * 四、预设优惠用了几次、让了多少（{@link #promoUsage}，整改 D）：核心就数得出来，不用找模块（名字用记录上存下的）。
 *   - 打折、满减：结清记录里 promo_off 大于 0 的，结清 +1 次、+让的钱，反结账 −1 次、−让的钱（反结账记录原样抄了 promo_off，
 *     所以反结账再结清只算一次）；挂着但让了 0 元的不算一次。
 *   - 送酒：按优惠送的赠送记录 +1 次、+这杯的原价；送了又退的冲掉钱、不减次数（用过就是用过）。结清之后的退款不改用量。
 *
 * 五、整单优惠（{@link #discounts}）：打折、减免、预设优惠、抹零各让了多少、几单，从结清记录正负加（跟交班单同一个算法）。团购优惠不在里面。
 *
 * "今天、本周、本月"按营业日算（见 BarBizDayService）：跟着班走，不按早 6 点切时间段。
 */
@Service
public class BarStatsService {

    /** 走势最多画几个钟头。忘了交班、一班开了好几天的，只画最近这几个钟头，更早的钱并进第一格 */
    private static final int MAX_HOURS = 48;

    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShareService shareService;
    @Resource
    private org.springframework.context.ApplicationContext applicationContext;

    // ========== 业绩 ==========

    /** 一段营业日里（两头都含）每个人的业绩。键是员工编号；客人自助是 0 */
    public Map<Long, Perf> performance(DateRange range) {
        return performance(settleService.listByDates(range), afterSettleRefunds(range), topupsOf(range));
    }

    /** 0.6.4 一段营业日里的会员充值和撤回（本金算业绩归属员工的业绩）。核心不认识会员卡，问 BarMemberHook；BarPerfService 也用这个 */
    List<BarMemberHook.TopupPerf> topupsOf(DateRange range) {
        List<BarMemberHook.TopupPerf> out = new ArrayList<>();
        applicationContext.getBeansOfType(BarMemberHook.class).values().forEach(h -> out.addAll(h.topupPerfOf(range)));
        return out;
    }

    /** 0.6.4 某一班里的会员充值和撤回。BarPerfService 也用这个 */
    List<BarMemberHook.TopupPerf> topupsOfShift(Long shiftId) {
        List<BarMemberHook.TopupPerf> out = new ArrayList<>();
        if (shiftId != null) {
            applicationContext.getBeansOfType(BarMemberHook.class).values().forEach(h -> out.addAll(h.topupPerfOfShift(shiftId)));
        }
        return out;
    }

    /** 某一班里每个人的业绩：这一班里的结清记录（反结账的减掉），减去这一班里"结清之后才退"的钱 */
    public Map<Long, Perf> performanceOfShift(Long shiftId) {
        if (shiftId == null) {
            return new HashMap<>();
        }
        return performance(settleService.listByShift(shiftId), afterSettleRefundsOfShift(shiftId), topupsOfShift(shiftId));
    }

    /** 一段营业日里（两头都含）"结清之后才退"的钱。BarPerfService 也用这个，两边取的是同一批 */
    List<BarRefundDO> afterSettleRefunds(DateRange range) {
        return refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getAfterSettle, true)
                .ge(BarRefundDO::getBizDate, range.from()).le(BarRefundDO::getBizDate, range.to()));
    }

    /** 某一班里"结清之后才退"的钱。BarPerfService 也用这个 */
    List<BarRefundDO> afterSettleRefundsOfShift(Long shiftId) {
        if (shiftId == null) {
            return new ArrayList<>();
        }
        return refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getAfterSettle, true).eq(BarRefundDO::getShiftId, shiftId));
    }

    /**
     * settles 是这一段里的结清和反结账记录，refunds 是这一段里"结清之后才退"的钱，topups 是这一段里的会员充值和撤回。
     * 怎么摊、怎么扣都在 BarShareService。0.6.4 的新口径（BarShareService 开头第四部分）：会员卡扣的那一截不算
     * （用每个人"算数的那一份"，退回卡里的退款不扣）；充值的本金算业绩归属员工的，一笔充值算一笔，撤回的金额、笔数都减回去
     */
    private Map<Long, Perf> performance(List<BarOrderSettleDO> settles, List<BarRefundDO> refunds, List<BarMemberHook.TopupPerf> topups) {
        Map<Long, Perf> result = new HashMap<>();
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            BarShareService.Split split = BarShareService.split(s);
            split.perfByUser().forEach((userId, share) -> result.computeIfAbsent(userId, k -> new Perf()).add(sign * share));
            split.weights().keySet().forEach(userId -> {
                if (split.counts(userId)) {
                    result.computeIfAbsent(userId, k -> new Perf()).orderCount += sign;
                }
            });
        }
        refundCuts(refunds).values().forEach(cut -> cut.byUser().forEach((userId, back) ->
                result.computeIfAbsent(userId, k -> new Perf()).add(-back)));
        for (BarMemberHook.TopupPerf t : topups) {
            if (t.staffId() == null) {
                continue;
            }
            Perf perf = result.computeIfAbsent(t.staffId(), k -> new Perf());
            perf.add(t.principal());
            perf.topupAmount += t.principal();
            perf.topupCount += t.sign();
            perf.orderCount += t.sign();
        }
        return result;
    }

    /**
     * 0.9.3 一段营业日里每个人的计提商品金额（P计）和不计提商品金额（P不），键是点单人，值是 {P计, P不}，单位：分。
     * 跟 {@link #performance(DateRange)} 取的是同一批结清记录和结清后的退款：结清的加、反结账的减，
     * 结清后退掉的真金白银按 BarShareService.replay 扣在哪几行就从那几行的类别上减（退回卡里的也减：那几杯的钱确实退了）。
     * 销售业绩排行（BarTeamRankService）用：有效业绩 = 业绩 − 充值；扣减 = P计 − 有效业绩
     */
    public Map<Long, int[]> commissionSplit(DateRange range) {
        Map<Long, int[]> out = new HashMap<>();
        for (BarOrderSettleDO s : settleService.listByDates(range)) {
            int sign = BarSettleService.sign(s);
            for (BarShareService.ItemShare x : BarShareService.split(s).items()) {
                if (x.share() == 0) {
                    continue;
                }
                out.computeIfAbsent(x.userId(), k -> new int[2])[x.commissionable() ? 0 : 1] += sign * x.share();
            }
        }
        refundCuts(afterSettleRefunds(range)).values().forEach(cut -> {
            BarShareService.Replay replay = cut.replay();
            replay.take(cut.refund().getId()).forEach((key, v) -> {
                BarShareService.ItemShare x = replay.split().line(key);
                out.computeIfAbsent(replay.owners().getOrDefault(key, BarShareService.SELF_ORDER), k -> new int[2])
                        [x == null || x.commissionable() ? 0 : 1] -= v;
            });
        });
        return out;
    }

    /**
     * 结清之后的这几笔退款，各从哪几行、谁头上扣了多少（键是退款的编号）。业绩（这里）和提成（BarPerfService）都用它，两边扣法一样。
     * 每一笔按它挂的那条结清记录（见 {@link #refundTargets}），连同挂在同一条上的、前前后后的退款，从第一笔起一笔一笔扣
     * （BarShareService.replay：按杯退的照勾的扣，退套餐券只扣它付的那一行套餐，别的只从单点里按还没被扣掉的摊）。
     * 后面的退款不影响前面那一笔扣多少；这一段之外的退款只用来算"之前已经扣掉多少"。找不到结清记录的不在里面（扣不了）
     */
    Map<Long, RefundCut> refundCuts(Collection<BarRefundDO> refunds) {
        Map<Long, RefundCut> result = new LinkedHashMap<>();
        if (refunds == null || refunds.isEmpty()) {
            return result;
        }
        Set<Long> orderIds = new HashSet<>();
        refunds.forEach(r -> {
            if (r.getOrderId() != null) {
                orderIds.add(r.getOrderId());
            }
        });
        if (orderIds.isEmpty()) {
            return result;
        }
        // 这几张单结清之后的全部退款（含这一段之外的），按先后
        List<BarRefundDO> history = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getAfterSettle, true).in(BarRefundDO::getOrderId, orderIds)
                .orderByAsc(BarRefundDO::getId));
        Map<Long, BarOrderSettleDO> targets = refundTargets(history);
        Map<Long, List<BarRefundDO>> bySettle = new HashMap<>();
        for (BarRefundDO r : history) {
            BarOrderSettleDO s = targets.get(r.getId());
            if (s != null) {
                bySettle.computeIfAbsent(s.getId(), k -> new ArrayList<>()).add(r);
            }
        }
        Map<Long, List<BarRefundItemDO>> lines = shareService.linesOf(history);
        Map<Long, BarPaymentDO> payments = shareService.paymentsOf(history);
        Map<Long, List<BarMemberHook.MemberBack>> memberBacks = shareService.memberRefundBacksOf(history);
        Map<Long, BarShareService.Replay> replays = new HashMap<>();
        List<BarRefundDO> sorted = new ArrayList<>(refunds);
        sorted.sort(Comparator.comparing(BarRefundDO::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        for (BarRefundDO r : sorted) {
            BarOrderSettleDO s = r.getId() == null ? null : targets.get(r.getId());
            if (s == null) {
                continue;
            }
            BarShareService.Replay replay = replays.computeIfAbsent(s.getId(),
                    k -> BarShareService.replay(s, bySettle.getOrDefault(k, List.of()), lines, payments, memberBacks));
            result.put(r.getId(), new RefundCut(r, s, replay));
        }
        return result;
    }

    /**
     * 结清之后的这几笔退款，各挂在哪一条结清记录上（键是退款的编号）。业绩、提成都按那一条存下的样子扣。
     * 新的退款都记了挂在哪一条；没记的（补老数据之前的老退款）挂到那张单最后一条结清记录上，跟补老数据的规矩一样
     * （跟 BarShareService.replayOf 认的是同一条）。找不到结清记录的不在里面（扣不了）
     */
    Map<Long, BarOrderSettleDO> refundTargets(Collection<BarRefundDO> refunds) {
        Map<Long, BarOrderSettleDO> result = new HashMap<>();
        if (refunds == null || refunds.isEmpty()) {
            return result;
        }
        Set<Long> settleIds = new HashSet<>();
        Set<Long> orphanOrders = new HashSet<>();
        for (BarRefundDO r : refunds) {
            if (r.getSettleId() != null) {
                settleIds.add(r.getSettleId());
            } else {
                orphanOrders.add(r.getOrderId());
            }
        }
        Map<Long, BarOrderSettleDO> byId = new HashMap<>();
        if (!settleIds.isEmpty()) {
            settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>().in(BarOrderSettleDO::getId, settleIds))
                    .forEach(s -> byId.put(s.getId(), s));
        }
        // 没记挂在哪一条的：那张单最后一条结清记录
        Map<Long, BarOrderSettleDO> lastOfOrder = new HashMap<>();
        if (!orphanOrders.isEmpty()) {
            for (BarOrderSettleDO s : settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                    .in(BarOrderSettleDO::getOrderId, orphanOrders).eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                    .orderByAsc(BarOrderSettleDO::getId))) {
                lastOfOrder.put(s.getOrderId(), s);
            }
        }
        for (BarRefundDO r : refunds) {
            BarOrderSettleDO s = r.getSettleId() != null ? byId.get(r.getSettleId()) : lastOfOrder.get(r.getOrderId());
            // 6.2：挂在"签单没回款"那一条上的退款不扣业绩（那一条的业绩本来就没算过）
            if (s != null && !Boolean.TRUE.equals(s.getCreditPending())) {
                result.put(r.getId(), s);
            }
        }
        return result;
    }

    // ========== 送、退 ==========

    /** 一段营业日里（两头都含）送了、退了多少（见类开头第三条） */
    public Losses losses(DateRange range) {
        return lossesOf(adjustsByDates(range), refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, range.from()).le(BarRefundDO::getBizDate, range.to())));
    }

    /** 某一班里送了、退了多少 */
    public Losses lossesOfShift(Long shiftId) {
        if (shiftId == null) {
            return new Losses();
        }
        return lossesOf(adjustsOfShift(shiftId), refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getShiftId, shiftId)));
    }

    /**
     * 这几条退单赠送记录、这几笔退款加起来（见类开头第三条）。adjusts、refunds 是同一段（营业日或班次）里的；
     * 交班单把已经查出来的传进来，明细跟合计是同一批。退掉送出去的那几份，原来那条赠送不在这一段里的另外去查
     */
    public Losses lossesOf(List<BarOrderAdjustDO> adjusts, List<BarRefundDO> refunds) {
        Losses l = new Losses();
        Map<Long, BarOrderAdjustDO> gifts = referencedGifts(adjusts);
        for (BarOrderAdjustDO a : adjusts) {
            int quantity = nz(a.getQuantity());
            int amount = nz(a.getAmount());
            if (Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(a.getType())) {
                // 1.3.0 Slice 5A：系统商品券核销归属验券口径，不计入手工/活动赠酒损耗，与 #5 商品售卖报表保持严格一致
                if (BarAdjustService.isCouponGift(a)) {
                    continue;
                }
                LossLine who = l.line(a.getOperatedBy());
                if (BarAdjustService.isManualGift(a)) {
                    l.giftCount += quantity;
                    l.giftAmount += amount;
                    who.giftCount += quantity;
                    who.giftAmount += amount;
                } else {
                    l.promoGiftTimes++;
                    l.promoGiftCount += quantity;
                    l.promoGiftAmount += amount;
                    who.promoGiftAmount += amount;
                }
                continue;
            }
            // 退单：全算，记在动手退的人头上；其中出品后退单列
            LossLine who = l.line(a.getOperatedBy());
            l.voidCount += quantity;
            l.voidAmount += amount;
            who.voidCount += quantity;
            who.voidAmount += amount;
            if (Boolean.TRUE.equals(a.getAfterMade())) {
                l.voidMadeCount += quantity;
                l.voidMadeAmount += amount;
                who.voidMadeCount += quantity;
                who.voidMadeAmount += amount;
            }
            // 退掉的是送出去的那几份：从原来那条赠送里冲掉，冲回原来送的人头上
            BarOrderAdjustDO gift = isGiftReversal(a) ? gifts.get(a.getRefId()) : null;
            if (gift == null || BarAdjustService.isCouponGift(gift)) {
                continue;
            }
            LossLine giver = l.line(gift.getOperatedBy());
            if (BarAdjustService.isManualGift(gift)) {
                l.giftCount -= quantity;
                l.giftAmount -= amount;
                giver.giftCount -= quantity;
                giver.giftAmount -= amount;
            } else {
                // 按优惠送的：冲掉让利的钱，次数不减
                l.promoGiftCount -= quantity;
                l.promoGiftAmount -= amount;
                giver.promoGiftAmount -= amount;
            }
        }
        for (BarRefundDO f : refunds) {
            LossLine who = l.line(f.getRefundedBy());
            l.refundCount++;
            l.refundAmount += nz(f.getAmount());
            who.refundCount++;
            who.refundAmount += nz(f.getAmount());
        }
        l.byUser.values().removeIf(LossLine::isEmpty);
        return l;
    }

    /** 这条退单退掉的是送出去的那几份，而且记了退的是哪一条赠送（ref_id）。BarOutputService 也用 */
    static boolean isGiftReversal(BarOrderAdjustDO a) {
        return Integer.valueOf(BarOrderAdjustDO.TYPE_VOID).equals(a.getType()) && Boolean.TRUE.equals(a.getFromGift())
                && a.getRefId() != null;
    }

    /**
     * 这几条退单里退掉的送出去的那几份，各是哪一条赠送（ref_id 指向的那条）。那条赠送不在这一批里的（比如送在上一班），另外查一次。
     * 键是赠送记录的编号
     */
    private Map<Long, BarOrderAdjustDO> referencedGifts(Collection<BarOrderAdjustDO> adjusts) {
        Map<Long, BarOrderAdjustDO> byId = new HashMap<>();
        Set<Long> wanted = new HashSet<>();
        for (BarOrderAdjustDO a : adjusts) {
            byId.put(a.getId(), a);
            if (isGiftReversal(a)) {
                wanted.add(a.getRefId());
            }
        }
        Map<Long, BarOrderAdjustDO> result = new HashMap<>();
        Set<Long> missing = new HashSet<>();
        for (Long id : wanted) {
            BarOrderAdjustDO gift = byId.get(id);
            if (gift != null) {
                result.put(id, gift);
            } else {
                missing.add(id);
            }
        }
        if (!missing.isEmpty()) {
            adjustMapper.selectList(BarOrderAdjustDO::getId, missing).forEach(g -> result.put(g.getId(), g));
        }
        return result;
    }

    private List<BarOrderAdjustDO> adjustsByDates(DateRange range) {
        return adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .ge(BarOrderAdjustDO::getBizDate, range.from()).le(BarOrderAdjustDO::getBizDate, range.to())
                .orderByAsc(BarOrderAdjustDO::getId));
    }

    private List<BarOrderAdjustDO> adjustsOfShift(Long shiftId) {
        return adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getShiftId, shiftId).orderByAsc(BarOrderAdjustDO::getId));
    }

    // ========== 预设优惠用了多少 ==========

    /** 一段营业日里（两头都含）每条预设优惠用了几次、让了多少（见类开头第四条）。键是优惠的编号，让得多的在前 */
    public Map<Long, Usage> promoUsage(DateRange range) {
        return promoUsageOf(settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .and(w -> w.isNotNull(BarOrderSettleDO::getPromoId).or().isNotNull(BarOrderSettleDO::getPromosJson))
                        .eq(BarOrderSettleDO::getCreditPending, false)
                        .ge(BarOrderSettleDO::getBizDate, range.from()).le(BarOrderSettleDO::getBizDate, range.to())),
                adjustsByDates(range));
    }

    /** 某一班里每条预设优惠用了几次、让了多少 */
    public Map<Long, Usage> promoUsageOfShift(Long shiftId) {
        if (shiftId == null) {
            return new LinkedHashMap<>();
        }
        return promoUsageOf(settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .and(w -> w.isNotNull(BarOrderSettleDO::getPromoId).or().isNotNull(BarOrderSettleDO::getPromosJson))
                .eq(BarOrderSettleDO::getCreditPending, false).eq(BarOrderSettleDO::getShiftId, shiftId)), adjustsOfShift(shiftId));
    }

    /**
     * 这几条结清记录、退单赠送记录里，每条预设优惠用了几次、让了多少（见类开头第四条）。settles、adjusts 是同一段里的
     * （settles 里没用预设优惠的会跳过，可以把整段的传进来）。一次没用、一分没让的（比如结清又反结账）不列。
     * 名字用记录上存下的（优惠后来改名、删了也照旧）；老记录没存名字的是空。键是优惠的编号，让得多的在前，一样多的次数多的在前
     */
    public Map<Long, Usage> promoUsageOf(Collection<BarOrderSettleDO> settles, Collection<BarOrderAdjustDO> adjusts) {
        Map<Long, Usage> map = new HashMap<>();
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            if (s.getPromosJson() != null && !s.getPromosJson().isEmpty()) {
                for (BarOrderSettleDO.PromoSnap snap : s.getPromosJson()) {
                    int off = snap == null ? 0 : nz(snap.getOff());
                    if (snap == null || snap.getPromoId() == null || off <= 0) {
                        continue;
                    }
                    Usage u = usage(map, snap.getPromoId(), snap.getName());
                    u.count += sign;
                    u.amount += sign * off;
                }
                continue;
            }
            int off = nz(s.getPromoOff());
            // 挂着但让了 0 元的不算一次
            if (s.getPromoId() == null || off <= 0) {
                continue;
            }
            Usage u = usage(map, s.getPromoId(), s.getPromoName());
            u.count += sign;
            u.amount += sign * off;
        }
        Map<Long, BarOrderAdjustDO> gifts = referencedGifts(adjusts);
        for (BarOrderAdjustDO a : adjusts) {
            if (Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(a.getType())) {
                if (a.getPromoId() != null) {
                    Usage u = usage(map, a.getPromoId(), a.getPromoName());
                    u.count++;
                    u.amount += nz(a.getAmount());
                }
                continue;
            }
            // 按优惠送的那杯又退了：让利冲掉这杯的钱，次数不减
            BarOrderAdjustDO gift = isGiftReversal(a) ? gifts.get(a.getRefId()) : null;
            if (gift != null && gift.getPromoId() != null) {
                Usage u = usage(map, gift.getPromoId(), gift.getPromoName() != null ? gift.getPromoName() : a.getPromoName());
                u.amount -= nz(a.getAmount());
            }
        }
        Map<Long, Usage> sorted = new LinkedHashMap<>();
        map.values().stream()
                .filter(u -> u.count != 0 || u.amount != 0)
                .sorted(Comparator.comparingInt(Usage::getAmount).reversed()
                        .thenComparing(Comparator.comparingInt(Usage::getCount).reversed())
                        .thenComparing(Usage::getPromoId))
                .forEach(u -> sorted.put(u.getPromoId(), u));
        return sorted;
    }

    private static Usage usage(Map<Long, Usage> map, Long promoId, String name) {
        Usage u = map.computeIfAbsent(promoId, id -> {
            Usage x = new Usage();
            x.setPromoId(id);
            return x;
        });
        if (u.getName() == null && name != null) {
            u.setName(name);
        }
        return u;
    }

    // ========== 整单优惠 ==========

    /** 一段营业日里（两头都含）打折、减免、预设优惠、抹零各让了多少、几单（见类开头第五条） */
    public Discounts discounts(DateRange range) {
        return discountsOf(settleService.listByDates(range));
    }

    /**
     * 这几条结清记录里打折、减免、预设优惠（打折满减）、抹零各让了多少、几单：结清记正、反结账记负（反结账原样抄了那次结清，正好抵掉）。
     * 一单里让了几样的，每样各算一单；合计那一单只算一次。团购优惠不在里面
     */
    public static Discounts discountsOf(Collection<BarOrderSettleDO> settles) {
        Discounts d = new Discounts();
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            int rate = nz(s.getRateOff());
            int reduce = nz(s.getReduceOff());
            int voucher = nz(s.getVoucherOff());
            int promo = nz(s.getPromoOff());
            int wipe = nz(s.getWipeOff());
            int memberPrice = nz(s.getMemberPriceOff());
            if (rate > 0) {
                d.rateCount += sign;
                d.rateAmount += sign * rate;
            }
            if (reduce > 0) {
                d.reduceCount += sign;
                d.reduceAmount += sign * reduce;
            }
            if (voucher > 0) {
                d.voucherCount += sign;
                d.voucherAmount += sign * voucher;
            }
            if (promo > 0) {
                d.promoCount += sign;
                d.promoAmount += sign * promo;
            }
            if (wipe > 0) {
                d.wipeCount += sign;
                d.wipeAmount += sign * wipe;
            }
            if (memberPrice > 0) {
                d.memberPriceCount += sign;
                d.memberPriceAmount += sign * memberPrice;
            }
            int off = rate + reduce + voucher + promo + wipe + memberPrice;
            if (off > 0) {
                d.count += sign;
                d.amount += sign * off;
            }
        }
        return d;
    }

    // ========== 实收 ==========

    /** 一段营业日里（两头都含）的收款（只算到账的）和退款 */
    private Money money(DateRange range) {
        Money m = new Money();
        m.payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ge(BarPaymentDO::getBizDate, range.from()).le(BarPaymentDO::getBizDate, range.to()));
        m.refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .ge(BarRefundDO::getBizDate, range.from()).le(BarRefundDO::getBizDate, range.to()));
        return m;
    }

    /** 一段营业日里落袋的实收：不算会员卡消费与非实收支付方式（count_in_rev=0） */
    public int receivedCash(DateRange range) {
        return money(range).revenueOnly().net();
    }

    /** 一段营业日里的实收 = 收到的 − 退掉的（剔除 count_in_rev=0 的非实收方式） */
    public int received(DateRange range) {
        return money(range).withRevOnly().net();
    }

    /** 一段营业日里各种计入实收方式的净额（收到的 − 退掉的，剔除 count_in_rev=0）。键：1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义实收 */
    public Map<Integer, Integer> receivedByMethod(DateRange range) {
        Money m = money(range);
        Map<Integer, Integer> byMethod = new TreeMap<>();
        m.payments.forEach(p -> {
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod()) || p.countsInRevenue()) {
                byMethod.merge(p.getMethod(), p.getAmount(), Integer::sum);
            }
        });
        m.refunds.forEach(r -> {
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(r.getMethod()) || r.countsInRevenue()) {
                byMethod.merge(r.getMethod(), -r.getAmount(), Integer::sum);
            }
        });
        return byMethod;
    }

    /** 某一个营业日里、早于 before 这一刻的落袋实收（不算会员卡消费与 count_in_rev=0 非实收方式） */
    public int receivedBeforeCash(LocalDate date, LocalDateTime before) {
        long in = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .ne(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                        .ne(BarPaymentDO::getCountInRev, false)
                        .eq(BarPaymentDO::getBizDate, date).lt(BarPaymentDO::getPaidAt, before))
                .stream().mapToLong(BarPaymentDO::getAmount).sum();
        long out = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                        .ne(BarRefundDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                        .ne(BarRefundDO::getCountInRev, false)
                        .eq(BarRefundDO::getBizDate, date).lt(BarRefundDO::getRefundedAt, before))
                .stream().mapToLong(BarRefundDO::getAmount).sum();
        return Math.toIntExact(in - out);
    }

    /** 某一个营业日里、早于 before 这一刻的实收（"跟上周同一天比，只比到同一个钟点"用，小结也用；剔除 count_in_rev=0） */
    public int receivedBefore(LocalDate date, LocalDateTime before) {
        long in = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .ne(BarPaymentDO::getCountInRev, false)
                        .eq(BarPaymentDO::getBizDate, date).lt(BarPaymentDO::getPaidAt, before))
                .stream().mapToLong(BarPaymentDO::getAmount).sum();
        long out = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                        .ne(BarRefundDO::getCountInRev, false)
                        .eq(BarRefundDO::getBizDate, date).lt(BarRefundDO::getRefundedAt, before))
                .stream().mapToLong(BarRefundDO::getAmount).sum();
        return Math.toIntExact(in - out);
    }

    // ========== 老板的工作台 ==========

    /** 老板工作台上的数：今天（今天的营业日）、本周（周一到今天）、本月（1 号到今天） */
    public BossBoard bossBoard() {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.today();
        DateRange day = BarBizDayService.day(today);
        BossBoard board = new BossBoard();
        board.setBizDate(today);
        board.setWeekday(today.getDayOfWeek().getValue());
        Money all = money(day);
        Money cashOnly = all.revenueOnly();
        board.setToday(cashOnly.net());
        // 跟上周同一个营业日比，只比到上周的这个钟点，不然拿半天比一整天不公平（与 pulse/交班单统一剔除会员卡消费）
        board.setLastWeekSameTime(receivedBeforeCash(today.minusDays(7), now.minusDays(7)));
        // 本周、本月都从同一个"今天"推，免得中途有人开班交班，几个数各算各的
        board.setWeek(receivedCash(new DateRange(today.with(DayOfWeek.MONDAY), today)));
        board.setMonth(receivedCash(new DateRange(today.withDayOfMonth(1), today)));

        // 今天每个钟头的实收：从今天最早那一班开班的那个钟头画起，画到现在（剔除会员卡消费，methods 明细仍保留方式 5 单列）
        LocalDateTime start = trendStart(today, cashOnly);
        Map<Integer, Integer> byMethod = new TreeMap<>();
        int refundTotal = 0;
        int[] hourly = new int[0];
        if (start != null) {
            LocalDateTime nowHour = now.truncatedTo(ChronoUnit.HOURS);
            long span = Duration.between(start, nowHour).toHours() + 1;
            if (span > MAX_HOURS) {
                start = nowHour.minusHours(MAX_HOURS - 1);
                span = MAX_HOURS;
            }
            hourly = new int[(int) Math.max(1, span)];
        }
        for (BarPaymentDO p : all.payments) {
            if (hourly.length > 0 && p.countsInRevenue()) {
                hourly[hourOf(start, p.getPaidAt(), hourly.length)] += p.getAmount();
            }
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod()) || p.countsInRevenue()) {
                byMethod.merge(p.getMethod(), p.getAmount(), Integer::sum);
            }
        }
        for (BarRefundDO r : all.refunds) {
            if (hourly.length > 0 && r.countsInRevenue()) {
                hourly[hourOf(start, r.getRefundedAt(), hourly.length)] -= r.getAmount();
            }
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(r.getMethod()) || r.countsInRevenue()) {
                byMethod.merge(r.getMethod(), -r.getAmount(), Integer::sum);
            }
            refundTotal += r.getAmount();
        }
        board.setDayStart(start);
        board.setHourly(Arrays.stream(hourly).boxed().toList());
        board.setMethods(byMethod);
        board.setRefundCount(all.refunds.size());
        board.setRefundAmount(refundTotal);

        // 今天送了多少、退了多少：赠送是手动送的净数（送了又退只算一次，算退单）；退单全算，其中出品后退单列，按动手退的人拆
        List<BarOrderAdjustDO> adjusts = adjustsByDates(day);
        Losses losses = lossesOf(adjusts, all.refunds);
        board.setGiftCount(losses.getGiftCount());
        board.setGiftAmount(losses.getGiftAmount());
        board.setVoidCount(losses.getVoidCount());
        board.setVoidAmount(losses.getVoidAmount());
        board.setVoidMadeCount(losses.getVoidMadeCount());
        board.setVoidMadeAmount(losses.getVoidMadeAmount());
        List<VoidMadeLine> voidMadeBy = new ArrayList<>();
        losses.getByUser().forEach((userId, line) -> {
            if (line.getVoidMadeCount() != 0 || line.getVoidMadeAmount() != 0) {
                VoidMadeLine v = new VoidMadeLine();
                v.setUserId(userId);
                v.setCount(line.getVoidMadeCount());
                v.setAmount(line.getVoidMadeAmount());
                voidMadeBy.add(v);
            }
        });
        voidMadeBy.sort(Comparator.comparingInt(VoidMadeLine::getAmount).reversed()
                .thenComparing(Comparator.comparingInt(VoidMadeLine::getCount).reversed())
                .thenComparing(VoidMadeLine::getUserId));
        board.setVoidMadeBy(voidMadeBy);

        // 每个人的业绩、结了几单：今天的结清记录（反结账的减掉），今天"结清之后才退"的钱从原来那几个人头上扣
        List<BarOrderSettleDO> settles = settleService.listByDates(day);
        board.setStaff(performance(settles, all.refunds.stream().filter(r -> Boolean.TRUE.equals(r.getAfterSettle())).toList(),
                topupsOf(day)));
        board.setOrderCount(settles.stream().mapToInt(BarSettleService::sign).sum());

        // 预设优惠今天用了几次、让了多少（打折满减按结清记录，加上按优惠送的酒）
        Map<Long, Usage> usage = promoUsageOf(settles, adjusts);
        board.setPromoCount(usage.values().stream().mapToInt(Usage::getCount).sum());
        board.setPromoAmount(usage.values().stream().mapToInt(Usage::getAmount).sum());
        return board;
    }

    // ========== 6.2 老板看板 ==========

    /** 走势上最多几个点（原型是 5 个；点太多，时刻的字会挤在一起） */
    private static final int PULSE_POINTS = 6;

    /**
     * 6.2 看板上的一组数：一段时间（today 今晚、week 本周一到今天、month 本月 1 号到今天）的实收、结了几单、各渠道实收，和走势上的几个点。
     * 实收照旧 = 收到的 − 退掉的，各渠道加起来永远等于实收（同一批收款、退款现算的）。
     * 走势：今晚是从最早那一班开班的钟头到现在，每个点是到那个钟头为止的累计（最后一个点叫"现在"，就是今晚的实收）；
     * 本周是一天一个点（那一天自己的实收，今天叫"今日"）；本月是 7 天一段（W1、W2……，每段自己的实收），最后一个点"本月"是合计。
     * 单数按结清记录数（反结账的减掉），跟老板工作台一样。
     */
    public Pulse pulse(String range) {
        return pulse(range, null, 0);
    }

    /**
     * 看板要看的是哪一段营业日（看板 pulse 和销售业绩排行 BarTeamRankService 用同一个算法，两边的日期范围才对得上）。
     * range：today 今晚、yesterday 昨日、week 那一周、month 那个月；date 是那一段里的任意一天（不填是今天）；back 是再往前翻几段。
     * 周是周一到周日，月是自然月，还没过完的只算到今天。不能翻到以后，往前最多 5 年
     */
    public PulseSpan pulseSpan(String range, LocalDate date, int back) {
        LocalDate today = bizDayService.today();
        boolean byWeek = "week".equals(range);
        boolean byMonth = "month".equals(range);
        if ("yesterday".equals(range)) {
            back = back + 1;
        }
        LocalDate ref = date == null ? today : date;
        if (back > 0) {
            ref = byWeek ? ref.minusWeeks(back) : byMonth ? ref.minusMonths(back) : ref.minusDays(back);
        }
        if (back < 0 || ref.isAfter(today) || ref.isBefore(today.minusYears(5))) {
            throw exception(OUTPUT_DATE_INVALID);
        }
        DateRange whole;
        if (byWeek) {
            LocalDate monday = ref.with(DayOfWeek.MONDAY);
            whole = new DateRange(monday, monday.plusDays(6).isAfter(today) ? today : monday.plusDays(6));
        } else if (byMonth) {
            LocalDate end = ref.withDayOfMonth(ref.lengthOfMonth());
            whole = new DateRange(ref.withDayOfMonth(1), end.isAfter(today) ? today : end);
        } else {
            whole = BarBizDayService.day(ref);
        }
        return new PulseSpan(today, ref, byWeek, byMonth, whole);
    }

    /** 看板要看的那一段：today 是今天的营业日，ref 是那一段里的那一天，whole 是整段（两头都含） */
    public record PulseSpan(LocalDate today, LocalDate ref, boolean byWeek, boolean byMonth, DateRange whole) {
    }

    /**
     * 看板翻到过去（2026-12-10 用户要的：昨日、上周、上月、自定义按天按周按月）。
     * date 是要看的那一段里的任意一天（不填就是今天）；back 是再往前翻几段（1 = 昨日、上周、上月）。
     * 周是那一天所在的周一到周日，月是那个自然月；还没过完的周、月只算到今天。不能翻到以后，往前最多 5 年。
     * 过去的某一天：走势照样按钟头累计，从那天最早那一班开班的钟头画到那天最后一笔钱（或者最后一张结清）的钟头，
     * 每个点标的都是钟点（只有真正的今天，最后一个点才叫"现在"）。
     */
    public Pulse pulse(String range, LocalDate date, int back) {
        LocalDateTime now = LocalDateTime.now();
        PulseSpan span = pulseSpan(range, date, back);
        LocalDate today = span.today();
        LocalDate ref = span.ref();
        boolean byWeek = span.byWeek();
        boolean byMonth = span.byMonth();
        DateRange whole = span.whole();
        Pulse out = new Pulse();
        LocalDate naturalToday = BarBizDayService.naturalDate(now);
        out.setBizDate(today);
        out.setNaturalBizDate(naturalToday);
        out.setBizLagDays(bizDayService.lagDays(now));
        out.setPreAdvanced(today.isAfter(naturalToday));
        List<PulsePoint> points = new ArrayList<>();
        if (byWeek) {
            // 对齐「今日」25 刻度 + future 截断口径：本周固定给齐 周一~周日 7 个刻度，未到的日子标 future=true，
            // 解决周一单点横轴左侧全空与上周同期基线长度失配问题（whole 仍截止到 today，不影响本周大数字/支出/业绩口径）
            LocalDate monday = whole.from();
            LocalDate sunday = monday.plusDays(6);
            String[] names = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
            for (LocalDate d = monday; !d.isAfter(sunday); d = d.plusDays(1)) {
                boolean future = d.isAfter(today);
                String label = d.equals(today) ? "今日" : names[d.getDayOfWeek().getValue() - 1];
                if (future) {
                    points.add(new PulsePoint(label, 0, 0, true));
                } else {
                    DateRange one = BarBizDayService.day(d);
                    points.add(new PulsePoint(label, receivedCash(one), orderCount(one), false));
                }
            }
        } else if (byMonth) {
            // 对齐「今日 / 本周」：本月固定给齐当月全部周段（第1周~第4/5周），未到的周标 future=true，中文刻度与全站一致
            LocalDate first = whole.from();
            LocalDate monthEnd = first.withDayOfMonth(first.lengthOfMonth());
            LocalDate last = whole.to();
            int w = 1;
            for (LocalDate d = first; !d.isAfter(monthEnd); d = d.plusDays(7), w++) {
                boolean future = d.isAfter(today);
                String label = "第" + w + "周";
                if (future) {
                    points.add(new PulsePoint(label, 0, 0, true));
                } else {
                    LocalDate end = d.plusDays(6).isAfter(last) ? last : d.plusDays(6);
                    DateRange seg = new DateRange(d, end);
                    points.add(new PulsePoint(label, receivedCash(seg), orderCount(seg), false));
                }
            }
        }
        // 6.3 → 1.3.0 Slice 3：看板大数字 rev = 所有 countInRev=true 且非会员卡的渠道净额之和（含微信/支付宝/现金/美团/抖音/其他计入实收），
        // 非实收（countInRev=false）单列 nonRevAmount，会员消费单列 memberSpend，保证 看板大数字 === 各实收渠道之和 恒等式 0 分尾差
        Money all = money(whole);
        Money money = all.revenueOnly();
        Map<Integer, Integer> byMethod = new TreeMap<>();
        Map<String, MethodStat> statMap = new LinkedHashMap<>();
        int otherRev = 0;
        int nonRevAmount = 0;
        for (BarPaymentDO p : all.payments) {
            int amt = nz(p.getAmount());
            int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
            boolean isMem = m == BarPaymentDO.METHOD_MEMBER;
            boolean inRev = p.countsInRevenue();
            if (isMem || inRev) {
                byMethod.merge(m, amt, Integer::sum);
            }
            if (!isMem) {
                if (inRev) {
                    if (m == BarPaymentDO.METHOD_CUSTOM) {
                        otherRev += amt;
                    }
                } else {
                    nonRevAmount += amt;
                }
            }
            addMethodStat(statMap, p.getPayMethodId(), p.getPayMethodName(), m, p.getGrouponPlatform(), inRev, amt);
        }
        // 为老数据退款（无 grouponPlatform）按原 paymentId 补齐平台归属
        Map<Long, Integer> refundPlatformMap = new HashMap<>();
        Set<Long> grouponRefPayIds = all.refunds.stream()
                .filter(r -> Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(r.getMethod()) && r.getPaymentId() != null)
                .map(BarRefundDO::getPaymentId).collect(java.util.stream.Collectors.toSet());
        if (!grouponRefPayIds.isEmpty()) {
            paymentMapper.selectBatchIds(grouponRefPayIds).forEach(gp -> {
                if (gp != null && gp.getId() != null) {
                    refundPlatformMap.put(gp.getId(), gp.getGrouponPlatform());
                }
            });
        }
        for (BarRefundDO r : all.refunds) {
            int amt = nz(r.getAmount());
            int m = r.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : r.getMethod();
            boolean isMem = m == BarPaymentDO.METHOD_MEMBER;
            boolean inRev = r.countsInRevenue();
            if (isMem || inRev) {
                byMethod.merge(m, -amt, Integer::sum);
            }
            if (!isMem) {
                if (inRev) {
                    if (m == BarPaymentDO.METHOD_CUSTOM) {
                        otherRev -= amt;
                    }
                } else {
                    nonRevAmount -= amt;
                }
            }
            Integer gPlat = r.getPaymentId() == null ? null : refundPlatformMap.get(r.getPaymentId());
            addMethodStat(statMap, r.getPayMethodId(), r.getPayMethodName(), m, gPlat, inRev, -amt);
        }
        List<BarOrderSettleDO> settles = settleService.listByDates(whole);
        out.setRev(money.net());
        out.setOrders(settles.stream().mapToInt(BarSettleService::sign).sum());
        out.setMethods(byMethod);
        out.setOtherRev(otherRev);
        out.setNonRevAmount(nonRevAmount);
        out.setMethodItems(statMap.values().stream().filter(ms -> ms.getAmount() != 0).toList());
        // 本月：只画每一周收了多少（W1、W2……）。以前末尾还接一个"本月"的合计点，比哪一周都高一大截，线的末端直冲上去（Gemini 拍板去掉）；合计在上面的大数字里
        List<LocalDateTime> marks = null;
        if (!byMonth && !byWeek) {
            if (ref.equals(today)) {
                // 战报用的两个数：这家店一共营业过多少个晚上、今晚最晚一张单几点结的
                out.setNights(Math.toIntExact(shiftMapper.selectObjs(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BarShiftDO>()
                        .select("DISTINCT biz_date").isNotNull("biz_date")).size()));
                out.setLastSettleAt(settles.stream().filter(BarSettleService::isSettle).map(BarOrderSettleDO::getOperatedAt)
                        .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
                // 这一班开了超过一天还没交：照样告诉前端跨了几天（横轴不再按天标，0.9.4 起一律是营业日整点刻度，0.9.5 起 25 个）
                LocalDateTime start = trendStart(today, money);
                if (start != null && Duration.between(start, now).toHours() >= 24) {
                    LocalDate d0 = BarBizDayService.naturalDate(start);
                    LocalDate d1 = BarBizDayService.naturalDate(now);
                    out.setStaleDays((int) Math.max(1, ChronoUnit.DAYS.between(d0, d1)));
                }
            }
            marks = bizDayPoints(ref, ref.equals(today), now, money, settles, points);
        }
        out.setPoints(points);
        out.setFrom(whole.from());
        out.setTo(whole.to());
        // 0.9.3 #15 营业时段文案：一天是"12-16 06:00–次日06:00"（按开着那一班的营业日，跨 6 点没交班也对得上），几天是"12-15–12-21"
        out.setBizPeriodLabel(periodLabel(whole));

        // ===== 0.6.0（6.3 看板）多带的几样 =====
        // 赠送（手动送的加按优惠送的，原价）和整单优惠让了多少："营业额"是前端拿 实收 + 赠送 + 优惠 现算的
        Losses losses = losses(whole);
        out.setGiftCount(losses.getGiftCount() + losses.getPromoGiftCount());
        out.setGiftAmount(losses.getGiftAmount() + losses.getPromoGiftAmount());
        // 优惠让利：整单折扣、减免、抹零，再加团购券比原价少收的那一截（discounts 里不含团购的差价，这里补上，营业额才对得上）
        out.setDiscountAmount(discounts(whole).getAmount()
                + settles.stream().mapToInt(st -> BarSettleService.sign(st) * (st.getGrouponOff() == null ? 0 : st.getGrouponOff())).sum());
        // 对比的基线，跟上面的点一个对一个
        List<Baseline> baselines = new ArrayList<>();
        if (byWeek) {
            // 本周对上周同期：上周的同一个星期几那一天收了多少
            int[] prev = new int[points.size()];
            LocalDate d = whole.from();
            for (int i = 0; i < prev.length; i++, d = d.plusDays(1)) {
                prev[i] = receivedCash(BarBizDayService.day(d.minusWeeks(1)));
            }
            baselines.add(baseline("default", "上周同期", "上周同期", prev));
        } else if (byMonth) {
            // 本月对上月同期：上个月的第几个 7 天收了多少（上个月短、凑不满的那一段只算到月底）
            int[] prev = new int[points.size()];
            LocalDate first = whole.from().minusMonths(1).withDayOfMonth(1);
            LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
            for (int i = 0; i < prev.length; i++) {
                LocalDate a = first.plusDays(7L * i);
                LocalDate b = a.plusDays(6).isAfter(last) ? last : a.plusDays(6);
                prev[i] = a.isAfter(last) ? 0 : receivedCash(new DateRange(a, b));
            }
            baselines.add(baseline("default", "上月同期", "上月同期", prev));
        } else if (marks != null && !marks.isEmpty()) {
            // 一天：昨天同一刻、上周同一个星期几同一刻各累计到多少。看的是今天才两条都给，过去的某一天只给上周那一条
            String wd = WEEKDAYS[ref.minusWeeks(1).getDayOfWeek().getValue() - 1];
            List<LocalDateTime> weekAgo = marks.stream().map(t -> t.minusWeeks(1)).toList();
            if (ref.equals(today)) {
                baselines.add(baseline("yesterday", "昨日", "昨日此时", cumulativeAt(ref.minusDays(1), marks.stream().map(t -> t.minusDays(1)).toList())));
                baselines.add(baseline("lastWeekDay", "上" + wd, "上" + wd + "此时", cumulativeAt(ref.minusWeeks(1), weekAgo)));
            } else {
                baselines.add(baseline("default", "上" + wd, "上" + wd + "全晚", cumulativeAt(ref.minusWeeks(1), weekAgo)));
            }
        }
        out.setBaselines(baselines);
        // 近几期各收了多少（最后一个是这一期）：一天看近 7 天，一周看近 5 周，一月看近 4 个月
        int n = byWeek ? 5 : byMonth ? 4 : 7;
        int[] recent = new int[n];
        for (int i = 0; i < n; i++) {
            int ago = n - 1 - i;
            if (ago == 0) {
                recent[i] = out.getRev();
            } else if (byWeek) {
                LocalDate a = whole.from().minusWeeks(ago);
                recent[i] = receivedCash(new DateRange(a, a.plusDays(6)));
            } else if (byMonth) {
                LocalDate a = whole.from().minusMonths(ago).withDayOfMonth(1);
                recent[i] = receivedCash(new DateRange(a, a.withDayOfMonth(a.lengthOfMonth())));
            } else {
                recent[i] = receivedCash(BarBizDayService.day(ref.minusDays(ago)));
            }
        }
        out.setRecent(recent);
        return out;
    }

    /**
     * 0.9.5 #11 营业日一天固定 25 个整点：06:00、07:00 …… 次日 06:00（每 1 个钟头一个点，6 点只写在 BarBizDayService.CUT_HOUR 一处）。
     * 0.9.4 是 7 个刻度、每 4 个钟头一档；别的规则（future、最后已过的点等于大数字、基线一一对齐）都没变
     */
    static final int BIZ_DAY_TICKS = 25;
    static final int BIZ_DAY_STEP_HOURS = 1;

    /**
     * 0.9.4 #5（0.9.5 #11 改成 25 个整点）一天的走势：营业日 06:00 到次日 06:00 固定 BIZ_DAY_TICKS 个点，每个点是到那一刻为止的累计实收（收到的 − 退掉的）。
     * - 过去的某一天：每个点都不是 future，最后一个点（次日 06:00）算进这一天的全部，等于大数字；
     * - 今天：已经过了的刻度 future=false；最后一个已过的刻度（kLast）算到现在为止的全部，所以它等于大数字，刚收的钱立刻体现；
     *   还没到的刻度 future=true（rev、orders 填大数字，前端不画线）。跨 6 点没交班的老班次、比今天 06:00 还早进的钱，算进第一个点起步。
     * 回给基线用的 BIZ_DAY_TICKS 个时刻：kLast 用"现在"（昨日此时、上周此时），没到的刻度和过去某天的最后一个点用"那一天的全部"。
     */
    private List<LocalDateTime> bizDayPoints(LocalDate ref, boolean isToday, LocalDateTime now, Money money,
                                             List<BarOrderSettleDO> settles, List<PulsePoint> points) {
        LocalDateTime dayStart = ref.atTime(BarBizDayService.CUT_HOUR, 0);
        int kLast = BIZ_DAY_TICKS - 1;
        if (isToday) {
            kLast = 0;
            for (int k = 0; k < BIZ_DAY_TICKS; k++) {
                if (!dayStart.plusHours((long) BIZ_DAY_STEP_HOURS * k).isAfter(now)) {
                    kLast = k;
                }
            }
        }
        List<LocalDateTime> marks = new ArrayList<>();
        for (int k = 0; k < BIZ_DAY_TICKS; k++) {
            LocalDateTime t = dayStart.plusHours((long) BIZ_DAY_STEP_HOURS * k);
            boolean future = isToday && k > kLast;
            // 这个点算到哪一刻：最后一个已过的点和没到的点算全部（跟大数字恒等）；别的算到这个刻度
            LocalDateTime cut = k >= kLast ? LocalDateTime.MAX : t;
            long in = money.payments.stream().filter(x -> x.getPaidAt() == null || x.getPaidAt().isBefore(cut)).mapToLong(BarPaymentDO::getAmount).sum();
            long back = money.refunds.stream().filter(x -> x.getRefundedAt() == null || x.getRefundedAt().isBefore(cut)).mapToLong(BarRefundDO::getAmount).sum();
            int orders = settles.stream().filter(x -> x.getOperatedAt() == null || x.getOperatedAt().isBefore(cut)).mapToInt(BarSettleService::sign).sum();
            points.add(new PulsePoint(String.format("%02d:00", t.getHour()), Math.toIntExact(in - back), orders, future));
            // 基线：今天最后一个已过的刻度对"此时"（提前推进至 D+1 且尚未到 06:00 时钳位至 dayStart，防止昨日基线落入开档前归零）；没到的刻度、最后一个刻度对"那一天的全部"
            LocalDateTime effectiveNow = now.isBefore(dayStart) ? dayStart : now;
            marks.add(isToday && k == kLast ? effectiveNow : (k == BIZ_DAY_TICKS - 1 ? LocalDateTime.MAX : t));
        }
        return marks;
    }

    /** 0.9.3 #15 一段营业日的时段文案（6 点只写在 BarBizDayService.CUT_HOUR 一处） */
    static String periodLabel(DateRange range) {
        java.time.format.DateTimeFormatter md = java.time.format.DateTimeFormatter.ofPattern("MM-dd");
        if (range.from().equals(range.to())) {
            String hh = String.format("%02d:00", BarBizDayService.CUT_HOUR);
            return range.from().format(md) + " " + hh + "–次日" + hh;
        }
        return range.from().format(md) + "–" + range.to().format(md);
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        return b != null && b.isAfter(a) ? b : a;
    }

    /**
     * 一天里按钟头累计的走势：从 start 那个钟头到 endHour 那个钟头，每个点是到那个钟头为止的累计。
     * 钟头多了只挑几个画（第一个、最后一个一定在）。lastIsNow：最后一个点叫"现在"（今天），不然标它的钟点（过去的某一天）
     */
    /** 一天的走势最少画几个整点 */
    private static final int MIN_HOURS = 5;

    private List<LocalDateTime> hourlyPoints(LocalDateTime start, LocalDateTime endHour, Money money, List<BarOrderSettleDO> settles,
                              List<PulsePoint> points, boolean lastIsNow, LocalDateTime now) {
        List<LocalDateTime> marks = new ArrayList<>();
        // 刚开张、才一两个钟头的时候，横轴上只有孤零零一个"现在"：往前补到 5 个整点（补的那几个钟头还没开张，累计是 0）。Gemini 0.6.2 定的
        if (Duration.between(start, endHour).toHours() + 1 < MIN_HOURS) {
            start = endHour.minusHours(MIN_HOURS - 1);
        }
        int hours = (int) Math.max(1, Math.min(MAX_HOURS, Duration.between(start, endHour).toHours() + 1));
        if (Duration.between(start, endHour).toHours() + 1 > MAX_HOURS) {
            start = endHour.minusHours(MAX_HOURS - 1);
        }
        int[] rev = new int[hours];
        int[] cnt = new int[hours];
        for (BarPaymentDO p : money.payments) {
            rev[hourOf(start, p.getPaidAt(), hours)] += p.getAmount();
        }
        for (BarRefundDO r : money.refunds) {
            rev[hourOf(start, r.getRefundedAt(), hours)] -= r.getAmount();
        }
        for (BarOrderSettleDO st : settles) {
            cnt[hourOf(start, st.getOperatedAt(), hours)] += BarSettleService.sign(st);
        }
        for (int i = 1; i < hours; i++) {
            rev[i] += rev[i - 1];
            cnt[i] += cnt[i - 1];
        }
        int n = Math.min(hours, PULSE_POINTS);
        for (int k = 0; k < n; k++) {
            int i = n == 1 ? hours - 1 : (int) Math.round((double) k * (hours - 1) / (n - 1));
            boolean last = i == hours - 1;
            points.add(new PulsePoint(last && lastIsNow ? "现在" : String.format("%02d:00", start.plusHours(i).getHour()), rev[i], cnt[i]));
            // 这个点算到哪一刻为止：这个钟头的末尾（最后一个点是"现在"的，就算到现在）
            marks.add(last && lastIsNow ? now : start.plusHours(i + 1));
        }
        return marks;
    }

    /** 某个营业日里，到每个时刻为止累计收了多少（收到的 − 退掉的，剔除会员卡与非实收）。marks 是那一天里的几个时刻，从早到晚 */
    private int[] cumulativeAt(LocalDate day, List<LocalDateTime> marks) {
        Money m = money(BarBizDayService.day(day)).revenueOnly();
        int[] out = new int[marks.size()];
        for (int i = 0; i < marks.size(); i++) {
            LocalDateTime t = marks.get(i);
            long in = m.payments.stream().filter(x -> x.getPaidAt() != null && x.getPaidAt().isBefore(t)).mapToLong(BarPaymentDO::getAmount).sum();
            long back = m.refunds.stream().filter(x -> x.getRefundedAt() != null && x.getRefundedAt().isBefore(t)).mapToLong(BarRefundDO::getAmount).sum();
            out[i] = Math.toIntExact(in - back);
        }
        return out;
    }

    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private static Baseline baseline(String key, String shortName, String tag, int[] points) {
        Baseline b = new Baseline();
        b.setKey(key);
        b.setShortName(shortName);
        b.setTag(tag);
        b.setPoints(points);
        return b;
    }

    private int orderCount(DateRange range) {
        return settleService.listByDates(range).stream().mapToInt(BarSettleService::sign).sum();
    }

    public record PulsePoint(String label, int rev, int orders, boolean future) {
        /** 0.9.4 #5 future：今天还没到的刻度（前端不画线）；别的都是 false */
        public PulsePoint(String label, int rev, int orders) {
            this(label, rev, orders, false);
        }
    }

    @Data
    public static class Pulse {
        private LocalDate bizDate;
        /** 1.5.0 #11：当前自然营业日（06:00 切日） */
        private LocalDate naturalBizDate;
        /** 1.5.0 #11/#12：当前营业日相对自然营业日的滞后天数（0=未滞后；>0 供看板红字引导一键日结） */
        private Integer bizLagDays;
        /** 1.5.0 #11：当前营业日是否已通过收银日结提前推进至自然营业日次日（供脉搏角标展示「预结次日营业账」） */
        private Boolean preAdvanced;
        /** 实收，单位：分 */
        private int rev;
        /** 结了几单 */
        private int orders;
        /** 各渠道实收。键：1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 其他计入实收 */
        private Map<Integer, Integer> methods;
        /** 1.3.0 Slice 3：计入实收的自定义方式合计（分），可下钻 methodItems */
        private int otherRev;
        /** 1.3.0 Slice 3：关闭「计入实收」的非会员支付方式合计（分），单列非实收/优惠 */
        private int nonRevAmount;
        /** 1.3.0 Slice 3：全支付方式明细（区分美团券/抖音券/自定义实收/非实收） */
        private List<MethodStat> methodItems;
        private List<PulsePoint> points;
        /** 这一段从哪个营业日到哪个营业日 */
        private LocalDate from;
        private LocalDate to;
        /** 这一段的支出（固定开销摊到这几天的加上零散的），单位：分。没开通记账、或者这个人看不了账是空 */
        private Integer expense;
        /** 其中固定开销摊到这几天的。同上 */
        private Integer fixed;
        /** 今晚这一段才有：开着的这一班跨了几天还没交（超过 24 小时才有，横轴这时按天标）。没跨是空 */
        private Integer staleDays;
        /** 今晚这一段才有：这家店一共营业过多少个晚上（有过班的营业日的个数），打烊战报用 */
        private Integer nights;
        /** 今晚这一段才有：今晚最晚一张单是几点结的。还没结过单是空 */
        private LocalDateTime lastSettleAt;
        /** 0.6.0 这一段送了几份、原价多少（手动送的加按优惠送的，扣掉送了又退的），单位：分 */
        private Integer giftCount;
        private Integer giftAmount;
        /** 0.6.0 这一段整单优惠（打折、减免、预设优惠、抹零）一共让了多少，单位：分 */
        private Integer discountAmount;
        /** 0.6.0 对比的基线，每一条的 points 跟上面的 points 一个对一个。今天是两条（昨日此时、上周同一个星期几此时），别的是一条 */
        private List<Baseline> baselines;
        /** 0.6.0 近几期各收了多少，最后一个是这一期：一天看近 7 天，一周看近 5 周，一月看近 4 个月。单位：分 */
        private int[] recent;
        /** 0.6.0 这一段充值的本金（撤回的减掉），单位：分。开通了会员储值才有（控制器填）。不算在实收里 */
        private Integer memberTopup;
        /** 0.6.0 这一段会员卡扣卡收的（退回卡里的减掉），单位：分，就是各渠道里方式 5 那一路。开通了会员储值才有 */
        private Integer memberSpend;
        /** 0.9.3 #17 会员消费拆开：本金、赠送（分）。两个加起来 = memberSpend（会员卡扣的，退回卡里的减掉）。控制器填 */
        private Integer memberPrincipalSpend;
        private Integer memberGiftSpend;
        /**
         * 0.9.3 #18 收款总额（分）= 微信 + 支付宝 + 现金 + 团购 + 会员充值净额（cardTopup，只算本金，撤回的减掉）
         * = 营业额 turnover + cardTopup − (memberPrincipalSpend + memberGiftSpend)，两式后端恒等、不差一分。控制器填
         */
        private Integer totalReceived;
        /** 0.9.3 #18 折后营业额（分）= 四渠道实收 rev + 会员消费（本金 + 赠送）。控制器填 */
        private Integer turnover;
        /** 0.9.3 #18 会员充值净额（分）：充值的本金，撤回的减掉；赠送的不是收到的钱，不算。控制器填 */
        private Integer cardTopup;
        /** 0.9.3 #15 营业时段文案：一天 "12-16 06:00–次日06:00"，几天 "12-15–12-21" */
        private String bizPeriodLabel;
        /** 这一段里每个人的业绩，高的在前（开通了业绩和提成才有，由控制器填）。看板"团队业绩"翻到过去时用 */
        private List<PulseStaff> staff;
    }

    @Data
    @lombok.AllArgsConstructor
    public static class PulseStaff {
        private String name;
        /** 业绩，单位：分 */
        private int amount;
        /** 0.6.0 这一段里有这个人业绩的单数 */
        private int orderCount;
        /** 0.9.4 #4 有效业绩 = 业绩 − 充值本金（跟销售业绩排行一个数），单位：分 */
        private Integer effectiveAmount;
    }

    /** 看板上对比用的一条基线 */
    @Data
    public static class Baseline {
        /** yesterday 昨日此时、lastWeekDay 上周同一个星期几此时、default 只有一条时 */
        private String key;
        /** 短名字："昨日""上周四""上周同期""上月同期" */
        private String shortName;
        /** 提示上写的："昨日此时""上周四全晚" */
        private String tag;
        /** 跟 Pulse.points 一个对一个，单位：分 */
        private int[] points;
    }

    /**
     * 走势从几点画起：今天这个营业日最早那一班开班的那个钟头。
     * 今天还没开过班、也没有钱进出，就是空（不画走势）；没有班却有钱（只有补老数据之前的老数据会这样），从第一笔钱的钟头画起，
     * 保证每个钟头加起来等于今天的实收。
     */
    private LocalDateTime trendStart(LocalDate today, Money money) {
        BarShiftDO first = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getBizDate, today).orderByAsc(BarShiftDO::getOpenedAt).last("LIMIT 1"));
        LocalDateTime start = first == null ? null : first.getOpenedAt();
        if (start == null) {
            start = money.payments.stream().map(BarPaymentDO::getPaidAt).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            LocalDateTime refundFirst = money.refunds.stream().map(BarRefundDO::getRefundedAt).filter(Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null);
            if (refundFirst != null && (start == null || refundFirst.isBefore(start))) {
                start = refundFirst;
            }
        }
        return start == null ? null : start.truncatedTo(ChronoUnit.HOURS);
    }

    /** 这一刻落在走势的第几格：早于开头的并进第一格，晚于最后一格的并进最后一格 */
    private static int hourOf(LocalDateTime start, LocalDateTime at, int hours) {
        if (at == null) {
            return hours - 1;
        }
        return (int) Math.max(0, Math.min(hours - 1, Duration.between(start, at).toHours()));
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    @Data
    public static class MethodStat {
        private Long payMethodId;
        private String name;
        private int legacyMethod;
        private Integer grouponPlatform;
        private boolean countInRev;
        private int amount;
    }

    private static void addMethodStat(Map<String, MethodStat> map, Long payMethodId, String frozenName,
                                      int legacyMethod, Integer grouponPlatform, boolean countInRev, int delta) {
        String name = BarPayMethodService.displayName(frozenName, legacyMethod, grouponPlatform);
        String key = (payMethodId != null ? "id:" + payMethodId : "m:" + legacyMethod + ":" + (grouponPlatform == null ? 0 : grouponPlatform))
                + ":" + (countInRev ? "1" : "0");
        MethodStat st = map.computeIfAbsent(key, k -> {
            MethodStat x = new MethodStat();
            x.setPayMethodId(payMethodId);
            x.setName(name);
            x.setLegacyMethod(legacyMethod);
            x.setGrouponPlatform(grouponPlatform);
            x.setCountInRev(countInRev);
            return x;
        });
        st.setAmount(st.getAmount() + delta);
    }

    private static class Money {
        List<BarPaymentDO> payments = List.of();
        List<BarRefundDO> refunds = List.of();

        /** 去掉会员卡消费（和退回卡里的）以及 countInRev=false 非实收方式以后的那一份 */
        Money revenueOnly() {
            Money m = new Money();
            m.payments = payments.stream().filter(BarPaymentDO::countsInRevenue).toList();
            m.refunds = refunds.stream().filter(BarRefundDO::countsInRevenue).toList();
            return m;
        }

        /** 保留会员卡消费与计入实收方式，仅剔除 countInRev=false 非实收方式 */
        Money withRevOnly() {
            Money m = new Money();
            m.payments = payments.stream().filter(p -> Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod()) || p.countsInRevenue()).toList();
            m.refunds = refunds.stream().filter(r -> Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(r.getMethod()) || r.countsInRevenue()).toList();
            return m;
        }

        int net() {
            long in = payments.stream().mapToLong(BarPaymentDO::getAmount).sum();
            long out = refunds.stream().mapToLong(BarRefundDO::getAmount).sum();
            return Math.toIntExact(in - out);
        }
    }

    /**
     * 结清之后的一笔退款扣在哪：refund 是这一笔，settle 是它挂的那条结清记录，replay 是那一条连同它前前后后的退款一路扣下来的样子
     * （BarShareService.Replay，提成按行扣回要用里面每一行累计被扣了多少）
     */
    public record RefundCut(BarRefundDO refund, BarOrderSettleDO settle, BarShareService.Replay replay) {

        /** 这一笔从每一行的业绩里扣了多少，键是行（明细编号）。0.6.4：退回会员卡里的不扣业绩，是空 */
        public Map<Long, Integer> take() {
            return replay.perfTake(refund.getId());
        }

        /** 这一笔从每个人的业绩里扣了多少，键是点单的人（客人自助是 0）。0.6.4：退回会员卡里的不扣业绩，是空 */
        public Map<Long, Integer> byUser() {
            return replay.perfByUser(refund.getId());
        }
    }

    /** 一个人的业绩。金额单位是分 */
    @Data
    public static class Perf {
        /** 业绩。0.6.4：会员卡扣卡的那一截不算；含会员充值的本金（撤回的减掉） */
        private int amount;
        /** 单数：结清记录里有这个人收钱的酒的条数（全是会员卡扣的不算），反结账的减掉；0.6.4 起一笔充值也算一笔，撤回的减掉 */
        private int orderCount;
        /** 0.6.4 其中会员充值的本金（撤回的减掉），已经含在 amount 里 */
        private int topupAmount;
        /** 0.6.4 其中充值的笔数（撤回的减掉），已经含在 orderCount 里 */
        private int topupCount;

        void add(int share) {
            amount += share;
        }
    }

    /**
     * 一段时间（或一班）送了、退了多少（见类开头第三条）。份数、金额按原价，单位是分。
     * 赠送、按优惠送的扣掉了送了又退的，所以可能是负数（送在前一段、退在这一段）
     */
    @Data
    public static class Losses {
        /** 手动赠送：几份、多少钱（扣掉送了又退的） */
        private int giftCount;
        private int giftAmount;
        /** 按预设优惠送的：送了几次（送了又退不减） */
        private int promoGiftTimes;
        /** 按预设优惠送的：几份、多少钱（扣掉送了又退的） */
        private int promoGiftCount;
        private int promoGiftAmount;
        /** 退单：全部（含出品后退、含退掉送出去的那几份） */
        private int voidCount;
        private int voidAmount;
        /** 其中出品后退 */
        private int voidMadeCount;
        private int voidMadeAmount;
        /** 退款：几笔、多少（结清前、结清后的都算） */
        private int refundCount;
        private int refundAmount;
        /**
         * 按人拆，键是员工编号：赠送和它的冲抵按原来送的人，退单、出品后退按动手退的人，退款按退的人。
         * 一样都没剩的人不在里面。几个人的加起来等于上面的合计（不知道是哪个人的老记录除外）
         */
        private Map<Long, LossLine> byUser = new LinkedHashMap<>();

        LossLine line(Long userId) {
            // 没记是谁的老记录只算合计，给一个不放进去的空行
            return userId == null ? new LossLine() : byUser.computeIfAbsent(userId, k -> new LossLine());
        }
    }

    /** 一个人送了、退了多少 */
    @Data
    public static class LossLine {
        /** 手动送的几份、多少（扣掉送了又退的，冲回他头上） */
        private int giftCount;
        private int giftAmount;
        /** 按优惠送出去的酒值多少（扣掉送了又退的） */
        private int promoGiftAmount;
        /** 他退的单：几份、多少（含出品后退） */
        private int voidCount;
        private int voidAmount;
        /** 其中出品后退 */
        private int voidMadeCount;
        private int voidMadeAmount;
        /** 他退的款：几笔、多少 */
        private int refundCount;
        private int refundAmount;

        boolean isEmpty() {
            return giftCount == 0 && giftAmount == 0 && promoGiftAmount == 0 && voidCount == 0 && voidAmount == 0
                    && voidMadeCount == 0 && voidMadeAmount == 0 && refundCount == 0 && refundAmount == 0;
        }
    }

    /** 一条预设优惠用了几次、让了多少（见类开头第四条） */
    @Data
    public static class Usage {
        private Long promoId;
        /** 名字：结清记录、赠送记录上存下的那一个。老记录没存的是空 */
        private String name;
        /** 用了几次：打折满减按结清记录（结清 +1、反结账 −1，让了 0 元的不算），送酒按赠送记录（送了又退不减） */
        private int count;
        /** 让了多少，单位：分：打折满减是 promo_off（反结账冲掉），送酒是那杯的原价（送了又退的冲掉） */
        private int amount;
    }

    /** 整单优惠：打折、减免、预设优惠（打折满减）、抹零各让了多少、几单。结清记正、反结账记负。金额单位是分 */
    @Data
    public static class Discounts {
        /** 有整单优惠的单（四样里有一样大于 0 的），几单、一共让了多少 */
        private int count;
        private int amount;
        private int rateCount;
        private int rateAmount;
        private int reduceCount;
        private int reduceAmount;
        /** 1.4.0 #14b：门店会员代金券抵扣（与手动减免分离，并计入整单总优惠） */
        private int voucherCount;
        private int voucherAmount;
        /** 预设优惠的打折、满减（按优惠送的酒不在这里，见 {@link #promoUsage}） */
        private int promoCount;
        private int promoAmount;
        private int wipeCount;
        private int wipeAmount;
        /** 1.0.5 Batch 4A（3A）：结账动态会员价优惠，几单、让了多少 */
        private int memberPriceCount;
        private int memberPriceAmount;
    }

    /** 一个人今天出品后退了几份、多少钱（记在动手退的人头上） */
    @Data
    public static class VoidMadeLine {
        private Long userId;
        private int count;
        private int amount;
    }

    /** 老板工作台上的数。金额单位都是分 */
    @Data
    public static class BossBoard {
        /** 今天的营业日 */
        private LocalDate bizDate;
        /** 今天的营业日是星期几：1 周一 …… 7 周日 */
        private int weekday;
        /** 走势从几点画起：今天最早那一班开班的那个钟头。今天还没开过班是空（不画走势） */
        private LocalDateTime dayStart;
        /** 今天的实收 */
        private int today;
        /** 上周同一个营业日、到这个钟点为止的实收 */
        private int lastWeekSameTime;
        /** 本周（周一到今天）的实收 */
        private int week;
        /** 本月（1 号到今天）的实收 */
        private int month;
        /** 今天每个钟头的实收，从 dayStart 那个钟头排起；加起来等于今天的实收 */
        private List<Integer> hourly;
        /** 今天各种收款方式各收了多少。键：1 微信 2 支付宝 3 现金 4 团购券 */
        private Map<Integer, Integer> methods;
        /** 今天每个人的业绩。键是员工编号；客人自助是 0 */
        private Map<Long, Perf> staff;
        /** 今天结清了几张单：结清记录 − 反结账记录 */
        private int orderCount;
        /** 手动赠送：几份、多少（扣掉送了又退的；按优惠送的在 promoCount、promoAmount 里） */
        private int giftCount;
        private int giftAmount;
        /** 退单：全部，含出品后退 */
        private int voidCount;
        private int voidAmount;
        /** 其中出品后退：几份、多少 */
        private int voidMadeCount;
        private int voidMadeAmount;
        /** 今天谁出品后退了几份、多少钱，多的在前 */
        private List<VoidMadeLine> voidMadeBy;
        /** 预设优惠今天用了几次、让了多少（打折满减按结清的单，挂着让了 0 元的不算；加上按优惠送的酒） */
        private int promoCount;
        private int promoAmount;
        private int refundCount;
        private int refundAmount;
    }

}
