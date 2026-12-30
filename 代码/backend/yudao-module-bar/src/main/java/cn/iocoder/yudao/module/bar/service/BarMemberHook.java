package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;

import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 核心（收款、退款、交班）留给会员储值的三个接缝（0.6.0）；0.6.4 多两个只读的：充值算谁的业绩（topupPerfOf、topupPerfOfShift）。核心不认识会员卡：用到的时候才去找实现（BarMemberService），
 * 启动时不接好，核心和模块之间不会绕成一个圈；没有实现（或者没开通）时，方式 5 的收款根本进不来。
 * 前三个方法都在调用方的事务里、单子已经锁住以后调，只写数据库。
 */
public interface BarMemberHook {

    /** 1.0.5 Batch 4A / 1.5.0 #3：锁住会员卡并返回状态、本金/赠金余额与等级扣款顺序（严守 bar_order -> bar_shift -> bar_member_level -> bar_member_card 全局锁序） */
    record CardBalance(Long cardId, int status, int principal, int gift, int deductMode) {
        public CardBalance(Long cardId, int status, int principal, int gift) {
            this(cardId, status, principal, gift, 1);
        }
        public int total() { return (int) Math.min(Integer.MAX_VALUE, (long) Math.max(0, principal) + (long) Math.max(0, gift)); }
    }

    /** 1.5.0 #4（Helium P1-2）：会员卡退款分拆模式（等比差分 / 优先退本金 / 优先退赠金） */
    enum GiveBackMode {
        PROPORTIONAL, PRINCIPAL_FIRST, GIFT_FIRST
    }

    /** 1.5.0 #4（Carbon P0-2）：TYPE_BACK 实退明细，携带 refTxnId(=bar_refund.id) 精准 1:1 绑定 */
    record MemberBack(Long refTxnId, int principal, int gift) {
    }

    /** 锁卡并读取实时余额（FOR UPDATE） */
    CardBalance lockCardBalance(Long cardId);

    /** 只读查询卡余额（用于结账前预览） */
    CardBalance readCardBalance(Long cardId);

    /** 扣卡：按 4A 求解结果显式从本金扣 fromPrincipal 分、从赠金扣 fromGift 分，带余额条件更新双保险 */
    void deductSplit(Long cardId, int fromPrincipal, int fromGift, BarPaymentDO payment, Long shiftId, LocalDate bizDate);

    /** 兼容旧签名（默认先本后赠，内部转调 deductSplit） */
    void deduct(Long cardId, int amount, BarPaymentDO payment, Long shiftId, LocalDate bizDate);

    /** 退款原路退回卡里：payment 是当初扣卡的那一笔，amount 是这次退多少分（先退回赠送、再退回本金，各不超过当初扣的） */
    void giveBack(BarPaymentDO payment, int amount, Long shiftId, LocalDate bizDate);

    /** 1.0.5 Batch 4A：结清前部分退卡可指定优先退本金或等比退回，防止退 B1 品项时死锁 */
    default void giveBack(BarPaymentDO payment, int amount, boolean principalFirst, Long shiftId, LocalDate bizDate) {
        giveBack(payment, amount, principalFirst ? GiveBackMode.PRINCIPAL_FIRST : GiveBackMode.PROPORTIONAL, null, shiftId, bizDate);
    }

    /** 1.5.0 #4（Helium P1-2 + Carbon P0-2）：支持三态退回模式（等比/优先本金/优先赠金），并将 bar_refund.id 写入 TYPE_BACK.ref_txn_id */
    default void giveBack(BarPaymentDO payment, int amount, GiveBackMode mode, Long refundId, Long shiftId, LocalDate bizDate) {
        giveBack(payment, amount, mode == GiveBackMode.PRINCIPAL_FIRST, shiftId, bizDate);
    }

    /** 这一班收的现金充值（撤回的减掉），单位：分。算进交班单的应有现金 */
    int cashTopupOfShift(Long shiftId);

    /**
     * 0.6.4 一段营业日里（两头都含）的充值和撤回，按先后。充值的本金算业绩归属员工的业绩（撤回的冲减），
     * 工作台（BarStatsService）、提成表（BarPerfService）、销售业绩排行（BarTeamRankService）都从这里取，是同一批
     */
    List<TopupPerf> topupPerfOf(DateRange range);

    /** 0.6.4 某一班里的充值和撤回，按先后 */
    List<TopupPerf> topupPerfOfShift(Long shiftId);

    /**
     * 0.9.3 这张单上会员卡现在一共扣了多少本金、多少赠送（扣卡的减掉退回卡里的），回 {本金, 赠送}，单位：分。
     * 结清时冻结进结清记录（BarSettleService）。没有实现、没开通、没扣过卡回 {0, 0}
     */
    default int[] spendSplitOf(Long orderId) {
        return new int[]{0, 0};
    }

