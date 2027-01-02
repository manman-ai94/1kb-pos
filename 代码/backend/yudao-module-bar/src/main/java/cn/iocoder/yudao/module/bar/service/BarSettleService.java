package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderSettleMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundMapper;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 结清记录：一张单每结清一次记一条（S，正），每反结账一次记一条（V，负）。只增不改。
 *
 * 记什么：
 * - 结清时写 S：当时的合计、整单优惠、套餐部分、团购优惠、应收，每样酒的样子（谁点的、收钱的几份、多少钱、单价、规格、
 *   被预设优惠让掉多少），提成按哪一刻的规则算（这张单第一次结清的时刻），班次、营业日、谁、几点。
 * - 整单优惠拆成五样，各让了多少（见 {@link #offs}）：手动打折、手动减免、预设优惠（打折、满减，整改 D）、抹零、团购优惠（整改 C），
 *   五样加起来 = 合计 − 应收。打折、减免、预设优惠、抹零只算在单点部分上，套餐部分不打折（见 BarPayService）。
 * - 四个位置各记是谁给的（整改 D）：rate_by 谁打的折、reduce_by 谁减的、wipe_by 谁抹的零、promo_by 谁用的预设优惠。
 *   交班单上每个人那一行按这四个人记（店长打了 7 折、店主顺手点了抹零：7 折记店长，抹掉的几毛记店主）。discount_by 不再写。
 * - 每样酒只存管钱的两种：单点（kind 0）和团购套餐那一行（kind 1，带上是哪个团购项目）；套餐里的杯（kind 2）金额是 0，不进来。
 *   整改 C 之前的老记录没有 kind，按单点算；没有套餐部分、团购优惠，读出来是 0。整改 D 之前的老记录每样酒没有 promoOff，当 0。
 * - 每样酒的 promoOff 从订单明细抄；明细上加起来不等于单上的 promo_off（老单补数据时只补了单上的合计），
 *   就把单上的按金额摊到每样收钱的单点上再抄（分毫不差）。
 * - 反结账时写 V：把被冲掉的那条 S 整条照抄（整个对象拷一份，再改编号、类型、指向谁、班次、营业日、谁、几点），ref_id 指向它。
 *   以后谁再给结清记录加栏，反结账自动跟着抄，不用改这里：不然反结账再结清后，优惠用量会多算一次、每个人的打折冲不掉。
 *   一条 S 只能被冲一次。
 * - 结清之后才退的款不在这张表里，记在退款上（bar_refund.settle_id），挂在这张单最后一条没被冲掉的 S 上。
 *
 * 为什么要存当时的样子：反结账之后单上的酒、优惠都会变，原来那天那班的数必须按当时的样子算，才能一分不动。
 * 所以每一条记录给了谁多少，只看它自己存下的样子，不看单子现在的样子。每个人、每一行分到多少只在 BarShareService 里摊。
 *
 * 业绩、提成、单数、份数、打折减免抹零、预设优惠用了几次，一律从这里算：
 * S 加，V 把它冲掉的那条 S 给的每一样都减掉，结清后的退款 R 按它挂的那条 S 的样子扣；各按自己的营业日或班次落在哪一段。
 * 结果：原来那天那班的数不动，差额（−V + 新的 S）正好落在改的那天那班；一张单一生加起来 = 最后那次结清 − 它之后的退款。
 * 结清后退过款的单不能反结账，所以 V 冲的就是 S 给的全部。
 */
@Service
public class BarSettleService {

    /** 客人自己扫码点的酒（以后才有）不算任何人的，记在这个编号下，跟提成那边一致 */
    public static final long SELF_ORDER = 0L;

    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarCreditTabMapper creditMapper;
    @Resource
    private BarPayCommissionService payCommissionService;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarStockService stockService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private org.springframework.context.ApplicationContext applicationContext;

    // ========== 写 ==========

    /** 结清时写一条 S，时间是现在。见 {@link #record(BarOrderDO, BarShiftLock.Held, LocalDateTime, boolean)} */
    public BarOrderSettleDO record(BarOrderDO order, BarShiftLock.Held held) {
        return record(order, held, LocalDateTime.now(), true);
    }

    public BarOrderSettleDO record(BarOrderDO order, BarShiftLock.Held held, LocalDateTime at) {
        return record(order, held, at, true);
    }

    /**
     * 结清时写一条 S（snapshotStock=false 用于签单回款补记结算行，不重复扣库存）。
     */
    public BarOrderSettleDO record(BarOrderDO order, BarShiftLock.Held held, LocalDateTime at, boolean snapshotStock) {
        int total = nz(order.getTotalAmount());
        int setPart = nz(order.getGrouponAmount());
        int grouponOff = nz(order.getGrouponOff());
        int rate = order.getDiscountRate() == null ? 100 : order.getDiscountRate();
        int reduce = nz(order.getReduceAmount());
        int promoOff = nz(order.getPromoOff());
        int memberPriceOff = nz(order.getMemberPriceOff());
        int voucherOff = nz(order.getVoucherDiscountAmount());
        boolean wipe = Boolean.TRUE.equals(order.getWipeZero());
        // 6.2 低消补差含在应收里，但它不是优惠：倒推各项优惠时先拿掉
        // 现算（这张单正在结清，还没有它自己的结清记录）；搭台的按整桌算，见 BarMinSpendService
        int minDiff = minSpendService.live(order);
        int rawPay = BarPayService.payable(total, setPart, rate, reduce, promoOff, memberPriceOff, wipe, grouponOff);
        int effVoucherOff = Math.min(Math.max(0, rawPay - setPart), voucherOff);
        int autoWipeOff = Boolean.TRUE.equals(order.getManualWipeTouched()) ? 0
                : Math.min(Math.max(0, rawPay - setPart - effVoucherOff), Math.max(0, nz(order.getAutoWipeOff())));
        int pay = order.getPayAmount() != null ? order.getPayAmount()
                : Math.max(setPart, rawPay - effVoucherOff - autoWipeOff) + minDiff;
        // 1.0.8 必改 18 + 1.1.0 自动抹零归因：自动抹零并入 wipeOff，保证各项优惠之和 + (pay - minDiff) == total 100% 恒等
        Offs offs = offs(total, setPart, rate, reduce, promoOff, memberPriceOff, effVoucherOff, wipe, grouponOff, pay - minDiff + autoWipeOff);
        LocalDateTime first = firstRuleAt(order.getId());

        BarOrderSettleDO s = new BarOrderSettleDO();
        s.setOrderId(order.getId());
        s.setType(BarOrderSettleDO.TYPE_SETTLE);
        s.setTableNo(order.getTableNo());
        s.setGuests(order.getGuests());
        s.setOpenedBy(order.getOpenedBy());
        s.setTotalAmount(total);
        s.setMinDiff(minDiff);
        // 1.5.0 #13（K7）：结清快照显式冻结桌台业绩起算门槛与双维度开关（绝不倒算历史旧单）
        s.setPerfThresholdFen(Math.max(0, nz(order.getPerfThresholdFen())));
        s.setPerfThresholdMkt(!Boolean.FALSE.equals(order.getPerfThresholdMkt()));
        s.setPerfThresholdWaiter(!Boolean.FALSE.equals(order.getPerfThresholdWaiter()));
        // 1.6.0 #18（老板拍板 A2）：签单下单当天即算业绩与提成，不随挂账回款/审核/反审/撤销变动，不再置 creditPending=true 也不再在回款日补插第二条 settle
        s.setCreditPending(false);
        s.setDiscountRate(rate);
        s.setReduceAmount(reduce);
        s.setWipeZero(wipe);
        s.setRateOff(offs.rateOff());
        s.setReduceOff(offs.reduceOff());
        s.setVoucherOff(offs.voucherOff());
        s.setPromoOff(offs.promoOff());
        s.setMemberPriceCardId(order.getMemberPriceCardId());
        s.setMemberPriceOff(memberPriceOff);
        s.setWipeOff(Math.addExact(offs.wipeOff(), autoWipeOff));
        s.setGrouponAmount(setPart);
        s.setGrouponOff(offs.grouponOff());
        s.setPayAmount(pay);
        // 0.6.4：这张单上会员卡扣了多少（这一截不算业绩、不算提成，见 BarShareService 开头第四部分）
        // 0.9.3：再拆出本金、赠送，抄下这一刻的"支付方式计提"开关、算好不计提的方式收了多少（M不），以后改开关不动这一条
        PayFreeze freeze = payFreeze(order.getId(), pay);
        s.setMemberPaid(freeze.memberPaid());
        s.setMemberPrincipalPaid(freeze.principal());
        s.setMemberGiftPaid(freeze.gift());
        s.setPayCommissionJson(freeze.rules().toJson());
        s.setPayNocommAmount(freeze.nocomm());
        s.setPayMethodSnapshotJson(BarEffectivePerf.PaymentSnap.toJson(freeze.snaps()));
        // 四个位置各记是谁给的（discount_by 不再写）
        s.setRateBy(order.getRateBy());
        s.setReduceBy(order.getReduceBy());
        s.setWipeBy(order.getWipeBy());
        s.setPromoBy(order.getPromoBy());
        s.setPromoId(order.getPromoId());
        s.setPromoName(order.getPromoName());
        List<BarOrderDO.AppliedPromo> applied = BarPromoService.effectiveAppliedPromos(order);
        if (!applied.isEmpty() && offs.promoOff() > 0) {
            List<BarOrderSettleDO.PromoSnap> snaps = new ArrayList<>();
            int sumSnap = 0;
            for (BarOrderDO.AppliedPromo ap : applied) {
                int aOff = nz(ap.getOff());
                if (ap.getPromoId() == null || aOff <= 0) {
                    continue;
                }
                BarOrderSettleDO.PromoSnap snap = new BarOrderSettleDO.PromoSnap();
                snap.setPromoId(ap.getPromoId());
                snap.setName(ap.getName());
                snap.setOff(aOff);
                snap.setBy(ap.getBy());
                snaps.add(snap);
                sumSnap += aOff;
            }
            if (!snaps.isEmpty()) {
                // 若因历史单或手动边界导致合计与 offs.promoOff 有微差，单条/多条统一守恒重摊保总额闭合
                int targetOff = Math.max(0, offs.promoOff());
                if (sumSnap != targetOff) {
                    if (snaps.size() == 1) {
                        snaps.get(0).setOff(targetOff);
                    } else {
                        Map<Long, Integer> weights = new LinkedHashMap<>();
                        for (int i = 0; i < snaps.size(); i++) {
                            weights.put((long) i, sumSnap > 0 ? nz(snaps.get(i).getOff()) : 1);
                        }
                        Map<Long, Integer> shares = BarShareService.allocate(targetOff, weights);
                        for (int i = 0; i < snaps.size(); i++) {
                            snaps.get(i).setOff(shares.getOrDefault((long) i, 0));
                        }
                        org.slf4j.LoggerFactory.getLogger(BarSettleService.class)
                                .warn("[BarSettleService] orderId={} promos_json sum={} != settle promoOff={}, reallocated",
                                        order.getId(), sumSnap, targetOff);
                    }
                }
                s.setPromosJson(snaps);
            }
        }
        s.setItems(snapshot(order.getId(), offs.promoOff()));
        s.setStockSnapshotJson(snapshotStock ? snapshotStockJson(order.getId()) : "{}");
        s.setRuleAt(first != null ? first : at);
        s.setShiftId(held == null ? null : held.id());
        s.setBizDate(held == null ? bizDayService.today() : held.bizDate());
        s.setOperatedBy(SecurityFrameworkUtils.getLoginUserId());
        s.setOperatedAt(at);
        settleMapper.insert(s);
        // 1.6.0 #16：结账不再实时生成 XS 库存单，保留 stockSnapshotJson 快照，由当日日结按门店参数统一汇总生成
        return s;
    }

    /** 1.6.0 #18：原位全退作废未回款签单时，标记对应结清快照为 credit_pending=true，原子归零作废签单的业绩/单数/优惠且不双扣同单现金退款 */
    public void markCreditVoidedInTx(Long settleId) {
        if (settleId == null) {
            return;
        }
        settleMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getId, settleId)
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .set(BarOrderSettleDO::getCreditPending, true));
    }

    /**
     * 反结账时写一条 V：把 settle（这张单最后一条没被冲掉的 S）整条照抄一份冲掉它（含套餐部分、团购优惠、预设优惠、四个给优惠的人、
     * 每样酒的全部项）。只改编号（清空，插的时候新给）、类型、ref_id，班次、营业日、谁、几点是这一次的：
     * held 是这次反结账按住的那一班（没班时是空，营业日按现在往前推 6 小时）。以后给结清记录加栏，这里不用跟着改。
     * 调用前这张单已经锁住。同一条 S 冲第二次会撞唯一索引（整个事务回滚）。返回写下的这一条。
     */
    public BarOrderSettleDO reverse(BarOrderSettleDO settle, BarShiftLock.Held held) {
        return reverse(settle, held, true);
    }

    /** 1.1.4 P1-1：支持转单双已结单延后合并按 product_id ASC 一次性加锁冲回，杜绝 AB-BA 死锁 */
    public BarOrderSettleDO reverse(BarOrderSettleDO settle, BarShiftLock.Held held, boolean postStockNow) {
        if (settle == null || !Integer.valueOf(BarOrderSettleDO.TYPE_SETTLE).equals(settle.getType())) {
            throw new IllegalArgumentException("只能冲掉结清记录");
        }
        LocalDateTime now = LocalDateTime.now();
        BarOrderSettleDO v = new BarOrderSettleDO();
        BeanUtils.copyProperties(settle, v);
        // 创建人、创建时间这几样由底座在插的时候填；删除标记照新记录
        v.clean();
        v.setDeleted(null);
        v.setId(null);
        v.setType(BarOrderSettleDO.TYPE_REOPEN);
        v.setRefId(settle.getId());
        v.setGrouponAmount(nz(settle.getGrouponAmount()));
        v.setGrouponOff(nz(settle.getGrouponOff()));
        v.setVoucherOff(nz(settle.getVoucherOff()));
        v.setPromoOff(nz(settle.getPromoOff()));
        v.setPromosJson(settle.getPromosJson() == null ? null : new ArrayList<>(settle.getPromosJson()));
        v.setMemberPriceOff(nz(settle.getMemberPriceOff()));
        v.setPerfThresholdFen(Math.max(0, nz(settle.getPerfThresholdFen())));
        v.setPerfThresholdMkt(!Boolean.FALSE.equals(settle.getPerfThresholdMkt()));
        v.setPerfThresholdWaiter(!Boolean.FALSE.equals(settle.getPerfThresholdWaiter()));
        v.setItems(settle.getItems() == null ? new ArrayList<>() : new ArrayList<>(settle.getItems()));
        v.setShiftId(held == null ? null : held.id());
        v.setBizDate(held == null ? bizDayService.today() : held.bizDate());
        v.setOperatedBy(SecurityFrameworkUtils.getLoginUserId());
        v.setOperatedAt(now);
        settleMapper.insert(v);
        // 1.6.0 #16：反结账不再实时生成 TL 冲回单，由当日日结按门店参数统一净额汇总生成
        return v;
    }

    public void postReopenStockBatch(List<BarStockService.ReopenPair> pairs) {
        // 1.6.0 #16：反结账/转单反结不再实时生成库存单，统一于日结净额汇总
    }

    /**
     * 1.3.0 Slice 3：原位改收款方式后（仅限本班未交班、未退款单），在订单锁事务内同步刷新该单最新未冲掉结清快照的支付方式冻结数据，
     * 确保实收渠道、交班单与业绩扣减三方口径 100% 闭合。
     */
    public void refreshPayFreezeInTx(Long orderId) {
        refreshPayFreezeInTx(orderId, null);
    }

    /**
     * 1.3.0 Slice 3（Helium P1-1 / Carbon P1-1）：原位改收款方式后（仅限本班未交班、未退款单），
     * 在订单锁事务内精准刷新该笔被修改收款在最新结清快照中的 PaymentSnap，绝不覆盖同单其余已结清收款的冻结占比。
     */
    public void refreshPayFreezeInTx(Long orderId, Long changedPaymentId) {
        BarOrderSettleDO latest = latestSettle(orderId);
        if (latest == null) {
            return;
        }
        int pay = nz(latest.getPayAmount());
        List<BarEffectivePerf.PaymentSnap> existing = BarEffectivePerf.PaymentSnap.parseList(latest.getPayMethodSnapshotJson());
        if (changedPaymentId != null && !existing.isEmpty()) {
            BarPaymentDO changed = paymentMapper.selectById(changedPaymentId);
            if (changed != null && Integer.valueOf(BarPaymentDO.STATUS_RECEIVED).equals(changed.getStatus())) {
                BarMemberHook memberHook = applicationContext.getBeansOfType(BarMemberHook.class).values().stream().findFirst().orElse(null);
                BarEffectivePerf.Rules rules = payCommissionService.current();
                BarEffectivePerf.PaymentSnap refreshed = buildPaymentSnap(changed, rules, memberHook);
                List<BarEffectivePerf.PaymentSnap> next = new ArrayList<>(existing.size());
                boolean replaced = false;
                for (BarEffectivePerf.PaymentSnap s : existing) {
                    if (changedPaymentId.equals(s.paymentId())) {
                        if (refreshed != null) {
                            next.add(refreshed);
                        }
                        replaced = true;
                    } else {
                        next.add(s);
                    }
                }
                if (!replaced && refreshed != null) {
                    next.add(refreshed);
                }
                int nocomm = BarEffectivePerf.nocommOfSnaps(next, pay);
                settleMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderSettleDO>()
                        .eq(BarOrderSettleDO::getId, latest.getId())
                        .set(BarOrderSettleDO::getPayNocommAmount, nocomm)
                        .set(BarOrderSettleDO::getPayMethodSnapshotJson, BarEffectivePerf.PaymentSnap.toJson(next)));
                return;
            }
        }
        PayFreeze freeze = payFreeze(orderId, pay);
        settleMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getId, latest.getId())
                .set(BarOrderSettleDO::getPayCommissionJson, freeze.rules().toJson())
                .set(BarOrderSettleDO::getPayNocommAmount, freeze.nocomm())
                .set(BarOrderSettleDO::getPayMethodSnapshotJson, BarEffectivePerf.PaymentSnap.toJson(freeze.snaps())));
    }

    /**
     * 0.9.3 → 1.3.0 Slice 3（Helium P0-2 / P1-1 / Carbon P1-1）：结清那一刻逐笔冻结收款快照。
     * 1.3.0+ 收款单（payMethodId != null && perfRatio != null）严格以收款入账瞬间冻结的 p.getPerfRatio() 为准，
     * 杜绝改配置倒算预收款或反结账连坐历史已收笔；仅历史老未结单（payMethodId == null）回退查当前配置/旧规则。
     */
    private PayFreeze payFreeze(Long orderId, int pay) {
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .orderByAsc(BarPaymentDO::getId));
        BarMemberHook memberHook = applicationContext.getBeansOfType(BarMemberHook.class).values().stream().findFirst().orElse(null);
        BarEffectivePerf.Rules rules = payCommissionService.current();
        int memberSum = 0;
        int principalSum = 0;
        int giftSum = 0;
        List<BarEffectivePerf.PaymentSnap> snaps = new ArrayList<>();
        for (BarPaymentDO p : pays) {
            BarEffectivePerf.PaymentSnap snap = buildPaymentSnap(p, rules, memberHook);
            if (snap == null) {
                continue;
            }
            if (snap.legacyMethod() == BarPaymentDO.METHOD_MEMBER) {
                memberSum += snap.netAmt();
                principalSum += snap.memberPrincipal();
                giftSum += snap.memberGift();
            }
            snaps.add(snap);
        }
        // L3 Helium P1-3：在桌按单挂账/已回款挂账不写 bar_payment（守住不进营业实收与盲盘红线），结清冻结快照补录挂账条目（负 ID 防撞真实收款、countInRev=false、perfRatio=100 遵循 v1.6.0 #18 A2）
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> creditTabs = creditMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId, orderId)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID)
                        .orderByAsc(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getId));
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO ct : creditTabs) {
            int ctAmt = nz(ct.getAmount());
            if (ctAmt <= 0) {
                continue;
            }
            boolean repaid = Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(ct.getStatus());
            String rName = ct.getRepaidPayMethodName() != null && !ct.getRepaidPayMethodName().isBlank()
                    ? ct.getRepaidPayMethodName().trim() : null;
            String label = repaid ? (rName != null ? "挂账已回(" + rName + ")" : "挂账(已回)") : "挂账";
            snaps.add(new BarEffectivePerf.PaymentSnap(
                    ct.getId() != null ? -ct.getId() : null,
                    BarPaymentDO.METHOD_CUSTOM,
                    null,
                    null,
                    label,
                    ctAmt,
                    false,
                    100,
                    0,
                    0,
                    0));
        }
        int member = (int) Math.max(0, Math.min((long) memberSum, Math.max(pay, 0)));
        int gift = Math.min(giftSum, member);
        int principal = member - gift;
        int nocomm = BarEffectivePerf.nocommOfSnaps(snaps, pay);
        return new PayFreeze(member, principal, gift, rules, nocomm, snaps);
    }

    private BarEffectivePerf.PaymentSnap buildPaymentSnap(BarPaymentDO p, BarEffectivePerf.Rules rules, BarMemberHook memberHook) {
        int netAmt = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
        if (netAmt <= 0) {
            return null;
        }
        int legacyMethod = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO pm = p.getPayMethodId() != null
                ? payMethodService.getIncludeDeleted(p.getPayMethodId())
                : payMethodService.findByLegacy(legacyMethod, p.getGrouponPlatform());
        int perfRatio;
        if (p.getPayMethodId() != null && p.getPerfRatio() != null) {
            perfRatio = p.getPerfRatio();
        } else if (pm != null && pm.getPerfRatio() != null) {
            perfRatio = pm.getPerfRatio();
        } else {
            perfRatio = p.getPerfRatio() != null ? p.getPerfRatio() : (rules.comm(legacyMethod) ? 100 : 0);
        }
        int giftRatio = legacyMethod == BarPaymentDO.METHOD_MEMBER
                ? (pm != null && pm.getMemberGiftPerfRatio() != null ? pm.getMemberGiftPerfRatio() : (rules.memberGift() ? 100 : 0))
                : 0;
        String name = BarPayMethodService.displayName(
                p.getPayMethodName() != null ? p.getPayMethodName() : (pm == null ? null : pm.getName()),
                legacyMethod, p.getGrouponPlatform());
        boolean countInRev = p.countsInRevenue();
        int mp = 0;
        int mg = 0;
        if (legacyMethod == BarPaymentDO.METHOD_MEMBER) {
            if (memberHook != null && p.getId() != null) {
                int[] sp = memberHook.spendSplitOfPayments(List.of(p.getId()));
                if (sp != null && sp.length >= 2 && sp[0] + sp[1] == netAmt) {
                    mp = Math.max(0, sp[0]);
                    mg = Math.max(0, sp[1]);
                } else {
                    mp = netAmt;
                }
            } else {
                mp = netAmt;
            }
        }
        return new BarEffectivePerf.PaymentSnap(
                p.getId(), legacyMethod, p.getGrouponPlatform(), p.getPayMethodId(),
                name, netAmt, countInRev, perfRatio, giftRatio, mp, mg);
    }

    private record PayFreeze(int memberPaid, int principal, int gift, BarEffectivePerf.Rules rules, int nocomm,
                             List<BarEffectivePerf.PaymentSnap> snaps) {
    }

    /**
     * 这张单现在每样酒的样子：收钱的份数 = 点的 − 退的 − 送的，金额 = 单价 × 收钱的份数，单价、规格、被预设优惠让掉多少照抄。
     * 只要管钱的两种：单点和团购套餐那一行（带上 kind、哪个团购项目）；套餐里的杯金额是 0，不进来。套餐那一行的 promoOff 是 0。
     * orderPromoOff 是单上的预设优惠合计：明细上的加起来对不上（老单补数据时只补了单上的合计、还没重算过），
     * 就把它按金额摊到每样收钱的单点上（分毫不差，BarShareService.allocate）
     */
    /** 1.1.0 Batch 3 Helium P0-1/P1-12：固化本单管库存酒水净消费基准数量快照（仅单品与套餐子杯 KIND_IN_SET，跳过套餐父行） */
    private String snapshotStockJson(Long orderId) {
        List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId));
        if (rows.isEmpty()) return "{}";
        Set<Long> pids = rows.stream().map(BarOrderItemDO::getProductId)
                .filter(id -> id != null && id > 0).collect(Collectors.toSet());
        if (pids.isEmpty()) return "{}";
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO> managed = productMapper.selectBatchIds(pids).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .collect(Collectors.toMap(cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO::getId, p -> p, (a, b) -> a));
        if (managed.isEmpty()) return "{}";
        Map<String, Long> snap = new TreeMap<>();
        for (BarOrderItemDO oi : rows) {
            if (oi.getProductId() == null || !managed.containsKey(oi.getProductId())) continue;
            if (BarOrderItemDO.kindOf(oi.getKind()) == BarOrderItemDO.KIND_SET || Boolean.TRUE.equals(oi.getIsCombo())) continue;
            int netQty = Math.max(0, nz(oi.getQuantity()) - nz(oi.getVoidQuantity()));
            if (netQty <= 0) continue;
            int ratio = oi.getUnitRatio() != null && oi.getUnitRatio() >= 1 ? oi.getUnitRatio() : 1;
            snap.merge(String.valueOf(oi.getProductId()), (long) netQty * ratio, Long::sum);
        }
        return snap.isEmpty() ? "{}" : cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(snap);
    }

    private List<BarOrderSettleDO.Item> snapshot(Long orderId, int orderPromoOff) {
        List<BarOrderSettleDO.Item> items = new ArrayList<>();
        List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId).orderByAsc(BarOrderItemDO::getId));
        // 0.9.3：每款商品这一刻"是否计提"（酒单上删掉的、查不到的当计提）
        Set<Long> productIds = new HashSet<>();
        rows.forEach(r -> {
            if (r.getProductId() != null && r.getProductId() > 0) {
                productIds.add(r.getProductId());
            }
        });
        Set<Long> noComm = new HashSet<>();
        Set<Long> noOrderPerf = new HashSet<>();
        if (!productIds.isEmpty()) {
            productMapper.selectBatchIds(productIds).forEach(p -> {
                if (Boolean.FALSE.equals(p.getCommissionable())) {
                    noComm.add(p.getId());
                }
                if (Boolean.FALSE.equals(p.getCountOrderPerf())) {
                    noOrderPerf.add(p.getId());
                }
            });
        }
        for (BarOrderItemDO row : rows) {
            int kind = BarOrderItemDO.kindOf(row.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int chargeQty = row.getQuantity() - nz(row.getVoidQuantity()) - nz(row.getGiftQuantity());
            int amount = Math.multiplyExact(row.getUnitPrice(), chargeQty);
            BarOrderSettleDO.Item item = new BarOrderSettleDO.Item();
            item.setItemId(row.getId());
            item.setProductId(row.getProductId());
            item.setProductName(row.getProductName());
            item.setSpecText(row.getSpecText());
            item.setUnitPrice(row.getUnitPrice());
            item.setOrderedBy(row.getOrderedBy());
            item.setChargeQty(chargeQty);
            item.setAmount(amount);
            // 预设优惠与 3A 动态会员价只落在单点上，夹在 0 和金额之间
            int itemPromo = kind == BarOrderItemDO.KIND_NORMAL ? Math.max(0, Math.min(nz(row.getPromoOff()), Math.max(amount, 0))) : 0;
            item.setPromoOff(itemPromo);
            int itemMemberOff = kind == BarOrderItemDO.KIND_NORMAL
                    ? Math.max(0, Math.min(nz(row.getMemberPriceOff()), Math.max(0, amount - itemPromo))) : 0;
            item.setMemberOff(itemMemberOff);
            item.setMemberPayPolicy(kind == BarOrderItemDO.KIND_SET
                    ? BarOrderItemDO.MEMBER_PAY_FORBIDDEN : BarMemberPricingService.clampPolicy(row.getMemberPayPolicy()));
            item.setKind(kind);
            item.setGrouponId(kind == BarOrderItemDO.KIND_SET ? row.getGrouponId() : null);
            // 套餐那一行没有酒款，当计提；单点的抄酒单上这一刻的开关
            item.setCommissionable(kind == BarOrderItemDO.KIND_SET || row.getProductId() == null || !noComm.contains(row.getProductId()));
            // 1.3.0 Slice 4（Carbon P1-3）：结清冻结服务员点单业绩开关（与营销开关彻底独立）
            item.setCountOrderPerf(kind == BarOrderItemDO.KIND_SET
                    ? !Boolean.FALSE.equals(row.getCountOrderPerf())
                    : (row.getProductId() == null || !noOrderPerf.contains(row.getProductId())));
            // 1.1.2 #10：促销员与促销提成快照（仅单点携带）
            if (kind == BarOrderItemDO.KIND_NORMAL && row.getPromoterId() != null) {
                item.setPromoterId(row.getPromoterId());
                item.setPromoterName(row.getPromoterName());
                item.setPromoCommMode(row.getPromoCommMode());
                item.setPromoCommAmount(row.getPromoCommAmount());
                item.setPromoCommRateBp(row.getPromoCommRateBp());
            }
            items.add(item);
        }
        long sum = items.stream().mapToLong(i -> nz(i.getPromoOff())).sum();
        if (sum != Math.max(orderPromoOff, 0)) {
            // 兜底：按金额摊到每样收钱的单点上（摊不出去的就都是 0）
            Map<Long, Integer> weights = new HashMap<>();
            for (int i = 0; i < items.size(); i++) {
                BarOrderSettleDO.Item item = items.get(i);
                if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_NORMAL && nz(item.getAmount()) > 0) {
                    weights.put((long) i, item.getAmount());
                }
            }
            int spread = (int) Math.min(Math.max(orderPromoOff, 0), weights.values().stream().mapToLong(Integer::longValue).sum());
            Map<Long, Integer> shares = BarShareService.allocate(spread, weights);
            for (int i = 0; i < items.size(); i++) {
                BarOrderSettleDO.Item item = items.get(i);
                if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_NORMAL) {
                    item.setPromoOff(Math.min(shares.getOrDefault((long) i, 0), Math.max(nz(item.getAmount()), 0)));
                }
            }
        }
        return items;
    }

    // ========== 查 ==========

    /** 这张单最后一条还没被冲掉的结清记录。没结清过、或者最后那次已经被反结账冲掉了（反结账中），就是空 */
    public BarOrderSettleDO latestSettle(Long orderId) {
        List<BarOrderSettleDO> list = listByOrder(orderId);
        Set<Long> reversed = list.stream().filter(BarSettleService::isReopen)
                .map(BarOrderSettleDO::getRefId).collect(Collectors.toSet());
        for (int i = list.size() - 1; i >= 0; i--) {
            BarOrderSettleDO s = list.get(i);
            if (isSettle(s) && !reversed.contains(s.getId())) {
                return s;
            }
        }
        return null;
    }

    /** 这张单第一次结清的时刻：提成按这一刻生效的规则算。没结清过是空 */
    public LocalDateTime firstRuleAt(Long orderId) {
        BarOrderSettleDO first = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, orderId).eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .orderByAsc(BarOrderSettleDO::getId).last("LIMIT 1"));
        if (first == null) {
            return null;
        }
        return first.getRuleAt() != null ? first.getRuleAt() : first.getOperatedAt();
    }

    /**
     * 一段营业日里（两头都含）算数的结清和反结账记录，按先后。算单数、业绩、提成、优惠都用它。
     * 签单没回款的那一条不在里面（2026-12-10，Gemini 验收第 3 项）：回款那天另记的那一条才在。
     */
    public List<BarOrderSettleDO> listByDates(DateRange range) {
        return settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .ge(BarOrderSettleDO::getBizDate, range.from()).le(BarOrderSettleDO::getBizDate, range.to())
                .eq(BarOrderSettleDO::getCreditPending, false)
                .orderByAsc(BarOrderSettleDO::getId));
    }

    /** 同上，但签单没回款的那一条也带上：只给"今日订单"用（单子要看得到、找得到），算数的地方别用 */
    public List<BarOrderSettleDO> listByDatesAll(DateRange range) {
        return settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .ge(BarOrderSettleDO::getBizDate, range.from()).le(BarOrderSettleDO::getBizDate, range.to())
                .orderByAsc(BarOrderSettleDO::getId));
    }

    /** 某一班里算数的结清和反结账记录，按先后（签单没回款的那一条不在里面） */
    public List<BarOrderSettleDO> listByShift(Long shiftId) {
        if (shiftId == null) {
            return new ArrayList<>();
        }
        return settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getShiftId, shiftId).eq(BarOrderSettleDO::getCreditPending, false).orderByAsc(BarOrderSettleDO::getId));
    }

    /** 一张单的全部结清和反结账记录，按先后 */
    public List<BarOrderSettleDO> listByOrder(Long orderId) {
        if (orderId == null) {
            return new ArrayList<>();
        }
        return settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, orderId).orderByAsc(BarOrderSettleDO::getId));
    }

    /** 这几条结清记录里，后来被反结账冲掉了的是哪几条 */
    public Set<Long> reversed(Collection<Long> settleIds) {
        if (CollUtil.isEmpty(settleIds)) {
            return new HashSet<>();
        }
        return settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_REOPEN).in(BarOrderSettleDO::getRefId, settleIds))
                .stream().map(BarOrderSettleDO::getRefId).collect(Collectors.toSet());
    }

    /** 这几条结清记录，各自之后又退掉了多少（结清之后的退款挂在哪一次结清上）。键是结清记录的编号，没退过的不在里面 */
    public Map<Long, Integer> refundsAgainst(Collection<Long> settleIds) {
        Map<Long, Integer> sums = new HashMap<>();
        if (CollUtil.isEmpty(settleIds)) {
            return sums;
        }
        refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>().in(BarRefundDO::getSettleId, settleIds))
                .forEach(r -> sums.merge(r.getSettleId(), r.getAmount(), Integer::sum));
        return sums;
    }

    // ========== 算 ==========

    /** 这张单是不是反结账中：进行中，而且反结账过 */
    public static boolean inReopen(BarOrderDO order) {
        return order != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())
                && order.getReopenCount() != null && order.getReopenCount() > 0;
    }

    public static boolean isSettle(BarOrderSettleDO s) {
        return Integer.valueOf(BarOrderSettleDO.TYPE_SETTLE).equals(s.getType());
    }

    public static boolean isReopen(BarOrderSettleDO s) {
        return Integer.valueOf(BarOrderSettleDO.TYPE_REOPEN).equals(s.getType());
    }

    /** 结清记录算数时的正负：结清 +1，反结账 −1 */
    public static int sign(BarOrderSettleDO s) {
        return isReopen(s) ? -1 : 1;
    }

    /**
     * 打折、减免、预设优惠、抹零、团购优惠各让掉多少（算法跟 BarPayService 一样：先乘后加 50 再整除 100）。
     * 前四样只算在单点部分 N = 合计 − 套餐部分 上，按这个先后：打折后 = N × 折扣；减完减免（最少到 0）；减完预设优惠让的（最少到 0）；
     * 抹零。各让掉的是实际减下去的（减免、预设优惠减到 0 就不再减）；团购优惠照抄。
     * 五样加起来正好 = 合计 − 应收：单点应收从应收倒推（应收 − 套餐部分 + 团购优惠）。抹零的单，抹零让掉的是减完预设优惠后到单点应收的差；
     * 不抹零的单，抹零让掉 0，最后那一样（有预设优惠时是它，没有时是减免）补齐对不上的零头（照理是 0）。
     * 没有预设优惠的单，跟整改 D 之前一样；没有套餐、没有代金券的单，跟整改 C 之前一样。
     */
    public static Offs offs(int total, int grouponAmount, int rate, int reduce, int promoOff, boolean wipe, int grouponOff, int pay) {
        return offs(total, grouponAmount, rate, reduce, promoOff, 0, wipe, grouponOff, pay);
    }

    public static Offs offs(int total, int grouponAmount, int rate, int reduce, int promoOff, int memberPriceOff, boolean wipe, int grouponOff, int pay) {
        return offs(total, grouponAmount, rate, reduce, promoOff, memberPriceOff, 0, wipe, grouponOff, pay);
    }

    /** 1.0.8 必改 18：按 normal -> rate -> reduce -> promoOff -> wipeZero -> voucherOff 严格顺序归因，绝不把 voucherOff 混入 reduce 吞掉 promoOff/wipeOff */
    public static Offs offs(int total, int grouponAmount, int rate, int reduce, int promoOff, int memberPriceOff, int voucherOff, boolean wipe, int grouponOff, int pay) {
        long normal = Math.max(0L, (long) total - grouponAmount - Math.max(memberPriceOff, 0));
        long afterRate = (Math.multiplyExact(normal, rate) + 50L) / 100L;
        long afterReduce = Math.max(0L, afterRate - Math.max(reduce, 0));
        long afterPromo = Math.max(0L, afterReduce - Math.max(promoOff, 0));
        long normalPay = (long) pay - grouponAmount + grouponOff;
        long rateOff = normal - afterRate;
        long reduceOff;
        long promo;
        long wipeOff;
        long voucher;
        if (voucherOff > 0) {
            long afterWipe = wipe ? (afterPromo - afterPromo % 100L) : afterPromo;
            reduceOff = afterRate - afterReduce;
            promo = afterReduce - afterPromo;
            wipeOff = afterPromo - afterWipe;
            voucher = Math.max(0L, afterWipe - normalPay);
        } else if (wipe) {
            reduceOff = afterRate - afterReduce;
            promo = afterReduce - afterPromo;
            wipeOff = afterPromo - normalPay;
            voucher = 0L;
        } else if (promoOff > 0) {
            reduceOff = afterRate - afterReduce;
            promo = afterReduce - normalPay;
            wipeOff = 0L;
            voucher = 0L;
        } else {
            reduceOff = afterRate - normalPay;
            promo = 0L;
            wipeOff = 0L;
            voucher = 0L;
        }
        return new Offs(Math.toIntExact(rateOff), Math.toIntExact(reduceOff), Math.toIntExact(promo),
                Math.toIntExact(wipeOff), grouponOff, Math.toIntExact(voucher));
    }

    /**
     * 一条结清记录里，每个人收钱的酒一共多少钱（BarShareService.split 的单数按它数）。
     * 只看这条记录存下的样子。键是点单的人；客人自己扫码点的记在 {@link #SELF_ORDER} 下。金额是 0 的人也在里面（单数只算大于 0 的）
     */
    public static Map<Long, Integer> weights(BarOrderSettleDO settle) {
        Map<Long, Integer> weights = new HashMap<>();
        if (settle.getItems() != null) {
            for (BarOrderSettleDO.Item item : settle.getItems()) {
                long userId = item.getOrderedBy() == null ? SELF_ORDER : item.getOrderedBy();
                weights.merge(userId, nz(item.getAmount()), Integer::sum);
            }
        }
        return weights;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 手动打折、手动减免、预设优惠（打折、满减）、抹零、团购优惠、门店代金券各让掉多少，单位：分 */
    public record Offs(int rateOff, int reduceOff, int promoOff, int wipeOff, int grouponOff, int voucherOff) {

        public Offs(int rateOff, int reduceOff, int promoOff, int wipeOff, int grouponOff) {
            this(rateOff, reduceOff, promoOff, wipeOff, grouponOff, 0);
        }

        /** 优惠：打折、减免、预设优惠、抹零、代金券（团购优惠单独算，不在里面） */
        public int total() {
            return rateOff + reduceOff + promoOff + wipeOff + voucherOff;
        }

    }

}
