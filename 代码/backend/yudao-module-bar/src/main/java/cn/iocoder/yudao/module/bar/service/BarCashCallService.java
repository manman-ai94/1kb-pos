package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarLiveEventMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 外场呼吧台收现金（0.6.0-Batch1，6.3"服务员不收银、现金收口到吧台"）。单独一个服务，不往 BarPayService 里加。
 *
 * - 呼叫：客人要付现金，外场的人在这张桌上点"客人付现金 · 呼吧台"。人人能点（外场本来就不能自己收现金）。
 *   记成一条"待收现金"（挂在顶部任务那张表上，kind 是 cash；金额是呼叫那一刻单点部分还差多少，只是给吧台看的）。
 *   一张单同时只挂一条：已经挂着就原样返回。单子不在桌上、已经结清、没有要收的钱，都呼不了。
 * - 吧台确认入箱：要"经手现金和挂账"。收的是确认这一刻这张单单点部分还差的数（中间客人又加了酒、或者扫码付了一部分，都按最新的算），
 *   记成一笔现金收款，正好收齐就结清、桌子直接空出来（6.3 没有"待清台"）。
 *   这张单这时候已经不差钱了（比如客人改成扫码付清了）：只把这一条划掉，不收钱。
 * - 撤掉一条：呼错了、客人改扫码了。呼的人自己或者能经手现金的人都能撤。
 * - 待收现金的清单只给能经手现金的人看；顶部任务（/bar/live/list）里不出这一类，也不能用"认领"把它划掉（那样钱没收就没了）。
 *
 * 锁的顺序：确认时先锁单（事务里的第一件事），再用加锁读看这一条还在不在，这之前不做普通读。
 *
 * 0.9.3（交接单 #8、第 ⑦ 项 1–3）：
 * - 呼叫可带 amount（分）和 itemIds：
 *   · 都不带：整单现金，金额 = 确认那一刻这张单还差的（跟原来一样）；
 *   · 带 amount（组合付：客人先扫码付一部分，扫码到账后剩的现金）：确认时收 min(amount, 那一刻还差的)；
 *     amount 正好等于呼叫那一刻还差的，就当整单（之后客人又加了酒，确认时照最新的全收）；
 *   · 带 itemIds（按品分账）：只收这几样还没付的钱（跟 /bar/pay/pay-items 同一个算法），确认时按那一刻最新的算，收完把这几样标成已付；
 *     同时带 amount 的，再跟 amount 取小的。
 * - 这张单还有扫码没到账（待付的微信、支付宝）时不让推：组合付要等扫码真到账了才推剩下的现金（扫码取消了也绝不会先生成一条）。
 * - 同一张单重复推：更新同一条（金额、勾的几样换成这次的），不另生成。
 * - 推单只是一条提醒，不算实收、不进钱箱；吧台确认入箱时才记一笔现金收款（BarPayService），才进这一班的现金。
 * - 换桌：清单里的桌号读单子现在的桌号，跟着走；并台、撤台、结清后单子不在桌上了：清单里不再出，顺手把那一条划掉（不留孤儿卡）。
 */
@Service
public class BarCashCallService {

    public static final String KIND_CASH = "cash";

    @Resource
    private BarLiveEventMapper eventMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarLiveService liveService;
    @Resource
    private BarPayService payService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarOrderService orderService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper paymentMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper itemMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper batchMapper;

    /** 呼吧台收现金（整单）。回这一条的编号 */
    public Long call(Long orderId) {
        return call(orderId, null, null);
    }

