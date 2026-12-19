package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;

/**
 * 退款、取消、改收款方式时问支付通道的钩子（0.6.8 立，0.6.9 加了 viaChannel、beforeCancel、refundNotRecorded）：
 * BarPayService 只在几处各调一下，通道那一套都在 BarPayChannelService 里。
 * 照 BarVoidCheckHook 的写法：用到的时候才去找实现，启动时不接好，核心和通道之间不会绕成一个圈。
 *
 * 只管"通过支付通道收到的钱"（这笔收款有一条已到账的通道流水）。现金、团购券、会员卡，还有点"模拟客人已扫码"到账的扫码钱，
 * 都不归它管：{@link #beforeRefund} 回空，退款照原来的走。
 */
public interface BarPayChannelHook {

    /** 这笔收款是不是支付通道收的（有一条已到账的通道流水）。只读 */
    boolean viaChannel(Long paymentId);

    /** 1.0.2 P2-#7 批量判定哪些收款编号是真支付通道入账（消除 closed-list N+1 查询） */
    default java.util.Set<Long> viaChannelIds(java.util.Collection<Long> paymentIds) {
        if (paymentIds == null || paymentIds.isEmpty()) {
            return java.util.Set.of();
        }
        java.util.Set<Long> hit = new java.util.HashSet<>();
        for (Long pid : paymentIds) {
            if (pid != null && viaChannel(pid)) {
                hit.add(pid);
            }
        }
        return hit;
    }

    /**
     * 退款之前，先让通道把钱原路退回去。在 BarPayService.refund 开锁单的那个事务之前调，
     * 调之前 BarPayService 已经把本地的只读核对做完了（0.6.9 先校后退）。线程上开着数据库事务时直接拒（PAY_CHANNEL_IN_TX）。
     * - 这笔收款不是通道收的：回 null，什么都不做。
     * - 是通道收的：登记一条退款流水（带本系统的退款流水号）、调通道退款；通道没退成抛 ServiceException，本地一分不动。
     *   同一次退款再点一次（通道回话丢了、本地没记成）会接着上一条流水，带同一个退款流水号去问通道，不会多退。
     * payment 是事务外面读的那一笔收款（只用它的编号、方式、状态做预查，真正的核对在本地事务里照旧做一遍）；
     * reason 是退款原因（带给通道，客人账单上看得到）
     */
    Ticket beforeRefund(BarPaymentDO payment, Integer amount, String requestId, String reason);

    /**
     * 本地这笔退款记上了（bar_refund 插进去之后，同一个事务里）：把那条退款流水标成"了结"，记下是本地哪一笔退款。
     * 只写数据库。本地事务要是回滚了，这一下也跟着回滚，流水停在"通道已退等本地记账"，再点一次接着记
     */
    void afterRefundRecorded(Ticket ticket, Long refundId);

    /**
     * 通道已经退了，本地那一下却没记上（先校过了、进了事务又被拦，或者数据库出错）：打错误日志、把原因写在那条退款流水上。
     * 流水留在"通道已退等本地记账"，按同样的金额再退一次就接着记。要在本地事务已经结束（回滚完）之后调
     */
    void refundNotRecorded(Ticket ticket, Throwable cause);

    /**
     * 取消一笔等待支付的收款之前（0.6.9，BarPayService.cancelPending 在开事务之前调）：这一笔要是在通道下过单、还没到账，
     * 先让通道关单。关掉了：什么都不抛，本地接着取消。通道说已经付了：转去入账，抛"客人已经付了，不能取消"。
     * 通道说不清（没回话）：抛错，本地不取消
     */
    void beforeCancel(BarPaymentDO payment);

    /** beforeRefund 交回来的凭条。txnId 是登记的那条退款流水；空的是预查没过、没登记（本地的核对会报出具体的错） */
    record Ticket(Long txnId) {
    }

}