    /** 1.0.5 Batch 4A：查询指定几笔收款（如按品扣卡同一 markItems 批次）累计净扣的 {本金, 赠金}（分） */
    default int[] spendSplitOfPayments(Collection<Long> paymentIds) {
        return new int[]{0, 0};
    }

    /** 1.5.0 #1/#2：批量按 paymentId 查询每笔会员扣卡收款的净扣 {本金, 赠金}（分，已扣除对应 TYPE_BACK 回卡，0 N+1） */
    default Map<Long, int[]> netSplitByPaymentIds(Collection<Long> paymentIds) {
        return Map.of();
    }

    /** 1.0.5 Batch 4A / 1.5.0 #4（Carbon P0-2）：查询指定几笔收款全部 TYPE_BACK 退款流水的 {refTxnId, 退本金, 退赠金}（按 id 升序） */
    default Map<Long, List<MemberBack>> memberRefundBacksOfPayments(Collection<Long> paymentIds) {
        return Map.of();
    }

    /** 1.5.0 #4：查询某笔会员扣卡收款的原始 TYPE_SPEND 实扣 {fromPrincipal, fromGift}（用于幂等重放指纹校验） */
    default int[] originalSpendSplitOfPayment(Long paymentId) {
        return null;
    }

    /** 1.5.0 #4：按默认等比差分法预览某笔会员扣卡收款本次退 amount 分的 {toPrincipal, toGift} */
    default int[] previewGiveBackSplit(Long paymentId, int amount) {
        return null;
    }

    /**
     * 0.9.3 一段营业日里（两头都含）会员卡消费里的赠送那一截（扣卡的减掉退回卡里的），单位：分。
     * 看板把"会员消费"拆成本金和赠送用（本金 = 会员消费 − 赠送，两个加起来一定等于会员消费）
     */
    default int giftSpendOf(DateRange range) {
        return 0;
    }

    /**
     * 0.9.3 某一桌在 [from, to] 之间的会员充值（含后来撤回的，带 undone 标），订单详情"充值"那一栏用。没有实现回空
     */
    default List<TableTopup> tableTopups(String tableNo, LocalDateTime from, LocalDateTime to) {
        return List.of();
    }

    /**
     * 1.5.0 #6b：按在桌订单强绑定 ID 查询该单关联的会员充值（含跨开台时间转单；仅当 includeLegacyTableNo=true 时合并 table_order_id IS NULL 老数据，防翻台/拼台串单）
     */
    default List<TableTopup> tableTopupsForOrder(Long orderId, String tableNo, boolean includeLegacyTableNo, LocalDateTime from, LocalDateTime to) {
        return tableTopups(tableNo, from, to);
    }

    /** 0.9.3 订单详情"充值"那一栏的一笔。金额单位是分 */
    record TableTopup(Long txnId, int principal, int gift, Integer payMethod, String payMethodName, Long staffId, String cardName, String phoneTail,
                      LocalDateTime at, boolean undone) {
        public TableTopup(Long txnId, int principal, int gift, Integer payMethod, Long staffId, String cardName, String phoneTail,
                          LocalDateTime at, boolean undone) {
            this(txnId, principal, gift, payMethod, null, staffId, cardName, phoneTail, at, undone);
        }
    }

    /**
     * 算业绩用的一笔充值或者撤回。金额单位是分。
     * staffId：业绩归属员工（撤回的是原来那一笔充值的归属员工）；principal：本金，充值是正、撤回是负（赠送的不算业绩，不在这里）；
     * undo：这一条是撤回；refTxnId：撤回的是哪一笔充值；undone：这一笔充值后来被撤回了；
     * at：这一条发生的时间；ruleAt：提成按哪一刻的规则算（充值就是 at，撤回是原来那一笔充值的时间：当初给过多少就冲多少）；
     * tableNo：在哪一桌充的，无桌散充是空；payMethod：钱怎么收的（1 微信 2 支付宝 3 现金）；cardName、phoneTail：会员的称呼、手机尾号
     */
    record TopupPerf(Long txnId, Long staffId, int principal, boolean undo, Long refTxnId, boolean undone, LocalDateTime at,
                     LocalDateTime ruleAt, LocalDate bizDate, Long shiftId, String tableNo, Integer payMethod,
                     Long payMethodId, String payMethodName, String cardName, String phoneTail) {

        public TopupPerf(Long txnId, Long staffId, int principal, boolean undo, Long refTxnId, boolean undone, LocalDateTime at,
                         LocalDateTime ruleAt, LocalDate bizDate, Long shiftId, String tableNo, Integer payMethod,
                         String cardName, String phoneTail) {
            this(txnId, staffId, principal, undo, refTxnId, undone, at, ruleAt, bizDate, shiftId, tableNo, payMethod,
                    null, null, cardName, phoneTail);
        }

        /** 笔数上的正负：充值 +1，撤回 −1 */
        public int sign() {
            return undo ? -1 : 1;
        }
    }
}