    /**
     * 0.9.3 呼吧台收现金，可带金额（组合付剩的现金）、勾的几样（按品分账）。回这一条的编号。
     * 同一张单已经挂着一条：更新那一条（不另生成）
     */
    public Long call(Long orderId, Integer amount, List<Long> itemIds) {
        return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            BarOrderDO order = lock(orderId);
            if (order.getStatus() != BarOrderDO.STATUS_OPEN || order.getOpenKey() == null) {
                throw exception(CASH_CALL_ORDER_INVALID);
            }
            // P1-9：挂审期间提前在呼叫吧台收现金这一步拦截，避免外场先收现后入箱失败产生盲盘差额
            voidApprovalService.requireNoPending(orderId);
            // 0.9.3 第 ⑦ 项 1：扫码还没到账（客人可能取消）时不推剩下的现金
            long pendingScan = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, orderId).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)
                    .in(BarPaymentDO::getMethod, BarPaymentDO.METHOD_WECHAT, BarPaymentDO.METHOD_ALIPAY));
            if (pendingScan > 0) {
                throw exception(CASH_CALL_SCAN_PENDING);
            }
            String items = itemsMark(itemIds);
            int due = payService.quote(order).getNormalDue();
            int target = items == null ? due : Math.min(due, itemsDue(orderId, items));
            if (target <= 0) {
                throw exception(CASH_CALL_NOTHING);
            }
            Integer cash = null;
            if (amount != null) {
                if (amount <= 0 || amount > target) {
                    throw exception(CASH_CALL_AMOUNT_INVALID, yuan(target));
                }
                // 按品分账呼叫现金不允许传小于勾选项总额的零散金额（否则无法标已付且重呼会重复收款）
                if (items != null && amount < target) {
                    throw exception(CASH_CALL_AMOUNT_INVALID, yuan(target));
                }
                // 正好是还差的全部：置 null（整单按最新还差全收；按品分账走 payItems 标已付并写 markItems）
                cash = amount == target ? null : amount;
            }
            int show = cash != null ? cash : target;
            String title = order.getTableNo() + " 客人付现金 ¥" + yuan(show) + " · 请吧台收款";
            BarLiveEventDO had = eventMapper.selectOne(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getOrderId, orderId)
                    .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN).last("LIMIT 1 FOR UPDATE"));
            // 1.0.1 Helium P1-#2：按品分账呼叫只标记勾选明细所属批次的 cashCalled，绝不误停同桌无关未结批次倒计时
            List<Long> calledBatchIds = items == null ? null : batchIdsOfItems(orderId, items);
            if (had != null) {
                // 重复推：幂等更新同一条，并刷新创建时间、呼叫人与 creator，防超 24h 旧呼单重呼隐身或新呼叫人无法撤回
                Long me = SecurityFrameworkUtils.getLoginUserId();
                String who = staffNameService.getNickname(me);
                eventMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getId, had.getId())
                        .set(BarLiveEventDO::getRefId, (long) show)
                        .set(BarLiveEventDO::getTableNo, order.getTableNo() == null ? "" : order.getTableNo())
                        .set(BarLiveEventDO::getTitle, title)
                        .set(BarLiveEventDO::getSub, (who == null ? "" : who + " ") + "呼叫")
                        .set(BarLiveEventDO::getCreator, me == null ? had.getCreator() : String.valueOf(me))
                        .set(BarLiveEventDO::getCreateTime, LocalDateTime.now())
                        .set(BarLiveEventDO::getCashAmount, cash)
                        .set(BarLiveEventDO::getCashItems, items));
                orderService.markPrepayCashCalled(orderId, calledBatchIds);
                return had.getId();
            }
            String who = staffNameService.getNickname(SecurityFrameworkUtils.getLoginUserId());
            Long id = liveService.add(KIND_CASH, order.getTableNo(), orderId, (long) show, title, (who == null ? "" : who + " ") + "呼叫");
            if (cash != null || items != null) {
                eventMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getId, id)
                        .set(BarLiveEventDO::getCashAmount, cash)
                        .set(BarLiveEventDO::getCashItems, items));
            }
            orderService.markPrepayCashCalled(orderId, calledBatchIds);
            return id;
        }));
    }

    /**
     * 0.9.3 这一条现在该收多少现金（确认那一刻按最新的算）：整单 = 还差的；带金额 = min(金额, 还差的)；
     * 按品 = min(这几样还没付的, 还差的)，再跟金额取小的。单子已经不在收钱（结清了）是 0
     */
    /**
     * 0.9.3 + 1.0.1 PM-Bug#4 & Helium P1-#2/#3：
     * 这一条现在该收多少现金（确认那一刻按最新的算）：
     * - 整单模式：若单上存在「未呼现金的先付未结未出票（prepayPending=true && !cashCalled）」批次，
     *   按剔除这些批次后的模拟单调 payService.quote(sim) 精确整数分重算（自动对齐满减、折扣、低消补差与抹零）；
     * - 按品分账：min(这几样还没付的, 整单还差的)；带指定现金金额：再跟 cashAmount 取小。
     */
    int collectOf(BarLiveEventDO e, BarOrderDO order) {
        if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
            return 0;
        }
        int v;
        if (e.getCashItems() != null && !e.getCashItems().isBlank()) {
            v = Math.min(payService.quote(order).getNormalDue(), itemsDue(order.getId(), e.getCashItems()));
        } else {
            v = quoteExcludingUncalledPrepay(order);
        }
        if (e.getCashAmount() != null) {
            v = Math.min(v, e.getCashAmount());
        }
        return Math.max(0, v);
    }

    /**
     * 1.0.1 PM-Bug#4 + Helium P1-#2/#3：剔除所有未显式呼现金的先付未结批次（prepayPending=true && !prepayCanceled && !cashCalled），
     * 用模拟单调 payService.quote(sim) 计算真实应由现金覆盖的单点欠款（全整数分、与满减/折扣/低消完全同源）。
     */
    private int quoteExcludingUncalledPrepay(BarOrderDO order) {
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO> uncalledBatches = batchMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getOrderId, order.getId())
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getPrepayPending, true)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getPrepayCanceled, false)
                        .and(w -> w.isNull(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getCashCalled)
                                .or().eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getCashCalled, false)));
        if (uncalledBatches.isEmpty()) {
            return payService.quote(order).getNormalDue();
        }
        List<Long> uncalledIds = uncalledBatches.stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getId).toList();
        List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .in(BarOrderItemDO::getBatchId, uncalledIds));
        int removeNormal = 0;
        int removeSet = 0;
        int removePromoOff = 0;
        int removeMemberPriceOff = 0;
        int removeNonMinSpend = 0;
        for (BarOrderItemDO it : rows) {
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_SET) {
                removeSet = Math.addExact(removeSet, nz(it.getAmount()));
            } else if (kind == BarOrderItemDO.KIND_NORMAL) {
                removeNormal = Math.addExact(removeNormal, nz(it.getAmount()));
                removePromoOff = Math.addExact(removePromoOff, nz(it.getPromoOff()));
                removeMemberPriceOff = Math.addExact(removeMemberPriceOff, nz(it.getMemberPriceOff()));
                if (Boolean.FALSE.equals(it.getCountMinSpend()) && (it.getCrossFrom() == null || it.getCrossFrom().isBlank())) {
                    removeNonMinSpend = Math.addExact(removeNonMinSpend, Math.max(0, nz(it.getAmount()) - nz(it.getMemberPriceOff())));
                }
            }
        }
        int removeTotal = Math.addExact(removeNormal, removeSet);
        if (removeTotal <= 0) {
            return payService.quote(order).getNormalDue();
        }
        int afterTotal = Math.max(0, nz(order.getTotalAmount()) - removeTotal);
        int afterSet = Math.max(0, nz(order.getGrouponAmount()) - removeSet);
        int afterNormalTotal = Math.max(0, afterTotal - afterSet);
        int afterPromoOff = nz(order.getPromoOff());
        if (afterPromoOff > 0) {
            BarOrderDO.PromoRule rule = order.getPromoRule();
            if (rule != null && Integer.valueOf(2).equals(rule.getType()) && rule.getThreshold() != null) {
                // 单次固定满减（BarPromoDO.TYPE_FULL_REDUCE）：剔除未呼先付后若仍达门槛，保留原满减额（不扣未呼批次分摊额）；未达门槛则归 0
                int fullReduce = rule.getReduce() != null ? Math.min(afterNormalTotal, rule.getReduce()) : afterPromoOff;
                afterPromoOff = afterNormalTotal < rule.getThreshold() ? 0 : fullReduce;
            } else {
                afterPromoOff = Math.max(0, afterPromoOff - removePromoOff);
            }
        }
        BarOrderDO sim = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(order, BarOrderDO.class);
        sim.setTotalAmount(afterTotal);
        sim.setGrouponAmount(afterSet);
        sim.setPromoOff(afterPromoOff);
        sim.setMemberPriceOff(Math.max(0, nz(order.getMemberPriceOff()) - removeMemberPriceOff));
        sim.setSimRemovedNonMinSpend(removeNonMinSpend);
        return Math.max(0, payService.quote(sim).getNormalDue());
    }

    /** 1.0.1 PM-Bug#4 + Helium P1-#3：在锁单事务内关闭该单当前实际应呼金额已归零的僵尸待收现金呼叫（防加单借尸还魂） */
    void closeZeroDueCalls(BarOrderDO order, Long handledBy) {
        if (order == null || order.getId() == null) {
            return;
        }
        List<BarLiveEventDO> openCash = eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, KIND_CASH)
                .eq(BarLiveEventDO::getOrderId, order.getId())
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .last("FOR UPDATE"));
        if (openCash.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (BarLiveEventDO ev : openCash) {
            if (collectOf(ev, order) <= 0) {
                eventMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getId, ev.getId())
                        .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                        .set(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_DONE)
                        .set(BarLiveEventDO::getHandledBy, handledBy)
                        .set(BarLiveEventDO::getHandledAt, now));
            }
        }
    }

    /** 勾的几样排好序、去重，写成"1,2,3"（跟 BarPayService.payItems 记在收款上的 markItems 一个写法）。没勾是空 */
    private static String itemsMark(List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return null;
        }
        List<Long> ids = itemIds.stream().filter(java.util.Objects::nonNull).distinct().sorted().toList();
        return ids.isEmpty() ? null : ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    }

    /** 1.0.1 Helium P1-#2：查勾选明细所属的批次 ID 列表，供按品呼叫精准标 cashCalled */
    private List<Long> batchIdsOfItems(Long orderId, String mark) {
        List<Long> out = new ArrayList<>();
        for (String part : mark.split(",")) {
            try {
                BarOrderItemDO it = itemMapper.selectById(Long.valueOf(part.trim()));
                if (it != null && orderId.equals(it.getOrderId()) && it.getBatchId() != null && !out.contains(it.getBatchId())) {
                    out.add(it.getBatchId());
                }
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /**
     * 这几样还没付的钱（跟 BarPayService.payItems 同一个算法）：单价 × 收钱的份数 − 预设优惠让的（换品补差的按补差），
     * 减掉这一批已经收过的。不是这张单的、套餐、已付、没在收钱的那几样不算
     */
    private int itemsDue(Long orderId, String mark) {
        long sum = 0;
        for (String part : mark.split(",")) {
            BarOrderItemDO item = itemMapper.selectById(Long.valueOf(part));
            if (item == null || !orderId.equals(item.getOrderId()) || BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                    || Boolean.TRUE.equals(item.getPaidMark())) {
                continue;
            }
            int charge = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            if (charge <= 0) {
                continue;
            }
            sum += Boolean.TRUE.equals(item.getSwapDiffPending())
                    ? nz(item.getSwapDiffAmount())
                    : Math.max(0L, (long) nz(item.getUnitPrice()) * charge - nz(item.getPromoOff()) - nz(item.getMemberPriceOff()));
        }
        long paid = 0;
        for (BarPaymentDO p : paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .eq(BarPaymentDO::getMarkItems, mark))) {
            paid += Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
        }
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, sum - paid));
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /** 吧台确认现金入箱。回收了多少分（这张单已经不差钱了回 0）。expectedAmount 不空时核对锁单后实欠金额，中途加酒/改价则拒绝 */
    public int confirm(Long eventId, Integer expectedAmount, String requestId) {
        BarLiveEventDO peek = eventId == null ? null : eventMapper.selectById(eventId);
        if (peek == null || !KIND_CASH.equals(peek.getKind()) || peek.getOrderId() == null) {
            throw exception(CASH_CALL_NOT_EXISTS);
        }
        Long orderId = peek.getOrderId();
        Integer got = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            BarOrderDO order = lock(orderId);
            BarLiveEventDO e = eventMapper.selectOne(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getId, eventId).last("FOR UPDATE"));
            if (e == null || e.getStatus() != BarLiveEventDO.STATUS_OPEN) {
                throw exception(CASH_CALL_DONE);
            }
            // 0.9.3：按确认这一刻最新的算该收多少（整单 / 带金额 / 按品，见 collectOf）；前端带了看到的金额就核对，对不上拒收、让刷新
            int due = collectOf(e, order);
            if (expectedAmount != null && due != expectedAmount) {
                throw exception(CASH_CALL_AMOUNT_CHANGED, yuan(Math.max(0, due)));
            }
            if (due > 0) {
                if (e.getCashItems() != null && !e.getCashItems().isBlank() && e.getCashAmount() == null) {
                    // 按品分账：照 /bar/pay/pay-items 收，收完这几样标成已付
                    List<Long> ids = java.util.Arrays.stream(e.getCashItems().split(",")).map(Long::valueOf).toList();
                    payService.payItems(orderId, BarPaymentDO.METHOD_CASH, ids, requestId);
                } else {
                    payService.pay(orderId, BarPaymentDO.METHOD_CASH, due, "吧台确认入箱", shopSettingService.autoClearAfterPay(), requestId);
                }
            }
            liveService.handle(eventId);
            return Math.max(0, due);
        }));
        return got == null ? 0 : got;
    }

    /** 撤掉一条待收现金（呼错了、客人改扫码了） */
    public void cancel(Long eventId, boolean canCash) {
        BarLiveEventDO e = eventId == null ? null : eventMapper.selectById(eventId);
        if (e == null || !KIND_CASH.equals(e.getKind())) {
            throw exception(CASH_CALL_NOT_EXISTS);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        if (!canCash && (me == null || !String.valueOf(me).equals(e.getCreator()))) {
            throw exception(PERM_DENIED, "撤别人的呼叫");
        }
        liveService.handle(eventId);
    }

    /** 待收现金的清单：早呼的在前。金额是现在这张单单点部分还差的数；已经不差钱的不列 */
    public List<Line> open() {
        List<BarLiveEventDO> events = eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(24))
                .orderByAsc(BarLiveEventDO::getId).last("LIMIT 200"));
        List<Line> out = new ArrayList<>();
        for (BarLiveEventDO e : events) {
            if (out.size() >= 50) {
                break;
            }
            BarOrderDO order = e.getOrderId() == null ? null : orderMapper.selectById(e.getOrderId());
            if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
                // 0.9.3 第 ⑦ 项 3：并台（单子并进了别的单）、撤台以后这张单没了：划掉这一条，不留孤儿卡。
                // 结清了的不在这里划（吧台点确认时照旧"只划掉、不收钱"）
                if (order == null || order.getStatus() == BarOrderDO.STATUS_MERGED || order.getStatus() == BarOrderDO.STATUS_CANCELED) {
                    liveService.handle(e.getId());
                }
                continue;
            }
            int due = collectOf(e, order);
            if (due <= 0) {
                continue;
            }
            Line l = new Line();
            l.setId(e.getId());
            l.setOrderId(order.getId());
            l.setTableNo(order.getTableNo());
            l.setAmount(due);
            l.setSubNo(order.getSubNo());
            l.setGuests(order.getGuests());
            l.setOpenedAt(order.getOpenedAt());
            l.setCalledAt(e.getCreateTime());
            l.setCalledBy(e.getSub() == null ? "" : e.getSub().replace(" 呼叫", "").replace("呼叫", ""));
            l.setItemIds(e.getCashItems() == null || e.getCashItems().isBlank() ? List.of()
                    : java.util.Arrays.stream(e.getCashItems().split(",")).map(Long::valueOf).toList());
            out.add(l);
        }
        return out;
    }

    /** 这几张单里哪些挂着有效待收现金（桌台页给桌子打标用；1.0.1 Helium P1-#3 与 open() 口径对齐，剔除已付清或实际应呼为 0 的单） */
    public List<Long> calledOrderIds() {
        List<BarLiveEventDO> events = eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(24)));
        List<Long> out = new ArrayList<>();
        for (BarLiveEventDO e : events) {
            if (e.getOrderId() == null || out.contains(e.getOrderId())) {
                continue;
            }
            BarOrderDO order = orderMapper.selectById(e.getOrderId());
            if (order != null && order.getStatus() == BarOrderDO.STATUS_OPEN && collectOf(e, order) > 0) {
                out.add(order.getId());
            }
        }
        return out;
    }

    private BarOrderDO lock(Long orderId) {
        if (orderId == null) {
            throw exception(CASH_CALL_ORDER_INVALID);
        }
        try {
            return minSpendService.lockOrderWithSit(orderId);
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException e) {
            throw exception(CASH_CALL_ORDER_INVALID);
        }
    }

    private static String yuan(int fen) {
        return fen % 100 == 0 ? String.valueOf(fen / 100) : String.format("%.2f", fen / 100.0);
    }

    @Data
    public static class Line {
        private Long id;
        private Long orderId;
        private String tableNo;
        /** 现在该收多少，单位：分 */
        private Integer amount;
        /** 搭台的第几张子单（主单是 0 或空）、几位客人、几点开的台：面板上那一行要写 */
        private Integer subNo;
        private Integer guests;
        private LocalDateTime openedAt;
        private LocalDateTime calledAt;
        private String calledBy;
        /** 0.9.3 按品分账勾的几样（明细编号）；整单是空列表 */
        private List<Long> itemIds;
    }

}
