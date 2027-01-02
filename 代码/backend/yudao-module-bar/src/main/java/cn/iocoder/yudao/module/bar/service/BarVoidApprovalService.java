package cn.iocoder.yudao.module.bar.service;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 0.9.0 #4/#9 统一管理审批中心（退品=1 / 换品=2 / 超额赠送=3，经最强档红队审计加固）：
 * - 权限严格分流：退品/换品须 owner || canVoid；超额赠送须 owner || canAdmin 且严禁非店主自审自批；
 * - 取消待补差须 owner || canVoid，拦截已有部分补差收款，恢复原批次/作废新批次并冲正换品退原品调账流水；
 * - 在座已结清订单换品：提前核验可反结账条件；平价换品、低消已覆盖高价换品、取消补差均保持账本与结清记录严密闭环；
 * - 多选超额赠送关联全部 itemIds 纳入挂审拦截与前端「赠审」标记；普通店员仅查本人申请记录，禁止越权窥探全店审批。
 */
@Service
public class BarVoidApprovalService {

    public record SubmitResult(String mode, Long requestId, Integer refundedAmount) {
        public SubmitResult(String mode, Long requestId) {
            this(mode, requestId, 0);
        }
    }

    public record RefundSplit(Long paymentId, Integer amount) {}

    public record PendingSummary(int total, int voidCount, int swapCount, int overGiftCount) {}

    public record SwapTarget(Long productId, Integer quantity) {}

    @Data
    public static class SwapOldEntry {
        private Long itemId;
        private String productName;
        private Integer unitPrice;
        private Integer quantity;
        private Integer amount;
    }

    @Data
    public static class SwapNewEntry {
        private Long productId;
        private String productName;
        private Integer unitPrice;
        private Integer quantity;
        private Integer amount;
        private Long newItemId;
    }

    @Data
    public static class SwapPayload {
        private List<SwapOldEntry> oldItems;
        private List<SwapNewEntry> newItems;
        private Integer oldTotal;
        private Integer newTotal;
        private Long newBatchId;
        /** 1.0.10 昨日-26（3-2A）：未结单换品（不限新旧价差、不进待补差、原品标记已换品隐藏） */
        private Boolean unpaidSwap;
        /** 1.0.10 昨日-26：未结未出票换品（新批次跟随 prepayPending=true, made=false） */
        private Boolean prepayPendingSwap;
        /** 1.0.13-rc2 P1-2：继承原批次下单渠道（true=客人扫码批次，false=收银台批次），防换品击穿跨渠道自动折扣隔离 */
        private Boolean selfOrderSwap;
    }

    @Data
    public static class OverGiftPayload {
        /** items（已有商品改赠） 或 place（赠送点单新选） */
        private String mode;
        private List<Long> itemIds;
        private List<BarOrderService.PlaceItem> items;
        private String summary;
    }

    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper productSkuMapper;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarComboService comboService;
    @Resource
    private BarTableRuleService tableRuleService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    @Lazy
    private BarOrderService orderService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private ObjectProvider<BarPayChannelHook> channelHookProvider;
    @Resource
    private org.springframework.context.ApplicationContext applicationContext;

    private void checkSwapVoidHooks(BarOrderDO order, BarOrderItemDO item, boolean isCombo, int qty) {
        if (applicationContext == null) return;
        Map<String, BarVoidCheckHook> hooks = applicationContext.getBeansOfType(BarVoidCheckHook.class);
        if (hooks.isEmpty()) return;
        List<BarVoidCheckHook.Cut> cuts = new ArrayList<>();
        if (isCombo) {
            List<BarOrderItemDO> children = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId())
                    .eq(BarOrderItemDO::getParentId, item.getId())
                    .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
            for (BarOrderItemDO ch : children) {
                cuts.add(new BarVoidCheckHook.Cut(ch, Math.multiplyExact(Math.max(1, nz(ch.getSetQty())), qty)));
            }
        } else {
            cuts.add(new BarVoidCheckHook.Cut(item, qty));
        }
        if (cuts.isEmpty()) return;
        for (BarVoidCheckHook hook : hooks.values()) {
            hook.beforeVoid(order, cuts);
        }
    }

    private record PlannedRefund(Long paymentId, int amount, String rRid, boolean channel) {}
    private record SubmitTxResult(SubmitResult result, List<PlannedRefund> deferredChannelRefunds,
                                  Long orderId, boolean wasOnTablePaid, String refundReason, boolean replayed) {}

    private boolean isChannelPay(Long paymentId) {
        BarPayChannelHook hook = channelHookProvider == null ? null : channelHookProvider.getIfAvailable();
        return hook != null && hook.viaChannel(paymentId);
    }

    /** 提取一条审批单覆盖的全部商品明细 ID（含多选超额赠送与 0.9.6 #7 多原品换品 extraJson） */
    public static Set<Long> coveredItemIds(BarVoidRequestDO r) {
        Set<Long> out = new LinkedHashSet<>();
        if (r == null) {
            return out;
        }
        if (r.getItemId() != null) {
            out.add(r.getItemId());
        }
        int rt = BarVoidRequestDO.typeOf(r.getReqType());
        if (rt == BarVoidRequestDO.TYPE_OVER_GIFT
                && r.getExtraJson() != null && !r.getExtraJson().isBlank()) {
            try {
                OverGiftPayload p = JSONUtil.toBean(r.getExtraJson(), OverGiftPayload.class);
                if (p != null && p.getItemIds() != null) {
                    p.getItemIds().stream().filter(Objects::nonNull).forEach(out::add);
                }
            } catch (Exception ignored) {}
        } else if (rt == BarVoidRequestDO.TYPE_SWAP
                && r.getExtraJson() != null && !r.getExtraJson().isBlank()) {
            try {
                SwapPayload sp = JSONUtil.toBean(r.getExtraJson(), SwapPayload.class);
                if (sp != null && sp.getOldItems() != null) {
                    sp.getOldItems().stream()
                            .filter(Objects::nonNull)
                            .map(SwapOldEntry::getItemId)
                            .filter(Objects::nonNull)
                            .forEach(out::add);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static SwapPayload parseSwapPayload(BarVoidRequestDO r) {
        if (r == null || r.getExtraJson() == null || r.getExtraJson().isBlank()) {
            return null;
        }
        try {
            return JSONUtil.toBean(r.getExtraJson(), SwapPayload.class);
        } catch (Exception ignored) {
            return null;
        }
    }

    // ==================== 1) 退品提交（0.9.2 #6 按权限分流：无退品权挂审；有退品权免审直退；有退款权且确认直退则原子退款） ====================

    public SubmitResult submit(Long itemId, Integer quantity, String reason, String part, String requestId) {
        return submit(itemId, quantity, reason, part, requestId, false, null, null);
    }

    public SubmitResult submit(Long itemId, Integer quantity, String reason, String part, String requestId,
                               Boolean autoRefund, List<RefundSplit> refundSplits) {
        return submit(itemId, quantity, reason, part, requestId, autoRefund, refundSplits, null);
    }

    public SubmitResult submit(Long itemId, Integer quantity, String reason, String part, String requestId,
                               Boolean autoRefund, List<RefundSplit> refundSplits, Boolean restoreSoldout) {
        String rsn = cleanReason(reason);
        String normPart = BarAdjustService.PART_GIFT.equalsIgnoreCase(part)
                ? BarAdjustService.PART_GIFT : BarAdjustService.PART_CHARGED;
        String normRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (normRid != null && normRid.length() > 64) {
            normRid = normRid.substring(0, 64);
        }
        final String finalRid = normRid;
        BarOrderItemDO item = itemId == null ? null : itemMapper.selectById(itemId);
        if (item == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        int left = nz(item.getQuantity()) - nz(item.getVoidQuantity());
        int qty = quantity == null || quantity <= 0 ? Math.max(1, left) : quantity;
        BarPermService.Perms perms = permService.current();
        boolean directVoid = perms.isOwner() || perms.isCanVoid();
        boolean directRefund = perms.isOwner() || perms.isCanRefund();
        boolean wantAutoRefund = Boolean.TRUE.equals(autoRefund) && directRefund;

        SubmitTxResult txRes = transactionTemplate.execute(tx -> {
            BarOrderDO order = minSpendService.lockOrderWithSit(item.getOrderId());
            // P0-1 幂等防重：同 requestId 连点或弱网重发，原样返回上次结果，绝不二次退品或双倍退款
            if (finalRid != null) {
                BarVoidRequestDO prev = voidRequestMapper.selectOne(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getRequestId, finalRid));
                if (prev != null) {
                    if (!Objects.equals(prev.getItemId(), itemId)
                            || BarVoidRequestDO.typeOf(prev.getReqType()) != BarVoidRequestDO.TYPE_VOID
                            || !Objects.equals(prev.getPart(), normPart)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    int prevRef = nz(prev.getRefundedAmount());
                    String prevMode = Integer.valueOf(BarVoidRequestDO.STATUS_PENDING).equals(prev.getStatus())
                            ? "pending" : (prevRef > 0 ? "voided_refunded" : "voided");
                    return new SubmitTxResult(new SubmitResult(prevMode, prev.getId(), prevRef),
                            List.of(), order.getId(), false, null, true);
                }
            }
            boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
            if (order.getStatus() != BarOrderDO.STATUS_OPEN && !onTablePaid) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (onTablePaid) {
                if (order.getCreditAmount() != null && order.getCreditAmount() > 0) {
                    throw exception(CREDIT_BLOCKS_REOPEN);
                }
                List<BarRefundDO> postRefunds = payService.getRefundList(order.getId()).stream()
                        .filter(r -> Boolean.TRUE.equals(r.getAfterSettle())).toList();
                if (!postRefunds.isEmpty()) {
                    throw exception(REOPEN_HAS_REFUND);
                }
            }
            requireNoPendingPay(order.getId());
            BarOrderItemDO fresh = itemMapper.selectById(itemId);
            if (fresh == null || !order.getId().equals(fresh.getOrderId())) {
                throw exception(ADJUST_ITEM_NOT_EXISTS);
            }
            // L3 Helium P0-4 / Carbon P0-2：STATUS_OPEN 下按单挂账明细同样严禁退品/盗退他批微信现金，须先撤销挂账
            payService.requireNoActiveCreditForItems(order.getId(), fresh.getBatchId(), List.of(fresh.getId()));
            // 1.0.5 Batch 4B（Carbon P0-5）：严禁对套餐子杯发起退品审批（请对套餐父行整份退）
            if (BarOrderItemDO.kindOf(fresh.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                throw exception(GROUPON_ITEM_LOCKED);
            }
            if (Boolean.TRUE.equals(fresh.getSwapDiffPending())) {
                throw exception(SWAP_DIFF_PENDING_LOCKED);
            }
            // 0.9.6 P0-1 & 1.0.10 昨日-26：已取消批次拦截；未结未出票且未付款单品允许直接取消（划掉标「取消」，无需退品审批）
            BarOrderBatchDO freshBatch = fresh.getBatchId() == null ? null : batchMapper.selectById(fresh.getBatchId());
            if (freshBatch != null && Boolean.TRUE.equals(freshBatch.getPrepayCanceled())) {
                throw exception(PREPAY_BATCH_LOCKED);
            }
            boolean isUnpaidPrepayItem = freshBatch != null
                    && Boolean.TRUE.equals(freshBatch.getPrepayPending())
                    && BarOrderItemDO.kindOf(fresh.getKind()) == BarOrderItemDO.KIND_NORMAL
                    && !Boolean.TRUE.equals(fresh.getPaidMark())
                    && !onTablePaid;
            int avail = nz(fresh.getQuantity()) - nz(fresh.getVoidQuantity());
            int giftAvail = Math.min(nz(fresh.getGiftQuantity()), avail);
            int chargedAvail = Math.max(0, avail - giftAvail);
            int maxPartAvail = BarAdjustService.PART_GIFT.equals(normPart) ? giftAvail : avail;
            int finalQty = Boolean.TRUE.equals(fresh.getPaidMark()) || onTablePaid ? avail : qty;
            if (avail <= 0 || finalQty <= 0 || finalQty > maxPartAvail || (BarAdjustService.PART_CHARGED.equals(normPart) && chargedAvail <= 0 && giftAvail <= 0)) {
                throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, maxPartAvail));
            }
            requireNoPendingOnItem(order.getId(), itemId);
            Long me = SecurityFrameworkUtils.getLoginUserId();
            LocalDateTime now = LocalDateTime.now();

            // P1-3 + 1.0.10 昨日-26：未结未出票未付款单品免审直取消；其余按原权限分流
            boolean canExecuteDirect = isUnpaidPrepayItem || (directVoid && (!onTablePaid || directRefund));

            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setReqType(BarVoidRequestDO.TYPE_VOID);
            req.setItemId(itemId);
            req.setQuantity(finalQty);
            req.setPart(normPart);
            req.setReason(rsn);
            req.setRequestId(finalRid);
            req.setRefundedAmount(0);
            req.setApplicantId(me);
            req.setAppliedAt(now);
            if (!canExecuteDirect) {
                if (!shopSettingService.voidApprovalEnabled()) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店参数已关闭退品审批，请联系有退品权限人员直接处理");
                }
                req.setStatus(BarVoidRequestDO.STATUS_PENDING);
                voidRequestMapper.insert(req);
                return new SubmitTxResult(new SubmitResult("pending", req.getId(), 0),
                        List.of(), order.getId(), false, null, false);
            }

            // 有退品权限或未结未出票普通单品：免挂审直接退品并留存已通过记录
            req.setStatus(BarVoidRequestDO.STATUS_APPROVED);
            req.setReviewerId(me);
            req.setReviewedAt(now);
            req.setReviewNote(isUnpaidPrepayItem && !directVoid ? "未结未出票直取消"
                    : (wantAutoRefund ? "有权直接退品并退款" : "有权直接退品"));
            voidRequestMapper.insert(req);

            boolean itemPaidMark = Boolean.TRUE.equals(fresh.getPaidMark());
            int chargedVoidQty = BarAdjustService.PART_GIFT.equals(normPart) ? 0 : Math.min(chargedAvail, finalQty);
            int voidedChargedAmt = Math.multiplyExact(nz(fresh.getUnitPrice()), chargedVoidQty);
            if (onTablePaid) {
                orderService.reopenOrder(order.getId());
            }
            // P0-2：退品前先按 quote 算含折扣/抹零/低消的完整应收，作为按品单独付场景的减幅上限基准
            int payableBefore = payService.quote(orderMapper.selectById(order.getId())).getPayable();
            // 1.0.10-rc2 P0-1：未结未出票免审直取消严禁走 allowOverpaid=true，防止已有定金/部分收款被打穿成负应收待退
            approveVoidInTx(req, restoreSoldout, isUnpaidPrepayItem);
            // L3 Carbon R2 P0-1 / Helium R2-P2-2 统一防穿仓兜底（覆盖未回款挂账 + v1.6.0 已回款挂账 + 扣团购套餐后单点应付）
            BarOrderDO afterDirectVoidOrd = orderMapper.selectById(order.getId());
            if (afterDirectVoidOrd != null) {
                payService.requireCreditNotOverpaid(afterDirectVoidOrd, payService.quote(afterDirectVoidOrd));
            }

            String refundReason = "退品直接退款：" + (rsn == null ? "" : rsn);
            if (refundReason.length() > 50) {
                refundReason = refundReason.substring(0, 50);
            }
            int localRefunded = 0;
            List<PlannedRefund> deferredChannel = new ArrayList<>();
            if (wantAutoRefund && BarOrderItemDO.kindOf(fresh.getKind()) != BarOrderItemDO.KIND_SET) {
                String itemPayMethod = itemPaidMark
                        ? payService.paidMethodsByItem(List.of(order.getId())).get(fresh.getId()) : null;
                List<PlannedRefund> plans = buildDirectRefundPlansInTx(order.getId(), req.getId(), itemPayMethod,
                        onTablePaid, itemPaidMark, voidedChargedAmt, payableBefore, refundSplits);
                for (PlannedRefund pl : plans) {
                    if (pl.channel()) {
                        // P0-4：支付通道收款严禁在事务内调通道，留待事务提交后在事务外执行
                        deferredChannel.add(pl);
                    } else {
                        payService.refund(pl.paymentId(), pl.amount(), refundReason, pl.rRid(), null, null);
                        localRefunded = Math.addExact(localRefunded, pl.amount());
                    }
                }
            }
            if (localRefunded > 0) {
                voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getId, req.getId())
                        .set(BarVoidRequestDO::getRefundedAmount, localRefunded));
            }
            return new SubmitTxResult(new SubmitResult(localRefunded > 0 ? "voided_refunded" : "voided", req.getId(), localRefunded),
                    deferredChannel, order.getId(), onTablePaid, refundReason, false);
        });

        if (txRes == null || txRes.replayed()) {
            return txRes == null ? new SubmitResult("voided", null, 0) : txRes.result();
        }
        int totalRefunded = nz(txRes.result().refundedAmount());
        // P0-4：事务外执行支付通道原路退款（遵循 BarPayService 先通道后本地记账原则），每成功一笔立即独立短事务累加回写，防中途失败丢账
        if (!txRes.deferredChannelRefunds().isEmpty()) {
            final Long reqId = txRes.result().requestId();
            for (PlannedRefund cr : txRes.deferredChannelRefunds()) {
                payService.refund(cr.paymentId(), cr.amount(), txRes.refundReason(), cr.rRid(), null, null);
                totalRefunded = Math.addExact(totalRefunded, cr.amount());
                final int stepRef = totalRefunded;
                transactionTemplate.executeWithoutResult(tx -> voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getId, reqId)
                        .set(BarVoidRequestDO::getRefundedAmount, stepRef)));
            }
        }
        // P1-4 & P1-1：原在座已结清台直退后只要还差为 0（quote.payable 已包含低消差额）且仍有商品，自动恢复结清态，避免滞留反结账状态
        if (txRes.wasOnTablePaid() && txRes.orderId() != null) {
            final Long oid = txRes.orderId();
            transactionTemplate.executeWithoutResult(tx -> {
                BarOrderDO ord = minSpendService.lockOrderWithSit(oid);
                if (ord != null && ord.getStatus() == BarOrderDO.STATUS_OPEN && nz(ord.getTotalAmount()) > 0) {
                    BarPayService.Quote q = payService.quote(ord);
                    if (q.getRemaining() == 0) {
                        payService.settle(ord.getId(), false);
                    }
                }
            });
        }
        String finalMode = "pending".equals(txRes.result().mode())
                ? "pending" : (totalRefunded > 0 ? "voided_refunded" : "voided");
        return new SubmitResult(finalMode, txRes.result().requestId(), totalRefunded);
    }

    /**
     * 0.9.2 #6 审计加固（P0-2 + P0-3 + P0-4）：
     * 1) 严格由后端调用 payService.quote(afterOrder) 按含折扣/抹零/包厢低消差额的真实应收算封顶 maxRefund，退赠品强制为 0；
     * 2) 自定义 splits 逐笔校验 paymentId 属于本单、非团购、未超单笔可退、合计不超 maxRefund；
     * 3) 识别支付通道收款并标记 channel=true，确保通道退款在事务外执行。
     */
    private List<PlannedRefund> buildDirectRefundPlansInTx(Long orderId, Long reqId, String itemPaidMethod,
                                                           boolean onTablePaid, boolean itemPaidMark,
                                                           int voidedChargedAmt, int payableBefore, List<RefundSplit> splits) {
        if (voidedChargedAmt <= 0) {
            if (splits != null && splits.stream().anyMatch(sp -> sp != null && sp.amount() != null && sp.amount() > 0)) {
                throw exception(REFUND_AMOUNT_INVALID, "0");
            }
            return List.of();
        }
        BarOrderDO afterOrder = orderMapper.selectById(orderId);
        int paidNet = Math.max(0, nz(afterOrder.getPaidAmount()) - nz(afterOrder.getRefundAmount()));
        if (paidNet <= 0) {
            if (splits != null && splits.stream().anyMatch(sp -> sp != null && sp.amount() != null && sp.amount() > 0)) {
                throw exception(REFUND_AMOUNT_INVALID, "0");
            }
            return List.of();
        }
        // P0-2 + L3 Carbon R2 P0-1：统一使用 quote(afterOrder)，区分在座已结清 / 未标项直退（按 -normalDue 扣减单点实付封顶，覆盖挂账+预收混合单）
        BarPayService.Quote afterQ = payService.quote(afterOrder);
        int afterPayable = afterQ.getPayable();
        int normalPaidNet = Math.max(0, paidNet - afterQ.getGrouponPaid());
        int maxRefund = onTablePaid
                ? Math.max(0, paidNet - afterPayable)
                : (!itemPaidMark
                        ? Math.min(normalPaidNet, Math.max(0, -afterQ.getNormalDue()))
                        : Math.min(normalPaidNet, Math.max(0, payableBefore - afterPayable)));
        if (maxRefund <= 0) {
            if (splits != null && splits.stream().anyMatch(sp -> sp != null && sp.amount() != null && sp.amount() > 0)) {
                throw exception(REFUND_AMOUNT_INVALID, "0");
            }
            return List.of();
        }
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .ne(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                .orderByDesc(BarPaymentDO::getId));
        Map<Long, BarPaymentDO> payById = new HashMap<>();
        for (BarPaymentDO p : pays) {
            payById.put(p.getId(), p);
        }
        List<PlannedRefund> out = new ArrayList<>();
        if (splits != null && !splits.isEmpty()) {
            // P0-3：逐笔严检属于本单、非团购、不超单笔余额、总和不超 maxRefund
            Map<Long, Integer> usedByPay = new HashMap<>();
            int sum = 0;
            int idx = 0;
            for (RefundSplit sp : splits) {
                if (sp == null || sp.amount() == null || sp.amount() <= 0) {
                    continue;
                }
                if (sp.paymentId() == null) {
                    throw exception(REFUND_ORDER_INVALID);
                }
                BarPaymentDO p = payById.get(sp.paymentId());
                if (p == null) {
                    throw exception(REFUND_ORDER_INVALID);
                }
                int can = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
                int used = usedByPay.getOrDefault(p.getId(), 0);
                if (Math.addExact(used, sp.amount()) > can) {
                    throw exception(REFUND_AMOUNT_INVALID, BarDiscountLogService.yuan(can));
                }
                usedByPay.put(p.getId(), Math.addExact(used, sp.amount()));
                sum = Math.addExact(sum, sp.amount());
                String rRid = "vref-" + reqId + "-" + (++idx);
                if (rRid.length() > 36) rRid = rRid.substring(0, 36);
                out.add(new PlannedRefund(p.getId(), sp.amount(), rRid, isChannelPay(p.getId())));
            }
            if (sum > maxRefund) {
                throw exception(REFUND_AMOUNT_INVALID, BarDiscountLogService.yuan(maxRefund));
            }
            return out;
        }
        Integer preferMethod = methodCodeOf(itemPaidMethod);
        List<BarPaymentDO> ordered = new ArrayList<>(pays);
        ordered.sort((a, b) -> {
            boolean ma = preferMethod != null && preferMethod.equals(a.getMethod());
            boolean mb = preferMethod != null && preferMethod.equals(b.getMethod());
            if (ma != mb) return ma ? -1 : 1;
            return Long.compare(b.getId(), a.getId());
        });
        int remain = maxRefund;
        int seq = 0;
        for (BarPaymentDO p : ordered) {
            if (remain <= 0) break;
            int can = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
            if (can <= 0) continue;
            int take = Math.min(remain, can);
            String rRid = "vref-" + reqId + "-" + (++seq);
            if (rRid.length() > 36) rRid = rRid.substring(0, 36);
            out.add(new PlannedRefund(p.getId(), take, rRid, isChannelPay(p.getId())));
            remain -= take;
        }
        return out;
    }

    private static Integer methodCodeOf(String m) {
        if (m == null) return null;
        return switch (m.trim().toLowerCase()) {
            case "wx", "wechat", "微信" -> BarPaymentDO.METHOD_WECHAT;
            case "ali", "alipay", "支付宝" -> BarPaymentDO.METHOD_ALIPAY;
            case "cash", "现金" -> BarPaymentDO.METHOD_CASH;
            case "card", "member", "会员卡" -> BarPaymentDO.METHOD_MEMBER;
            default -> null;
        };
    }

    // ==================== 2) 已付款商品换品审批提交（#9 + 0.9.6 #7 支持 1 换多 / 多换多） ====================

    public SubmitResult submitSwap(Long itemId, Long newProductId, Integer newQuantity, String reason) {
        List<Long> ids = itemId == null ? List.of() : List.of(itemId);
        List<SwapTarget> targets = newProductId == null ? List.of()
                : List.of(new SwapTarget(newProductId, newQuantity == null ? 1 : newQuantity));
        return submitSwap(ids, targets, reason);
    }

    public SubmitResult submitSwap(List<Long> rawItemIds, List<SwapTarget> rawTargets, String reason) {
        String rsn = cleanReason(reason);
        List<Long> cleanOldIds = rawItemIds == null ? List.of()
                : rawItemIds.stream().filter(Objects::nonNull).distinct().toList();
        if (cleanOldIds.isEmpty() || cleanOldIds.size() > 30) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        if (rawTargets == null || rawTargets.isEmpty()) {
            throw exception(SWAP_PRODUCT_INVALID);
        }
        // 合并相同目标商品的数量（每项 1-99999，最多 20 款）
        Map<Long, Integer> targetQtyMap = new LinkedHashMap<>();
        for (SwapTarget t : rawTargets) {
            if (t == null || t.productId() == null) {
                throw exception(SWAP_PRODUCT_INVALID);
            }
            int q = t.quantity() == null ? 1 : t.quantity();
            if (q < 1 || q > BarOrderService.MAX_ITEM_QUANTITY) {
                throw exception(ADJUST_QUANTITY_INVALID, BarOrderService.MAX_ITEM_QUANTITY);
            }
            long merged = (long) targetQtyMap.getOrDefault(t.productId(), 0) + q;
            if (merged > BarOrderService.MAX_ITEM_QUANTITY) {
                throw exception(ADJUST_QUANTITY_INVALID, BarOrderService.MAX_ITEM_QUANTITY);
            }
            targetQtyMap.put(t.productId(), (int) merged);
        }
        if (targetQtyMap.size() > 20) {
            throw exception(SWAP_PRODUCT_INVALID);
        }

        BarOrderItemDO peekItem = itemMapper.selectById(cleanOldIds.get(0));
        if (peekItem == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        return transactionTemplate.execute(tx -> {
            BarOrderDO order = minSpendService.lockOrderWithSit(peekItem.getOrderId());
            boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
            if (order.getStatus() != BarOrderDO.STATUS_OPEN && !onTablePaid) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (onTablePaid) {
                if (order.getCreditAmount() != null && order.getCreditAmount() > 0) {
                    throw exception(CREDIT_BLOCKS_REOPEN);
                }
                List<BarRefundDO> postRefunds = payService.getRefundList(order.getId()).stream()
                        .filter(r -> Boolean.TRUE.equals(r.getAfterSettle())).toList();
                if (!postRefunds.isEmpty()) {
                    throw exception(REOPEN_HAS_REFUND);
                }
            }
            requireNoPendingPay(order.getId());

            List<SwapOldEntry> oldEntries = new ArrayList<>();
            Map<Long, Integer> oldReleasedByProd = new HashMap<>();
            int oldTotal = 0;
            int totalOldQty = 0;
            boolean anyPaid = false;
            boolean anyUnpaid = false;
            boolean anyPrepayPending = false;
            boolean anyNonPrepayPending = false;
            boolean anySelfOrder = false;
            boolean anyCashierOrder = false;
            for (Long oid : cleanOldIds) {
                BarOrderItemDO item = itemMapper.selectById(oid);
                if (item == null || !order.getId().equals(item.getOrderId())) {
                    throw exception(ADJUST_ITEM_NOT_EXISTS);
                }
                // L3 Helium P0-4 / Carbon P0-2：严禁在 STATUS_OPEN 下换掉已被活跃挂账覆盖的明细
                payService.requireNoActiveCreditForItems(order.getId(), item.getBatchId(), List.of(item.getId()));
                // 1.0.10 昨日-26（3-1A）：允许整份套餐换品，仅严格禁止单独勾选套餐子杯
                if (BarOrderItemDO.isBundleChild(item)) {
                    throw exception(COMBO_SWAP_NOT_ALLOWED);
                }
                if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                        || Boolean.TRUE.equals(item.getOpenGift())
                        || nz(item.getGiftQuantity()) > 0
                        || Boolean.TRUE.equals(item.getSwapDiffPending())) {
                    throw exception(SWAP_ITEM_INVALID);
                }
                BarOrderBatchDO itemBatch = item.getBatchId() == null ? null : batchMapper.selectById(item.getBatchId());
                if (itemBatch != null && Boolean.TRUE.equals(itemBatch.getPrepayCanceled())) {
                    throw exception(PREPAY_BATCH_LOCKED);
                }
                if (itemBatch != null && Boolean.TRUE.equals(itemBatch.getSelfOrder())) {
                    anySelfOrder = true;
                } else {
                    anyCashierOrder = true;
                }
                int avail = nz(item.getQuantity()) - nz(item.getVoidQuantity());
                if (avail <= 0) {
                    throw exception(SWAP_ITEM_INVALID);
                }
                // 校验存酒拦截（含套餐子杯已存酒）
                checkSwapVoidHooks(order, item, BarOrderItemDO.isCombo(item), avail);
                // 1.4.0 #4（Carbon P1-2）：复台后已结清批次（settled_mark=true）商品按已付换品约束处理，严禁走未付低价换品
                boolean itemPaid = Boolean.TRUE.equals(item.getPaidMark()) || onTablePaid
                        || (itemBatch != null && Boolean.TRUE.equals(itemBatch.getSettledMark()));
                if (itemPaid) {
                    anyPaid = true;
                } else {
                    anyUnpaid = true;
                    if (itemBatch != null && Boolean.TRUE.equals(itemBatch.getPrepayPending())) {
                        anyPrepayPending = true;
                    } else {
                        anyNonPrepayPending = true;
                    }
                }
                requireNoPendingOnItem(order.getId(), oid);
                int amt = BarOrderService.safeLineAmount(nz(item.getUnitPrice()), avail);
                oldTotal = BarOrderService.safeAddAmount(oldTotal, amt);
                totalOldQty = BarOrderService.safeAddQty(totalOldQty, avail);
                SwapOldEntry oe = new SwapOldEntry();
                oe.setItemId(item.getId());
                oe.setProductName(item.getProductName());
                oe.setUnitPrice(nz(item.getUnitPrice()));
                oe.setQuantity(avail);
                oe.setAmount(amt);
                oldEntries.add(oe);
                if (item.getProductId() != null) {
                    oldReleasedByProd.merge(item.getProductId(), avail, Integer::sum);
                }
            }
            if (anyPaid && anyUnpaid) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("已付款与未付款商品不能混选换品，请分开操作");
            }
            if (anyPrepayPending && anyNonPrepayPending) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("未结未出票与已出票后结商品不能混选换品，请分开操作");
            }
            if (anySelfOrder && anyCashierOrder) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("客人扫码点单与收银台点单商品不能混选换品，请分开操作");
            }
            boolean unpaidSwap = anyUnpaid;
            boolean prepaySwap = unpaidSwap && anyPrepayPending;
            boolean selfOrderSwap = anySelfOrder;

            List<SwapNewEntry> newEntries = new ArrayList<>();
            Map<Long, BarProductDO> newProdCache = new HashMap<>();
            int newTotal = 0;
            int totalNewQty = 0;
            List<String> newLabels = new ArrayList<>();
            for (Map.Entry<Long, Integer> e : targetQtyMap.entrySet()) {
                BarProductDO prod = productMapper.selectById(e.getKey());
                if (prod == null || Objects.equals(prod.getStatus(), BarProductDO.STATUS_OFF)
                        || Boolean.FALSE.equals(prod.getAllowSale())) {
                    throw exception(SWAP_PRODUCT_INVALID);
                }
                newProdCache.put(prod.getId(), prod);
                int q = e.getValue();
                boolean isTargetCombo = Objects.equals(prod.getProductType(), BarProductDO.TYPE_COMBO);
                if (isTargetCombo) {
                    // 1.0.10 昨日-26（3-1A）& rc2 P1-4：校验套餐及展开的全部子杯未估清且限量充足，杜绝挂审锁单后审批硬崩
                    BarComboService.ResolvedCombo rc = comboService.resolveOrderCombo(prod, q, null, false);
                    requireComboChildrenAvailable(rc, q);
                }
                BarProductSkuDO swapSku = resolveSwapSku(prod);
                if (soldoutService.effectiveOfSku(swapSku, prod).isSoldOut()) {
                    throw exception(SWAP_PRODUCT_INVALID);
                }
                // Helium P1-5：单价必须与实际扣减的 swapSku 价格一致，防低价默认规格下架后误按低价卖高价规格
                int unit = swapSku != null ? nz(swapSku.getPrice()) : nz(prod.getPrice());
                int amt = BarOrderService.safeLineAmount(unit, q);
                newTotal = BarOrderService.safeAddAmount(newTotal, amt);
                totalNewQty = BarOrderService.safeAddQty(totalNewQty, q);
                SwapNewEntry ne = new SwapNewEntry();
                ne.setProductId(prod.getId());
                ne.setProductName(prod.getName());
                ne.setUnitPrice(unit);
                ne.setQuantity(q);
                ne.setAmount(amt);
                newEntries.add(ne);
                newLabels.add(prod.getName() + "×" + q);
            }

            // 1.0.12-rc2 P1-1：提审前置校验桌台可见限制与净增桌台限点（防未结免审直换与无效挂审单绕过）
            tableRuleService.validateOrderItemsInTx(order, targetQtyMap, newProdCache, oldReleasedByProd);

            // 已付换品严格限制新总额 >= 原总额防变相退款；未结单尚未收款允许任意价格直接更换
            if (!unpaidSwap && newTotal < oldTotal) {
                throw exception(SWAP_PRICE_TOO_LOW);
            }
            // v1.4.0 Slice 1 (#8 Helium P2-1)：前置校验换品后整单金额不越界
            BarOrderService.safeAddAmount(Math.max(0L, (long) nz(order.getTotalAmount()) - oldTotal), newTotal);
            int diff = unpaidSwap ? 0 : (newTotal - oldTotal);

            SwapPayload payload = new SwapPayload();
            payload.setOldItems(oldEntries);
            payload.setNewItems(newEntries);
            payload.setOldTotal(oldTotal);
            payload.setNewTotal(newTotal);
            payload.setUnpaidSwap(unpaidSwap);
            payload.setPrepayPendingSwap(prepaySwap);
            payload.setSelfOrderSwap(selfOrderSwap);

            String summaryName = newEntries.size() == 1
                    ? newEntries.get(0).getProductName()
                    : String.join("+", newLabels);
            if (summaryName.length() > 64) {
                summaryName = summaryName.substring(0, 61) + "...";
            }

            BarPermService.Perms perms = permService.current();
            boolean directSwap = perms.isOwner() || perms.isCanVoid();
            boolean directRefund = perms.isOwner() || perms.isCanRefund();
            // 1.0.10 昨日-26（3-2A）：未结未出票免审直接换；已出票后结/已付按原权限与审批分流
            boolean canExecuteDirect = prepaySwap || (directSwap && (!onTablePaid || directRefund));
            Long me = SecurityFrameworkUtils.getLoginUserId();
            LocalDateTime now = LocalDateTime.now();

            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setReqType(BarVoidRequestDO.TYPE_SWAP);
            req.setItemId(oldEntries.get(0).getItemId());
            req.setQuantity(totalOldQty);
            req.setPart(BarAdjustService.PART_CHARGED);
            req.setReason(rsn);
            req.setApplicantId(me);
            req.setAppliedAt(now);
            req.setSwapProductId(newEntries.get(0).getProductId());
            req.setSwapProductName(summaryName);
            req.setSwapUnitPrice(newEntries.size() == 1 ? newEntries.get(0).getUnitPrice() : newTotal);
            req.setSwapQuantity(totalNewQty);
            req.setSwapDiffAmount(diff);
            req.setExtraJson(JSONUtil.toJsonStr(payload));
            if (!canExecuteDirect) {
                if (!shopSettingService.swapApprovalEnabled()) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店参数已关闭换品审批，请联系有退品权限人员直接处理");
                }
                req.setStatus(BarVoidRequestDO.STATUS_PENDING);
                voidRequestMapper.insert(req);
                return new SubmitResult("pending", req.getId(), 0);
            }
            // 0.9.2 #6 有权限免审直接换品：平价直接出票、高价直接进待补差
            req.setStatus(BarVoidRequestDO.STATUS_APPROVED);
            req.setReviewerId(me);
            req.setReviewedAt(now);
            req.setReviewNote("有权直接换品");
            voidRequestMapper.insert(req);
            boolean needDiffPay = approveSwapInTx(order, req, me);
            return new SubmitResult(needDiffPay ? "swapped_diff" : "swapped", req.getId(), 0);
        });
    }

    // ==================== 3) 超额赠送审批提交（#4） ====================

    public SubmitResult submitOverGift(Long orderId, List<Long> itemIds, List<BarOrderService.PlaceItem> placeItems, String reason) {
        permService.requireGift();
        String rsn = cleanReason(reason);
        boolean byItems = itemIds != null && !itemIds.isEmpty();
        boolean byPlace = placeItems != null && !placeItems.isEmpty();
        if (!byItems && !byPlace) {
            throw exception(OVER_GIFT_EMPTY);
        }
        Long reqId = transactionTemplate.execute(tx -> {
            BarOrderDO order = minSpendService.lockOrderWithSit(orderId);
            boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
            if (order.getStatus() != BarOrderDO.STATUS_OPEN && !(byPlace && onTablePaid)) {
                throw exception(ORDER_NOT_OPEN);
            }
            requireNoPendingPay(order.getId());

            OverGiftPayload payload = new OverGiftPayload();
            int totalAmt = 0;
            int totalQty = 0;
            List<String> labels = new ArrayList<>();
            Long firstItemId = null;

            if (byItems) {
                List<Long> cleanIds = itemIds.stream().filter(Objects::nonNull).distinct().toList();
                if (cleanIds.isEmpty()) {
                    throw exception(OVER_GIFT_EMPTY);
                }
                for (Long id : cleanIds) {
                    BarOrderItemDO it = itemMapper.selectById(id);
                    if (it == null || !order.getId().equals(it.getOrderId())) {
                        throw exception(ADJUST_ITEM_NOT_EXISTS);
                    }
                    if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                        throw exception(GROUPON_NO_GIFT);
                    }
                    if (Boolean.TRUE.equals(it.getPaidMark())) {
                        throw exception(SPLIT_ITEM_USE_REFUND);
                    }
                    if (Boolean.TRUE.equals(it.getSwapDiffPending())) {
                        throw exception(SWAP_DIFF_PENDING_LOCKED);
                    }
                    // 1.5.3 #2：允许对未结先付批次（prepayPending）勾选提交超额赠送审批；已取消批次（prepayCanceled）仍严禁操作
                    BarOrderBatchDO itBatch = it.getBatchId() == null ? null : batchMapper.selectById(it.getBatchId());
                    if (itBatch != null && Boolean.TRUE.equals(itBatch.getPrepayCanceled())) {
                        throw exception(PREPAY_BATCH_LOCKED);
                    }
                    permService.requireGiftProductAllowed(it.getProductId());
                    int charged = nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity());
                    if (charged <= 0) {
                        throw exception(ADJUST_QUANTITY_INVALID, 0);
                    }
                    requireNoPendingOnItem(order.getId(), id);
                    totalAmt = BarOrderService.safeAddAmount(totalAmt, BarOrderService.safeLineAmount(nz(it.getUnitPrice()), charged));
                    totalQty = BarOrderService.safeAddQty(totalQty, charged);
                    labels.add(it.getProductName() + "×" + charged);
                    if (firstItemId == null) {
                        firstItemId = id;
                    }
                }
                payload.setMode("items");
                payload.setItemIds(cleanIds);
            } else {
                for (BarOrderService.PlaceItem pi : placeItems) {
                    if (pi == null || pi.getGrouponId() != null) {
                        throw exception(GROUPON_NO_GIFT);
                    }
                    permService.requireGiftProductAllowed(pi.getProductId());
                    int q = pi.getQuantity() == null ? 1 : pi.getQuantity();
                    if (q < 1 || q > BarOrderService.MAX_ITEM_QUANTITY) {
                        throw exception(ADJUST_QUANTITY_INVALID, BarOrderService.MAX_ITEM_QUANTITY);
                    }
                    // Carbon P0-2 & P1-2：复用下单权威 SKU + 规格/套餐计价与换品强校验，杜绝低价骗批或毒丸挂审
                    BarOrderService.NormalPreview np;
                    BarComboService.ResolvedCombo rc = null;
                    try {
                        np = orderService.previewNormalItem(pi, false, true);
                        if (Objects.equals(np.product().getProductType(), BarProductDO.TYPE_COMBO)) {
                            rc = comboService.resolveOrderCombo(np.product(), q, pi.getComboPicks(), false);
                        }
                    } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                        throw exception(SWAP_PRODUCT_INVALID);
                    }
                    int unitP = rc != null ? np.basePrice() : np.unitPrice();
                    totalAmt = BarOrderService.safeAddAmount(totalAmt, BarOrderService.safeLineAmount(unitP, q));
                    totalQty = BarOrderService.safeAddQty(totalQty, q);
                    String rawSpec = rc != null ? rc.getSpecText() : np.specText();
                    String spText = rawSpec != null && !rawSpec.isBlank() ? "(" + rawSpec + ")" : "";
                    labels.add(np.product().getName() + spText + "×" + q);
                }
                payload.setMode("place");
                payload.setItems(placeItems);
            }
            payload.setSummary(String.join("、", labels));

            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setReqType(BarVoidRequestDO.TYPE_OVER_GIFT);
            req.setItemId(firstItemId);
            req.setQuantity(Math.max(1, totalQty));
            req.setPart(BarAdjustService.PART_CHARGED);
            req.setReason(rsn);
            req.setStatus(BarVoidRequestDO.STATUS_PENDING);
            req.setApplicantId(SecurityFrameworkUtils.getLoginUserId());
            req.setAppliedAt(LocalDateTime.now());
            req.setExtraJson(JSONUtil.toJsonStr(payload));
            req.setOverGiftAmount(totalAmt);
            voidRequestMapper.insert(req);
            return req.getId();
        });
        return new SubmitResult("pending", reqId);
    }

    // ==================== 4) 统一审核（通过 / 驳回，P0-3 双路径严密鉴权 + 防自审） ====================

    public void review(Long requestId, boolean approve, String note) {
        review(requestId, approve, note, null);
    }

    public void review(Long requestId, boolean approve, String note, Boolean restoreSoldout) {
        BarVoidRequestDO peek = requestId == null ? null : voidRequestMapper.selectById(requestId);
        if (peek == null || !Integer.valueOf(BarVoidRequestDO.STATUS_PENDING).equals(peek.getStatus())) {
            throw exception(VOID_REQ_NOT_EXISTS);
        }
        int reqType = BarVoidRequestDO.typeOf(peek.getReqType());
        BarPermService.Perms perms = permService.current();
        Long reviewer = SecurityFrameworkUtils.getLoginUserId();

        // P0-3 & 1.1.0 Batch 2 Helium P1-9：无论同意还是驳回，均按审批类型严格校验基础权与 6 区 extPerms 细权，严禁非店主自审超额赠！
        BarPermService.ExtPerms ext = perms.getExtPerms();
        if (reqType == BarVoidRequestDO.TYPE_OVER_GIFT) {
            if (!perms.isOwner() && (!perms.isCanAdmin() || (ext != null && Boolean.FALSE.equals(ext.getApproveOverGift())))) {
                throw exception(PERM_DENIED);
            }
            if (!perms.isOwner() && Objects.equals(peek.getApplicantId(), reviewer)) {
                throw exception(APPROVAL_SELF_DENIED);
            }
        } else {
            BarOrderDO peekOrd = peek.getOrderId() == null ? null : orderMapper.selectById(peek.getOrderId());
            boolean onTablePaid = peekOrd != null && peekOrd.getStatus() == BarOrderDO.STATUS_PAID;
            boolean extApproveOk = ext == null || (reqType == BarVoidRequestDO.TYPE_SWAP
                    ? !Boolean.FALSE.equals(ext.getApproveSwap())
                    : !Boolean.FALSE.equals(ext.getApproveVoid()));
            if (onTablePaid) {
                if (!perms.isOwner() && (!perms.isCanRefund() || !extApproveOk)) {
                    throw exception(PERM_DENIED);
                }
                if (!perms.isOwner() && Objects.equals(peek.getApplicantId(), reviewer)) {
                    throw exception(APPROVAL_SELF_DENIED);
                }
            } else if (!perms.isOwner() && (!perms.isCanVoid() || !extApproveOk)) {
                permService.requireVoid();
                if (!extApproveOk) {
                    throw exception(PERM_DENIED);
                }
            }
        }

        String rNote = note == null || note.isBlank() ? null : note.trim();
        if (rNote != null && rNote.length() > 100) {
            rNote = rNote.substring(0, 100);
        }
        String finalNote = rNote;

        if (!approve) {
            int upd = voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                    .eq(BarVoidRequestDO::getId, requestId)
                    .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                    .set(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_REJECTED)
                    .set(BarVoidRequestDO::getReviewerId, reviewer)
                    .set(BarVoidRequestDO::getReviewedAt, LocalDateTime.now())
                    .set(BarVoidRequestDO::getReviewNote, finalNote));
            if (upd == 0) {
                throw exception(VOID_REQ_NOT_EXISTS);
            }
            return;
        }

        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = minSpendService.lockOrderWithSit(peek.getOrderId());
            // 锁单后按真实状态二次校验审批权限（含 1.1.0 L3 P2-2 六区细权 approveSwap/approveVoid），彻底消除并发 TOCTOU 越权与非店主自审
            if (reqType != BarVoidRequestDO.TYPE_OVER_GIFT) {
                boolean lockedOnTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID;
                boolean lockedExtOk = ext == null || (reqType == BarVoidRequestDO.TYPE_SWAP
                        ? !Boolean.FALSE.equals(ext.getApproveSwap())
                        : !Boolean.FALSE.equals(ext.getApproveVoid()));
                if (lockedOnTablePaid) {
                    if (!perms.isOwner() && (!perms.isCanRefund() || !lockedExtOk)) {
                        throw exception(PERM_DENIED);
                    }
                    if (!perms.isOwner() && Objects.equals(peek.getApplicantId(), reviewer)) {
                        throw exception(APPROVAL_SELF_DENIED);
                    }
                } else if (!perms.isOwner() && (!perms.isCanVoid() || !lockedExtOk)) {
                    permService.requireVoid();
                    if (!lockedExtOk) {
                        throw exception(PERM_DENIED);
                    }
                }
            }
            int claimed = voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                    .eq(BarVoidRequestDO::getId, requestId)
                    .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                    .set(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_APPROVED)
                    .set(BarVoidRequestDO::getReviewerId, reviewer)
                    .set(BarVoidRequestDO::getReviewedAt, LocalDateTime.now())
                    .set(BarVoidRequestDO::getReviewNote, finalNote));
            if (claimed != 1) {
                throw exception(VOID_REQ_NOT_EXISTS);
            }

            if (reqType == BarVoidRequestDO.TYPE_VOID) {
                approveVoidInTx(peek, restoreSoldout);
            } else if (reqType == BarVoidRequestDO.TYPE_SWAP) {
                approveSwapInTx(order, peek, reviewer);
                opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_SWAP,
                        order.getId(), "审核通过换品（" + order.getTableNo() + " 桌）");
            } else if (reqType == BarVoidRequestDO.TYPE_OVER_GIFT) {
                approveOverGiftInTx(order, peek);
            }
        });
    }

    private void approveVoidInTx(BarVoidRequestDO peek, Boolean restoreSoldout) {
        approveVoidInTx(peek, restoreSoldout, false);
    }

    private void approveVoidInTx(BarVoidRequestDO peek, Boolean restoreSoldout, boolean unpaidPrepayDirect) {
        // P1-2：若审批通过时该单为在座已结清态，先自动反结账再退品，避免挂审后永远批不下来
        BarOrderDO curOrd = orderMapper.selectById(peek.getOrderId());
        if (curOrd != null && curOrd.getStatus() == BarOrderDO.STATUS_PAID) {
            if (curOrd.getOpenKey() == null) {
                throw exception(ORDER_NOT_OPEN);
            }
            orderService.reopenOrder(curOrd.getId());
        }
        BarOrderItemDO item = itemMapper.selectById(peek.getItemId());
        if (item == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        // L3 Helium P0-4 / Carbon P0-2：审批通过时二次强校验活跃挂账拦截（防提审后并发挂账）
        payService.requireNoActiveCreditForItems(peek.getOrderId(), item.getBatchId(), List.of(item.getId()));
        int avail = nz(item.getQuantity()) - nz(item.getVoidQuantity());
        if (avail <= 0 || peek.getQuantity() == null || peek.getQuantity() > avail) {
            throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, avail));
        }
        if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_SET) {
            List<BarPaymentDO> activeCoupons = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, peek.getOrderId())
                    .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                    .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_SET)
                    .eq(BarPaymentDO::getGrouponItemId, item.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .eq(BarPaymentDO::getCouponActive, BarPaymentDO.COUPON_ACTIVE)
                    .orderByDesc(BarPaymentDO::getId));
            int leftAfter = Math.max(0, avail - peek.getQuantity());
            int needUndo = Math.max(0, activeCoupons.size() - leftAfter);
            for (int i = 0; i < needUndo; i++) {
                BarPaymentDO cp = activeCoupons.get(i);
                String cRid = "vgpn-" + peek.getId() + "-" + cp.getId();
                if (cRid.length() > 36) {
                    cRid = cRid.substring(0, 36);
                }
                String rsn = "团购退品自动退券：" + (peek.getReason() == null ? "" : peek.getReason());
                if (rsn.length() > 50) {
                    rsn = rsn.substring(0, 50);
                }
                payService.refund(cp.getId(), cp.getAmount(), rsn, cRid, null, null);
            }
        }
        String fixedRid = "void-req-" + peek.getId();
        String part = peek.getPart() == null ? BarAdjustService.PART_CHARGED : peek.getPart();
        if (unpaidPrepayDirect) {
            adjustService.voidItemUnpaidPrepay(item.getId(), peek.getQuantity(), peek.getReason(), fixedRid, part, restoreSoldout);
        } else {
            adjustService.voidItemAfterApprove(item.getId(), peek.getQuantity(), peek.getReason(), fixedRid, part, restoreSoldout);
        }
        BarOrderDO afterOrd = orderMapper.selectById(peek.getOrderId());
        if (afterOrd != null) {
            payService.requireCreditNotOverpaid(afterOrd, payService.quote(afterOrd));
        }
    }

    /** 1.0.10-rc2 P1-4：提交套餐换品前预检展开的全部子杯估清与剩余限量，防挂审后审批硬崩 */
    private void requireComboChildrenAvailable(BarComboService.ResolvedCombo rc, int comboQty) {
        if (rc == null || rc.getChildren() == null || rc.getChildren().isEmpty()) {
            return;
        }
        Map<Long, Integer> needBySku = new LinkedHashMap<>();
        Map<Long, Long> prodIdBySku = new HashMap<>();
        for (BarComboService.ResolvedChild ch : rc.getChildren()) {
            if (ch.getSkuId() == null) continue;
            needBySku.merge(ch.getSkuId(), BarOrderService.safeMulQty(Math.max(1, ch.getSetQty()), comboQty), BarOrderService::safeAddQty);
            prodIdBySku.put(ch.getSkuId(), ch.getProductId());
        }
        if (needBySku.isEmpty()) return;
        List<BarProductSkuDO> skus = productSkuMapper.selectBatchIds(needBySku.keySet());
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(new HashSet<>(prodIdBySku.values())).stream()
                .collect(Collectors.toMap(BarProductDO::getId, x -> x, (a, b) -> a));
        Map<Long, BarSoldoutService.EffectiveState> effMap = soldoutService.effectiveMap(skus, prodMap);
        for (Map.Entry<Long, Integer> en : needBySku.entrySet()) {
            BarSoldoutService.EffectiveState st = effMap.getOrDefault(en.getKey(), BarSoldoutService.EffectiveState.NORMAL);
            if (st.isSoldOut() || (st.getRemainQty() != null && st.getRemainQty() < en.getValue())) {
                throw exception(SWAP_PRODUCT_INVALID);
            }
        }
    }

    private BarProductSkuDO resolveSwapSku(BarProductDO prod) {
        List<BarProductSkuDO> skus = productSkuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, prod.getId())
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        if (skus.isEmpty()) {
            return null;
        }
        // 1.0.9 P0-3：过滤停用、sellable=false 及已估清规格；若商品存在 SKU 但全部不可售直接抛 SWAP_PRODUCT_INVALID，严禁回退 prod.getPrice() 无 SKU 入单
        Map<Long, BarSoldoutService.EffectiveState> stMap = soldoutService.effectiveMap(skus, Map.of(prod.getId(), prod));
        BarProductSkuDO picked = skus.stream()
                .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF))
                .filter(s -> !Boolean.FALSE.equals(s.getSellable()))
                .filter(s -> !stMap.getOrDefault(s.getId(), BarSoldoutService.EffectiveState.NORMAL).isSoldOut())
                .findFirst().orElse(null);
        if (picked == null) {
            throw exception(SWAP_PRODUCT_INVALID);
        }
        return picked;
    }

    private boolean approveSwapInTx(BarOrderDO order, BarVoidRequestDO peek, Long reviewer) {
        boolean wasSettled = order.getStatus() == BarOrderDO.STATUS_PAID;
        if (wasSettled) {
            if (order.getOpenKey() == null) {
                throw exception(ORDER_NOT_OPEN);
            }
            orderService.reopenOrder(order.getId());
            order = orderMapper.selectById(order.getId());
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        requireNoPendingPay(order.getId());

        // 兼容 0.9.6 之前的老单品换品挂审单（无 extraJson）与 0.9.6 多原品/多新品换品单
        SwapPayload payload = parseSwapPayload(peek);
        if (payload == null || payload.getOldItems() == null || payload.getOldItems().isEmpty()
                || payload.getNewItems() == null || payload.getNewItems().isEmpty()) {
            payload = new SwapPayload();
            SwapOldEntry oe = new SwapOldEntry();
            oe.setItemId(peek.getItemId());
            oe.setQuantity(peek.getQuantity());
            payload.setOldItems(new ArrayList<>(List.of(oe)));
            SwapNewEntry ne = new SwapNewEntry();
            ne.setProductId(peek.getSwapProductId());
            ne.setProductName(peek.getSwapProductName());
            ne.setUnitPrice(nz(peek.getSwapUnitPrice()));
            ne.setQuantity(Math.max(1, nz(peek.getSwapQuantity())));
            ne.setAmount(BarOrderService.safeLineAmount(ne.getUnitPrice(), ne.getQuantity()));
            payload.setNewItems(new ArrayList<>(List.of(ne)));
        }

        boolean isUnpaidSwap = Boolean.TRUE.equals(payload.getUnpaidSwap());
        boolean isPrepaySwap = isUnpaidSwap && Boolean.TRUE.equals(payload.getPrepayPendingSwap());
        if (isUnpaidSwap && wasSettled) {
            throw exception(SWAP_ITEM_INVALID);
        }

        List<BarOrderItemDO> oldDbItems = new ArrayList<>();
        int oldTotal = 0;
        for (SwapOldEntry oe : payload.getOldItems()) {
            BarOrderItemDO oldItem = oe.getItemId() == null ? null : itemMapper.selectById(oe.getItemId());
            if (oldItem == null || !order.getId().equals(oldItem.getOrderId())) {
                throw exception(ADJUST_ITEM_NOT_EXISTS);
            }
            // L3 Helium P0-4 / Carbon P0-2：换品审批通过时二次强校验活跃挂账拦截
            payService.requireNoActiveCreditForItems(order.getId(), oldItem.getBatchId(), List.of(oldItem.getId()));
            if (isUnpaidSwap && Boolean.TRUE.equals(oldItem.getPaidMark())) {
                throw exception(SWAP_ITEM_INVALID);
            }
            int avail = nz(oldItem.getQuantity()) - nz(oldItem.getVoidQuantity());
            int swapOldQty = oe.getQuantity() == null ? avail : oe.getQuantity();
            if (avail <= 0 || swapOldQty <= 0 || swapOldQty > avail) {
                throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, avail));
            }
            checkSwapVoidHooks(order, oldItem, BarOrderItemDO.isCombo(oldItem), swapOldQty);
            int oldAmt = BarOrderService.safeLineAmount(nz(oldItem.getUnitPrice()), swapOldQty);
            oe.setProductName(oldItem.getProductName());
            oe.setUnitPrice(nz(oldItem.getUnitPrice()));
            oe.setQuantity(swapOldQty);
            oe.setAmount(oldAmt);
            oldTotal = BarOrderService.safeAddAmount(oldTotal, oldAmt);
            oldDbItems.add(oldItem);
        }

        int newTotal = 0;
        int totalNewQty = 0;
        Map<Long, BarProductDO> newProdMap = new HashMap<>();
        Map<Long, BarProductSkuDO> newSkuMap = new HashMap<>();
        Map<Long, BarComboService.ResolvedCombo> newComboMap = new HashMap<>();
        for (SwapNewEntry ne : payload.getNewItems()) {
            BarProductDO prod = ne.getProductId() == null ? null : productMapper.selectById(ne.getProductId());
            if (prod == null || Objects.equals(prod.getStatus(), BarProductDO.STATUS_OFF)
                    || Boolean.FALSE.equals(prod.getAllowSale())) {
                throw exception(SWAP_PRODUCT_INVALID);
            }
            int q = Math.max(1, nz(ne.getQuantity()));
            if (Objects.equals(prod.getProductType(), BarProductDO.TYPE_COMBO)) {
                BarComboService.ResolvedCombo rc = comboService.resolveOrderCombo(prod, q, null, false);
                requireComboChildrenAvailable(rc, q);
                newComboMap.put(prod.getId(), rc);
            }
            BarProductSkuDO swapSku = resolveSwapSku(prod);
            if (soldoutService.effectiveOfSku(swapSku, prod).isSoldOut()) {
                throw exception(SWAP_PRODUCT_INVALID);
            }
            newProdMap.put(prod.getId(), prod);
            if (swapSku != null) {
                newSkuMap.put(prod.getId(), swapSku);
            }
            int unit = nz(ne.getUnitPrice());
            int amt = BarOrderService.safeLineAmount(unit, q);
            ne.setQuantity(q);
            ne.setAmount(amt);
            newTotal = BarOrderService.safeAddAmount(newTotal, amt);
            totalNewQty = BarOrderService.safeAddQty(totalNewQty, q);
        }
        if (!isUnpaidSwap && newTotal < oldTotal) {
            throw exception(SWAP_PRICE_TOO_LOW);
        }
        int diff = isUnpaidSwap ? 0 : (newTotal - oldTotal);
        payload.setOldTotal(oldTotal);
        payload.setNewTotal(newTotal);
        // Carbon P0-3：先记录换品前真实应付（含低消补差），供新明细落库后再重算应付增幅
        int beforePayable = payService.quote(order).getPayable();

        // Carbon P1-R2-1：记录换出原品折后净额（按换出份数比例扣减行级 promoOff + memberPriceOff），防未结绑卡单拿原价差多收补差款
        int oldNetTotal = 0;
        for (int i = 0; i < oldDbItems.size(); i++) {
            BarOrderItemDO oldItem = oldDbItems.get(i);
            SwapOldEntry oe = payload.getOldItems().get(i);
            int curCharged = Math.max(0, nz(oldItem.getQuantity()) - nz(oldItem.getVoidQuantity()) - nz(oldItem.getGiftQuantity()));
            int rowOff = Math.addExact(nz(oldItem.getPromoOff()), nz(oldItem.getMemberPriceOff()));
            int swapOff = curCharged <= 0 ? 0
                    : (oe.getQuantity() >= curCharged ? rowOff
                    : (int) Math.round((double) rowOff * oe.getQuantity() / curCharged));
            oldNetTotal = Math.addExact(oldNetTotal, Math.max(0, oe.getAmount() - swapOff));
        }

        // 1.0.10-rc2 P1-2：未结未出票换品用 holdIfOpen 不强开班，且不写退单损耗流水
        BarShiftLock.Held held = isPrepaySwap ? shiftLock.holdIfOpen() : shiftLock.hold("换品审批");
        LocalDateTime now = LocalDateTime.now();

        // 1) 逐行退掉全部原商品（含套餐子杯联动）并记录调账留痕
        // 1.4.0 K2（Helium P1-2 / Carbon P1-4）：严格拆分 batch.orderedBy（实际点单人，用于点单业绩/出品）与 item.orderedBy（营销归属=order.staffId，自来客允许 null）
        // 1.5.0 Slice 1（Carbon P0-2 路径 B）：在清零原明细 paidMark 前记录原明细是否具备真实 paidMark，防纯代金券留桌平价换品伪造 item.paid_mark=true
        boolean anyOldItemPaidMark = oldDbItems.stream().anyMatch(it -> Boolean.TRUE.equals(it.getPaidMark()));
        Long primaryBatchOrderedBy = null;
        List<Long> oldItemIds = new ArrayList<>();
        List<BarSoldoutService.RestoreTarget> oldRestoreTargets = new ArrayList<>();
        Set<Long> touchedPrepayBatches = new LinkedHashSet<>();
        LocalDateTime inheritedPrepayExpireAt = null;
        boolean inheritedSelfOrder = Boolean.TRUE.equals(payload.getSelfOrderSwap());
        for (int i = 0; i < oldDbItems.size(); i++) {
            BarOrderItemDO oldItem = oldDbItems.get(i);
            SwapOldEntry oe = payload.getOldItems().get(i);
            oldItemIds.add(oldItem.getId());
            int swapOldQty = oe.getQuantity();
            int oldAmt = oe.getAmount();
            int newVoided = nz(oldItem.getVoidQuantity()) + swapOldQty;
            int leftCharged = Math.max(0, nz(oldItem.getQuantity()) - newVoided - nz(oldItem.getGiftQuantity()));
            BarOrderItemDO oldUpd = new BarOrderItemDO();
            oldUpd.setId(oldItem.getId());
            oldUpd.setVoidQuantity(newVoided);
            oldUpd.setAmount(Math.multiplyExact(nz(oldItem.getUnitPrice()), leftCharged));
            if (leftCharged <= 0) {
                oldUpd.setPaidMark(false);
                if (isUnpaidSwap) {
                    oldUpd.setSpecText("已换品隐藏");
                }
            }
            itemMapper.updateById(oldUpd);

            BarOrderBatchDO oldBatch = oldItem.getBatchId() == null ? null : batchMapper.selectById(oldItem.getBatchId());
            boolean oldUnmade = oldBatch == null || !Boolean.TRUE.equals(oldBatch.getMade()) || Boolean.TRUE.equals(oldItem.getHeld());
            if (oldUnmade && nz(oldItem.getSoldoutDeductedQty()) > nz(oldItem.getSoldoutRestoredQty())) {
                oldRestoreTargets.add(new BarSoldoutService.RestoreTarget(oldItem, Math.min(swapOldQty, nz(oldItem.getSoldoutDeductedQty()) - nz(oldItem.getSoldoutRestoredQty()))));
            }
            int batchLessCount = swapOldQty;
            List<BarOrderItemDO> voidedSwapCups = new ArrayList<>();
            if (BarOrderItemDO.isCombo(oldItem)) {
                List<BarOrderItemDO> children = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, order.getId())
                        .eq(BarOrderItemDO::getParentId, oldItem.getId())
                        .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
                int childVoidSum = 0;
                for (BarOrderItemDO ch : children) {
                    int chVoidAdd = Math.multiplyExact(Math.max(1, nz(ch.getSetQty())), swapOldQty);
                    int nextChVoid = Math.min(nz(ch.getQuantity()), nz(ch.getVoidQuantity()) + chVoidAdd);
                    int actualAdd = nextChVoid - nz(ch.getVoidQuantity());
                    if (actualAdd > 0) {
                        BarOrderItemDO chUpd = new BarOrderItemDO();
                        chUpd.setId(ch.getId());
                        chUpd.setVoidQuantity(nextChVoid);
                        itemMapper.updateById(chUpd);
                        childVoidSum += actualAdd;
                        voidedSwapCups.add(ch);
                        if (oldUnmade && nz(ch.getSoldoutDeductedQty()) > nz(ch.getSoldoutRestoredQty())) {
                            oldRestoreTargets.add(new BarSoldoutService.RestoreTarget(ch, Math.min(actualAdd, nz(ch.getSoldoutDeductedQty()) - nz(ch.getSoldoutRestoredQty()))));
                        }
                    }
                }
                batchLessCount = childVoidSum;
            }
            if (oldBatch != null) {
                if (primaryBatchOrderedBy == null && oldBatch.getOrderedBy() != null) {
                    primaryBatchOrderedBy = oldBatch.getOrderedBy();
                }
                if (payload.getSelfOrderSwap() == null && Boolean.TRUE.equals(oldBatch.getSelfOrder())) {
                    inheritedSelfOrder = true;
                }
                BarOrderBatchDO bUpd = new BarOrderBatchDO();
                bUpd.setId(oldBatch.getId());
                bUpd.setItemCount(Math.max(0, nz(oldBatch.getItemCount()) - batchLessCount));
                bUpd.setAmount(Math.max(0, nz(oldBatch.getAmount()) - oldAmt));
                batchMapper.updateById(bUpd);
                if (Boolean.TRUE.equals(oldBatch.getPrepayPending())) {
                    touchedPrepayBatches.add(oldBatch.getId());
                    if (oldBatch.getPrepayExpireAt() != null
                            && (inheritedPrepayExpireAt == null || oldBatch.getPrepayExpireAt().isBefore(inheritedPrepayExpireAt))) {
                        inheritedPrepayExpireAt = oldBatch.getPrepayExpireAt();
                    }
                }
            }

            if (!isPrepaySwap) {
                BarOrderAdjustDO adjLog = new BarOrderAdjustDO();
                adjLog.setOrderId(order.getId());
                adjLog.setBatchId(oldItem.getBatchId());
                adjLog.setItemId(oldItem.getId());
                adjLog.setType(BarOrderAdjustDO.TYPE_VOID);
                adjLog.setProductName(oldItem.getProductName());
                adjLog.setQuantity(swapOldQty);
                adjLog.setAmount(oldAmt);
                String adjReason = "换品退原品：" + (peek.getReason() == null ? "" : peek.getReason());
                adjLog.setReason(adjReason.length() > 50 ? adjReason.substring(0, 50) : adjReason);
                adjLog.setVoidPart(BarOrderAdjustDO.VOID_PART_CHARGED);
                adjLog.setOperatedBy(reviewer);
                adjLog.setOperatedAt(now);
                adjLog.setShiftId(held == null ? null : held.id());
                adjLog.setBizDate(held == null ? null : held.bizDate());
                String aRid = oldDbItems.size() == 1
                        ? "swap-void-" + peek.getId()
                        : "sv-" + peek.getId() + "-" + oldItem.getId();
                if (aRid.length() > 36) aRid = aRid.substring(0, 36);
                adjLog.setRequestId(aRid);
                adjustMapper.insert(adjLog);
                // 1.3.0 Slice 6A（Carbon P1-2 / P2-R2）：仅已出品原品才发退品单，且套餐原品透传被退子杯列表按子杯出品口分单
                if (!oldUnmade) {
                    printerService.dispatchVoidAfterCommit(order, oldItem, swapOldQty, adjLog.getId(), adjReason, voidedSwapCups);
                }
            }
        }
        // 1.0.10-rc2 P1-3：先暂存 oldRestoreTargets，待判定 needDiffPay=false 后再回补估清，防待补差撤销恢复原品时超卖
        for (Long pbId : touchedPrepayBatches) {
            List<BarOrderItemDO> remItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, pbId)
                    .ne(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
            if (remItems.stream().allMatch(x -> nz(x.getVoidQuantity()) >= nz(x.getQuantity()))) {
                batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getId, pbId)
                        .set(BarOrderBatchDO::getPrepayPending, false)
                        .set(BarOrderBatchDO::getPrepayExpireAt, null));
            }
        }

        // 1.0.12-rc2 P1-1：审批落库原子强拦（原品 voidQuantity 已落库，同品换规格不误杀，且挂审期间新配桌台规则实时生效）
        Map<Long, Integer> approveNewQtyByProd = new LinkedHashMap<>();
        for (SwapNewEntry ne : payload.getNewItems()) {
            if (ne != null && ne.getProductId() != null && ne.getQuantity() > 0) {
                approveNewQtyByProd.merge(ne.getProductId(), ne.getQuantity(), BarOrderService::safeAddQty);
            }
        }
        tableRuleService.validateOrderItemsInTx(order, approveNewQtyByProd, null);

        // 2) 更新订单总额 + 先插入新换品批次和明细（支持店内套餐父行 + KIND_IN_SET 子杯行），再调 quote 重算
        int nextTotal = BarOrderService.safeAddAmount(Math.max(0L, (long) nz(order.getTotalAmount()) - oldTotal), newTotal);
        BarOrderDO oUpd = new BarOrderDO();
        oUpd.setId(order.getId());
        oUpd.setTotalAmount(nextTotal);
        orderMapper.updateById(oUpd);
        order.setTotalAmount(nextTotal);

        int nextBatchNo = batchMapper.selectList(BarOrderBatchDO::getOrderId, order.getId()).stream()
                .mapToInt(b -> nz(b.getBatchNo())).max().orElse(0) + 1;
        BarOrderBatchDO newBatch = new BarOrderBatchDO();
        newBatch.setOrderId(order.getId());
        newBatch.setBatchNo(nextBatchNo);
        newBatch.setRemark(isPrepaySwap ? "未结换品" : isUnpaidSwap ? "后结换品" : "换品");
        newBatch.setItemCount(totalNewQty);
        newBatch.setAmount(newTotal);
        newBatch.setMade(false);
        newBatch.setBackfill(false);
        newBatch.setSelfOrder(inheritedSelfOrder);
        newBatch.setPrepayPending(isPrepaySwap);
        newBatch.setPrepayExpireAt(isPrepaySwap ? inheritedPrepayExpireAt : null);
        newBatch.setPrepayCanceled(false);
        newBatch.setOrderedBy(primaryBatchOrderedBy != null ? primaryBatchOrderedBy : peek.getApplicantId());
        newBatch.setOrderedAt(now);
        newBatch.setShiftId(held == null ? null : held.id());
        newBatch.setBizDate(held == null ? null : held.bizDate());
        newBatch.setRequestId("swap-batch-" + peek.getId());
        batchMapper.insert(newBatch);
        payload.setNewBatchId(newBatch.getId());

        List<BarOrderItemDO> insertedItems = new ArrayList<>();
        List<BarOrderItemDO> soldoutDeductItems = new ArrayList<>();
        List<Long> newItemIds = new ArrayList<>();
        int actualNewItemCount = 0;
        for (int idx = 0; idx < payload.getNewItems().size(); idx++) {
            SwapNewEntry ne = payload.getNewItems().get(idx);
            BarProductDO prod = newProdMap.get(ne.getProductId());
            BarComboService.ResolvedCombo rc = newComboMap.get(ne.getProductId());
            BarOrderItemDO newItem = new BarOrderItemDO();
            newItem.setOrderId(order.getId());
            newItem.setBatchId(newBatch.getId());
            newItem.setKind(BarOrderItemDO.KIND_NORMAL);
            newItem.setProductId(ne.getProductId());
            newItem.setIsCombo(rc != null);
            BarProductSkuDO swapSku = newSkuMap.get(ne.getProductId());
            if (swapSku != null) {
                newItem.setSkuId(swapSku.getId());
                newItem.setSkuName(swapSku.getName());
                newItem.setUnitRatio(swapSku.getUnitRatio() != null && swapSku.getUnitRatio() >= 1 ? swapSku.getUnitRatio() : 1);
            } else {
                newItem.setUnitRatio(1);
            }
            newItem.setProductName(ne.getProductName());
            newItem.setPicUrl(prod != null ? prod.getPicUrl() : null);
            String baseSpec = rc != null ? rc.getSpecText() : "";
            newItem.setSpecText(baseSpec.isEmpty() ? "换品" : baseSpec);
            newItem.setComboSnapshot(rc != null ? rc.getSnapshotJson() : null);
            newItem.setSpecs(List.of());
            newItem.setUnitPrice(ne.getUnitPrice());
            newItem.setOrigUnitPrice(swapSku != null && swapSku.getPrice() != null ? swapSku.getPrice() : ne.getUnitPrice());
            newItem.setMemberUnitPrice(swapSku != null ? swapSku.getMemberPrice() : null);
            newItem.setMemberPriceOff(0);
            newItem.setMemberPayPolicy(BarMemberPricingService.clampPolicy(prod != null ? prod.getMemberPayPolicy() : null));
            newItem.setQuantity(ne.getQuantity());
            newItem.setVoidQuantity(0);
            newItem.setVoidMadeQuantity(0);
            newItem.setVoidGiftQuantity(0);
            newItem.setGiftQuantity(0);
            newItem.setAmount(ne.getAmount());
            newItem.setPromoOff(0);
            // 1.4.0 K2（Helium P1-2 / Carbon P1-4）：新品营销归属严格取订单当前 staffId（自来客为 null），严禁回退 peek.getApplicantId() 窃取自来客提成
            newItem.setOrderedBy(order.getStaffId());
            newItem.setHeld(false);
            newItem.setSwapDiffPending(false);
            newItem.setSwapDiffAmount(null);
            newItem.setSwapRequestId(peek.getId());
            newItem.setPaidMark(false);
            newItem.setOpenGift(false);
            newItem.setStationId(prod != null && prod.getStationId() != null ? prod.getStationId() : BarProductDO.STATION_BAR);
            newItem.setCountMinSpend(prod == null || !Boolean.FALSE.equals(prod.getCountMinSpend()));
            newItem.setCountOrderPerf(prod == null || !Boolean.FALSE.equals(prod.getCountOrderPerf()));
            newItem.setCountMktPerf(prod == null ? true : (prod.getCountMktPerf() != null ? prod.getCountMktPerf() : !Boolean.FALSE.equals(prod.getCommissionable())));
            itemMapper.insert(newItem);
            ne.setNewItemId(newItem.getId());
            insertedItems.add(newItem);
            soldoutDeductItems.add(newItem);
            newItemIds.add(newItem.getId());
            if (rc != null && rc.getChildren() != null && !rc.getChildren().isEmpty()) {
                for (BarComboService.ResolvedChild ch : rc.getChildren()) {
                    BarOrderItemDO cup = new BarOrderItemDO();
                    cup.setOrderId(order.getId());
                    cup.setBatchId(newBatch.getId());
                    cup.setParentId(newItem.getId());
                    cup.setKind(BarOrderItemDO.KIND_IN_SET);
                    cup.setProductId(ch.getProductId());
                    cup.setSkuId(ch.getSkuId());
                    cup.setSkuName(ch.getSkuName());
                    cup.setUnitRatio(ch.getUnitRatio() != null && ch.getUnitRatio() >= 1 ? ch.getUnitRatio() : 1);
                    cup.setProductName(ch.getProductName());
                    cup.setPicUrl(ch.getPicUrl());
                    cup.setSpecText(ch.getSkuName() != null && !"份".equals(ch.getSkuName()) ? ch.getSkuName() : "");
                    cup.setSpecs(List.of());
                    cup.setUnitPrice(0);
                    cup.setOrigUnitPrice(0);
                    cup.setSetQty(ch.getSetQty());
                    int cupQty = BarOrderService.safeMulQty(ch.getSetQty(), ne.getQuantity());
                    cup.setQuantity(cupQty);
                    cup.setVoidQuantity(0);
                    cup.setVoidMadeQuantity(0);
                    cup.setVoidGiftQuantity(0);
                    cup.setGiftQuantity(0);
                    cup.setAmount(0);
                    cup.setPromoOff(0);
                    cup.setMemberPriceOff(0);
                    cup.setMemberPayPolicy(BarProductDO.MEMBER_PAY_ALL);
                    cup.setOrderedBy(newItem.getOrderedBy());
                    cup.setHeld(false);
                    cup.setPaidMark(false);
                    cup.setOpenGift(false);
                    cup.setStationId(ch.getStationId());
                    cup.setCountMinSpend(false);
                    cup.setCountOrderPerf(false);
                    cup.setCountMktPerf(false);
                    itemMapper.insert(cup);
                    soldoutDeductItems.add(cup);
                    actualNewItemCount += cupQty;
                }
            } else {
                actualNewItemCount += ne.getQuantity();
            }
        }
        // 1.0.5 Batch 2：换入新品及套餐子杯同样受并发估清防超卖约束（锁序 bar_order -> bar_sku_soldout ASC）
        soldoutService.deductForItemsInTx(order.getId(), soldoutDeductItems);

        // Carbon P0-1 #4 + Carbon P1-R2-1：新明细全部入库（含完整 memberUnitPrice/memberPayPolicy 快照）后再触发预设优惠与 3A 会员价重算
        totalNotifier.changed(order);

        if (isUnpaidSwap) {
            if (!oldRestoreTargets.isEmpty()) {
                soldoutService.restoreItemsInTx(oldRestoreTargets, BarSoldoutLogDO.ACTION_RESTORE_SWAP, "swap-old:" + peek.getId());
            }
            BarOrderBatchDO bUpd = new BarOrderBatchDO();
            bUpd.setId(newBatch.getId());
            bUpd.setItemCount(actualNewItemCount);
            bUpd.setPrepayPending(isPrepaySwap);
            bUpd.setMade(!isPrepaySwap);
            if (!isPrepaySwap) {
                bUpd.setMadeBy(reviewer);
                bUpd.setMadeAt(now);
            }
            batchMapper.updateById(bUpd);
            voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                    .eq(BarVoidRequestDO::getId, peek.getId())
                    .set(BarVoidRequestDO::getSwapNewItemId, newItemIds.get(0))
                    .set(BarVoidRequestDO::getSwapDiffAmount, 0)
                    .set(BarVoidRequestDO::getExtraJson, JSONUtil.toJsonStr(payload)));
            // Helium P1-1：未结换低价时绝不吞超付拦截（若已有部分收款/定金超新应收须先退再换）
            payService.afterTotalChanged(order, false, false);
            // 1.3.0 Slice 6A（Carbon P1-2）：未结非预付换品直出新品，事务提交后异步触发出品单+传菜单
            if (!isPrepaySwap) {
                printerService.dispatchOrderPlacedAfterCommit(order, newBatch, soldoutDeductItems);
            }
            return false;
        }

        int newNetTotal = 0;
        for (BarOrderItemDO freshNew : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .in(BarOrderItemDO::getId, newItemIds))) {
            newNetTotal = Math.addExact(newNetTotal,
                    Math.max(0, nz(freshNew.getAmount()) - nz(freshNew.getPromoOff()) - nz(freshNew.getMemberPriceOff())));
        }
        int netDiff = Math.max(0, newNetTotal - oldNetTotal);
        BarPayService.Quote afterQuote = payService.quote(order);
        int payableDelta = Math.max(netDiff, afterQuote.getPayable() - beforePayable);
        boolean needDiffPay = payableDelta > 0 && afterQuote.getNormalDue() > 0;
        int effectiveDiff = needDiffPay ? Math.min(payableDelta, afterQuote.getNormalDue()) : 0;

        // 1.5.0 Slice 1（Carbon P0-2 + P1-R2）：仅当被换出的原明细本身带有真实 paid_mark=true 时平价新品才继承 item.paid_mark=true（与 replacePaymentMarkItems 严格一一对应）；
        // 其余已结/代金券留桌平价换品一律仅置新批次 settled_mark=1，彻底杜绝混合批次单（批1实收+批2券抵）伪造单品 paid_mark=true
        boolean markNewPaidMark = !needDiffPay && anyOldItemPaidMark;
        BarOrderBatchDO bUpd = new BarOrderBatchDO();
        bUpd.setId(newBatch.getId());
        bUpd.setItemCount(actualNewItemCount);
        bUpd.setRemark(needDiffPay ? "换品待补差" : "平价换品");
        bUpd.setMade(!needDiffPay);
        if (!needDiffPay && !markNewPaidMark) {
            bUpd.setSettledMark(true);
        }
        if (!needDiffPay) {
            bUpd.setMadeBy(reviewer);
            bUpd.setMadeAt(now);
        }
        batchMapper.updateById(bUpd);

        for (int idx = 0; idx < insertedItems.size(); idx++) {
            BarOrderItemDO it = insertedItems.get(idx);
            String curSpec = it.getSpecText() == null || "换品".equals(it.getSpecText()) ? "" : ("·" + it.getSpecText());
            String nextSpec = (needDiffPay ? "换品·待补差" : "换品·平价直出") + curSpec;
            if (nextSpec.length() > 120) nextSpec = nextSpec.substring(0, 120);
            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getId, it.getId())
                    .set(BarOrderItemDO::getSpecText, nextSpec)
                    .set(BarOrderItemDO::getHeld, needDiffPay)
                    .set(BarOrderItemDO::getSwapDiffPending, needDiffPay)
                    .set(BarOrderItemDO::getSwapDiffAmount, needDiffPay ? (idx == 0 ? effectiveDiff : 0) : null)
                    .set(BarOrderItemDO::getPaidMark, markNewPaidMark));
        }

        // 平价换品同步更新原收款 markItems 并回补原未出品品项估清（待补差挂起时暂不回补，防撤销补差后超卖）
        if (!needDiffPay) {
            if (!oldRestoreTargets.isEmpty()) {
                soldoutService.restoreItemsInTx(oldRestoreTargets, BarSoldoutLogDO.ACTION_RESTORE_SWAP, "swap-old:" + peek.getId());
            }
            replacePaymentMarkItems(order.getId(), oldItemIds, newItemIds);
            // 1.3.0 Slice 6A（Carbon P1-2）：平价直出换品新品（含套餐子杯），事务提交后异步触发出品单+传菜单
            printerService.dispatchOrderPlacedAfterCommit(order, newBatch, soldoutDeductItems);
        }

        voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getId, peek.getId())
                .set(BarVoidRequestDO::getSwapNewItemId, newItemIds.get(0))
                .set(BarVoidRequestDO::getSwapDiffAmount, needDiffPay ? effectiveDiff : netDiff)
                .set(BarVoidRequestDO::getExtraJson, JSONUtil.toJsonStr(payload)));

        boolean shouldReClose = wasSettled && !needDiffPay && afterQuote.getRemaining() == 0 && afterQuote.getNormalDue() >= 0;
        payService.afterTotalChanged(order, false, true);
        if (shouldReClose) {
            payService.settle(order.getId(), false);
        }
        return needDiffPay;
    }

    /** 1.0.10-rc3 P1-2：判断目标商品是否属于未付先结未出票（prepayPending）批次，或该 requestId 已由 bar_void_request 受理（保障重试幂等） */
    public boolean isUnpaidPrepayOrHandledByVoidReq(Long itemId, String requestId) {
        if (requestId != null && !requestId.isBlank()
                && voidRequestMapper.selectCount(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getRequestId, requestId.trim())) > 0) {
            return true;
        }
        if (itemId == null) {
            return false;
        }
        BarOrderItemDO item = itemMapper.selectById(itemId);
        if (item == null || Boolean.TRUE.equals(item.getPaidMark()) || item.getBatchId() == null) {
            return false;
        }
        BarOrderBatchDO batch = batchMapper.selectById(item.getBatchId());
        return batch != null && Boolean.TRUE.equals(batch.getPrepayPending());
    }

    /** 1.0.10-rc3 P1-3：高价换品补差付清解除挂起后，事务内补回原未出品/等叫商品（含套餐子杯）的限量估清并迁移收款 markItems，防库存永久被吞 */
    public void onSwapDiffSettledInTx(Long orderId, java.util.Collection<Long> swapRequestIds) {
        if (orderId == null || swapRequestIds == null || swapRequestIds.isEmpty()) {
            return;
        }
        Set<Long> uniqueIds = new java.util.LinkedHashSet<>(swapRequestIds);
        for (Long reqId : uniqueIds) {
            if (reqId == null) {
                continue;
            }
            BarVoidRequestDO req = voidRequestMapper.selectById(reqId);
            if (req == null || !Objects.equals(req.getOrderId(), orderId)
                    || !Objects.equals(req.getReqType(), BarVoidRequestDO.TYPE_SWAP)) {
                continue;
            }
            SwapPayload payload = parseSwapPayload(req);
            List<SwapOldEntry> oldEntries = (payload != null && payload.getOldItems() != null && !payload.getOldItems().isEmpty())
                    ? payload.getOldItems()
                    : (req.getItemId() == null ? List.of() : List.of(createSingleOldEntry(req.getItemId(), req.getQuantity())));
            List<Long> oldItemIds = new ArrayList<>();
            List<BarSoldoutService.RestoreTarget> oldRestoreTargets = new ArrayList<>();
            for (SwapOldEntry oe : oldEntries) {
                if (oe == null || oe.getItemId() == null) {
                    continue;
                }
                BarOrderItemDO oldItem = itemMapper.selectById(oe.getItemId());
                if (oldItem == null || !Objects.equals(oldItem.getOrderId(), orderId)) {
                    continue;
                }
                oldItemIds.add(oldItem.getId());
                BarOrderBatchDO oldBatch = oldItem.getBatchId() == null ? null : batchMapper.selectById(oldItem.getBatchId());
                boolean oldUnmade = Boolean.TRUE.equals(oldItem.getHeld())
                        || (oldBatch != null && !Boolean.TRUE.equals(oldBatch.getMade()));
                if (!oldUnmade) {
                    continue;
                }
                int swapQty = Math.max(1, nz(oe.getQuantity()));
                int availParent = nz(oldItem.getSoldoutDeductedQty()) - nz(oldItem.getSoldoutRestoredQty());
                if (availParent > 0) {
                    oldRestoreTargets.add(new BarSoldoutService.RestoreTarget(oldItem, Math.min(swapQty, availParent)));
                }
                if (Boolean.TRUE.equals(oldItem.getIsCombo())) {
                    List<BarOrderItemDO> children = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, orderId)
                            .eq(BarOrderItemDO::getParentId, oldItem.getId())
                            .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
                    for (BarOrderItemDO ch : children) {
                        int availCh = nz(ch.getSoldoutDeductedQty()) - nz(ch.getSoldoutRestoredQty());
                        int chVoided = nz(ch.getVoidQuantity());
                        if (availCh > 0 && chVoided > 0) {
                            oldRestoreTargets.add(new BarSoldoutService.RestoreTarget(ch, Math.min(chVoided, availCh)));
                        }
                    }
                }
            }
            if (!oldRestoreTargets.isEmpty()) {
                soldoutService.restoreItemsInTx(oldRestoreTargets, BarSoldoutLogDO.ACTION_RESTORE_SWAP, "swap-paid:" + reqId);
            }
            List<Long> newItemIds = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, orderId)
                            .eq(BarOrderItemDO::getSwapRequestId, reqId)
                            .ne(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET))
                    .stream().map(BarOrderItemDO::getId).toList();
            if (!oldItemIds.isEmpty() && !newItemIds.isEmpty()) {
                replacePaymentMarkItems(orderId, oldItemIds, newItemIds);
            }
        }
    }

    private void replacePaymentMarkItems(Long orderId, List<Long> oldItemIds, List<Long> newItemIds) {
        if (orderId == null || oldItemIds == null || oldItemIds.isEmpty() || newItemIds == null || newItemIds.isEmpty()) {
            return;
        }
        Set<String> oldSet = oldItemIds.stream().map(String::valueOf).collect(Collectors.toSet());
        List<String> newStrs = newItemIds.stream().map(String::valueOf).toList();
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNotNull(BarPaymentDO::getMarkItems));
        boolean injectedNew = false;
        for (BarPaymentDO p : pays) {
            List<String> parts = new ArrayList<>(Arrays.asList(p.getMarkItems().split(",")));
            if (parts.stream().anyMatch(oldSet::contains)) {
                List<String> kept = new ArrayList<>();
                for (String s : parts) {
                    if (!oldSet.contains(s)) {
                        kept.add(s);
                    }
                }
                if (!injectedNew) {
                    for (String ns : newStrs) {
                        if (!kept.contains(ns)) kept.add(ns);
                    }
                    injectedNew = true;
                }
                BarPaymentDO upd = new BarPaymentDO();
                upd.setId(p.getId());
                upd.setMarkItems(kept.isEmpty() ? null : String.join(",", kept));
                paymentMapper.updateById(upd);
            }
        }
    }

    private void approveOverGiftInTx(BarOrderDO order, BarVoidRequestDO peek) {
        OverGiftPayload payload = peek.getExtraJson() == null || peek.getExtraJson().isBlank()
                ? null : JSONUtil.toBean(peek.getExtraJson(), OverGiftPayload.class);
        if (payload == null) {
            throw exception(OVER_GIFT_EMPTY);
        }
        boolean byPlace = !"items".equals(payload.getMode());
        boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
        if (order.getStatus() != BarOrderDO.STATUS_OPEN && !(byPlace && onTablePaid)) {
            throw exception(ORDER_NOT_OPEN);
        }
        requireNoPendingPay(order.getId());
        String fixedRid = "ogift-" + peek.getId();
        String rsn = "超额赠审批：" + (peek.getReason() == null ? "" : peek.getReason());
        if (rsn.length() > 50) {
            rsn = rsn.substring(0, 50);
        }
        if ("items".equals(payload.getMode())) {
            adjustService.giftItemsApproved(order.getId(), payload.getItemIds(), rsn, fixedRid, peek.getApplicantId());
        } else {
            adjustService.placeAndGiftApproved(order.getId(), payload.getItems(), rsn, fixedRid, peek.getApplicantId());
        }
    }

    // ==================== 5) 取消高价换品待补差（P0-2d & P0-3 加固版） ====================

    public void cancelSwapDiff(Long newItemId) {
        BarPermService.Perms perms = permService.current();
        if (!perms.isOwner() && !perms.isCanVoid()) {
            permService.requireVoid();
        }
        BarOrderItemDO peekItem = newItemId == null ? null : itemMapper.selectById(newItemId);
        if (peekItem == null || !Boolean.TRUE.equals(peekItem.getSwapDiffPending()) || peekItem.getSwapRequestId() == null) {
            throw exception(SWAP_CANCEL_INVALID);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = minSpendService.lockOrderWithSit(peekItem.getOrderId());
            if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(ORDER_NOT_OPEN);
            }
            requireNoPendingPay(order.getId());
            BarOrderItemDO curNew = itemMapper.selectById(newItemId);
            if (curNew == null || !Boolean.TRUE.equals(curNew.getSwapDiffPending()) || curNew.getSwapRequestId() == null
                    || nz(curNew.getVoidQuantity()) > 0 || nz(curNew.getGiftQuantity()) > 0) {
                throw exception(SWAP_CANCEL_INVALID);
            }
            Long swapReqId = curNew.getSwapRequestId();
            // 0.9.6 #7 找出同一换品单下全部待补差新品行（多换多/1换多整批一起取消）
            List<BarOrderItemDO> allNewItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId())
                    .eq(BarOrderItemDO::getSwapRequestId, swapReqId)
                    .eq(BarOrderItemDO::getSwapDiffPending, true));
            if (allNewItems.isEmpty()) {
                throw exception(SWAP_CANCEL_INVALID);
            }
            Set<String> newIdStrs = new HashSet<>();
            int totalNewAmt = 0;
            Set<Long> newBatchIds = new HashSet<>();
            for (BarOrderItemDO ni : allNewItems) {
                if (nz(ni.getVoidQuantity()) > 0 || nz(ni.getGiftQuantity()) > 0) {
                    throw exception(SWAP_CANCEL_INVALID);
                }
                newIdStrs.add(String.valueOf(ni.getId()));
                totalNewAmt = Math.addExact(totalNewAmt, nz(ni.getAmount()));
                if (ni.getBatchId() != null) newBatchIds.add(ni.getBatchId());
            }
            // P0-2d：若任一待补差新品已收到部分补差款，严禁直接取消（须先退回已收补差）
            boolean hasDiffPay = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                            .eq(BarPaymentDO::getOrderId, order.getId())
                            .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                            .isNotNull(BarPaymentDO::getMarkItems)).stream()
                    .anyMatch(p -> Arrays.stream(p.getMarkItems().split(",")).map(String::trim).anyMatch(newIdStrs::contains)
                            && (nz(p.getAmount()) - nz(p.getRefundedAmount())) > 0);
            if (hasDiffPay) {
                throw exception(SWAP_CANCEL_HAS_PAY);
            }

            BarVoidRequestDO req = voidRequestMapper.selectById(swapReqId);
            if (req == null || req.getItemId() == null) {
                throw exception(SWAP_CANCEL_INVALID);
            }
            SwapPayload payload = parseSwapPayload(req);
            List<SwapOldEntry> oldEntries = (payload != null && payload.getOldItems() != null && !payload.getOldItems().isEmpty())
                    ? payload.getOldItems()
                    : List.of(createSingleOldEntry(req.getItemId(), req.getQuantity()));

            // 1) 整批作废全部待补差新品及套餐子杯行与新批次
            List<BarOrderItemDO> cancelRestoreSource = new ArrayList<>(allNewItems);
            List<Long> newParentIds = allNewItems.stream().map(BarOrderItemDO::getId).toList();
            List<BarOrderItemDO> newChildren = newParentIds.isEmpty() ? List.of() : itemMapper.selectList(
                    new LambdaQueryWrapperX<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, order.getId())
                            .in(BarOrderItemDO::getParentId, newParentIds)
                            .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
            for (BarOrderItemDO ni : allNewItems) {
                BarOrderItemDO newUpd = new BarOrderItemDO();
                newUpd.setId(ni.getId());
                newUpd.setVoidQuantity(ni.getQuantity());
                newUpd.setAmount(0);
                newUpd.setHeld(false);
                newUpd.setSwapDiffPending(false);
                itemMapper.updateById(newUpd);
            }
            for (BarOrderItemDO ch : newChildren) {
                BarOrderItemDO chUpd = new BarOrderItemDO();
                chUpd.setId(ch.getId());
                chUpd.setVoidQuantity(ch.getQuantity());
                itemMapper.updateById(chUpd);
                cancelRestoreSource.add(ch);
            }
            // 1.0.5 Batch 2 (7A)：高价换品待补差新品及子杯未出品，撤销时原子回补同日同 epoch 数量估清
            List<BarSoldoutService.RestoreTarget> restoreTargets = cancelRestoreSource.stream()
                    .filter(ni -> nz(ni.getSoldoutDeductedQty()) > nz(ni.getSoldoutRestoredQty()))
                    .map(ni -> new BarSoldoutService.RestoreTarget(ni, nz(ni.getSoldoutDeductedQty()) - nz(ni.getSoldoutRestoredQty())))
                    .toList();
            if (!restoreTargets.isEmpty()) {
                soldoutService.restoreItemsInTx(restoreTargets, BarSoldoutLogDO.ACTION_RESTORE_SWAP, "cancel-swap:" + swapReqId);
            }
            for (Long nbid : newBatchIds) {
                BarOrderBatchDO nb = new BarOrderBatchDO();
                nb.setId(nbid);
                nb.setItemCount(0);
                nb.setAmount(0);
                batchMapper.updateById(nb);
            }

            // 2) 恢复全部原已付款商品（含原套餐子杯）及各自原批次（Carbon P1-R2：仅对确实存在真实按品收款覆盖的原明细恢复 paid_mark=true）
            Set<Long> activeCoveredItemIds = payService.activeMarkedItemIds(order.getId());
            int totalRestoreAmt = 0;
            for (SwapOldEntry oe : oldEntries) {
                BarOrderItemDO oldItem = oe.getItemId() == null ? null : itemMapper.selectById(oe.getItemId());
                if (oldItem == null) {
                    throw exception(ADJUST_ITEM_NOT_EXISTS);
                }
                int restoreQty = Math.min(nz(oldItem.getVoidQuantity()), Math.max(1, nz(oe.getQuantity())));
                int restoreAmt = Math.multiplyExact(nz(oldItem.getUnitPrice()), restoreQty);
                totalRestoreAmt = Math.addExact(totalRestoreAmt, restoreAmt);
                BarOrderItemDO oldUpd = new BarOrderItemDO();
                oldUpd.setId(oldItem.getId());
                oldUpd.setVoidQuantity(Math.max(0, nz(oldItem.getVoidQuantity()) - restoreQty));
                oldUpd.setAmount(nz(oldItem.getAmount()) + restoreAmt);
                if (activeCoveredItemIds.contains(oldItem.getId())) {
                    oldUpd.setPaidMark(true);
                }
                itemMapper.updateById(oldUpd);
                int batchAddCount = restoreQty;
                if (BarOrderItemDO.isCombo(oldItem)) {
                    List<BarOrderItemDO> oldChildren = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, order.getId())
                            .eq(BarOrderItemDO::getParentId, oldItem.getId())
                            .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
                    int chSum = 0;
                    for (BarOrderItemDO ch : oldChildren) {
                        int chRest = Math.min(nz(ch.getVoidQuantity()), Math.multiplyExact(Math.max(1, nz(ch.getSetQty())), restoreQty));
                        if (chRest > 0) {
                            BarOrderItemDO chUpd = new BarOrderItemDO();
                            chUpd.setId(ch.getId());
                            chUpd.setVoidQuantity(Math.max(0, nz(ch.getVoidQuantity()) - chRest));
                            itemMapper.updateById(chUpd);
                            chSum += chRest;
                        }
                    }
                    batchAddCount = chSum;
                }
                if (oldItem.getBatchId() != null) {
                    BarOrderBatchDO ob = batchMapper.selectById(oldItem.getBatchId());
                    if (ob != null) {
                        BarOrderBatchDO obUpd = new BarOrderBatchDO();
                        obUpd.setId(ob.getId());
                        obUpd.setItemCount(nz(ob.getItemCount()) + batchAddCount);
                        obUpd.setAmount(nz(ob.getAmount()) + restoreAmt);
                        batchMapper.updateById(obUpd);
                    }
                }
            }

            // 3) 逻辑删除换品退原品调账流水（兼容单品 swap-void-{id} 与多品 sv-{id}-*）
            adjustMapper.delete(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                    .eq(BarOrderAdjustDO::getOrderId, order.getId())
                    .and(w -> w.eq(BarOrderAdjustDO::getRequestId, "swap-void-" + req.getId())
                            .or().likeRight(BarOrderAdjustDO::getRequestId, "sv-" + req.getId() + "-")));

            // 4) 恢复订单总额
            int nextTotal = Math.max(0, nz(order.getTotalAmount()) - totalNewAmt + totalRestoreAmt);
            BarOrderDO oUpd = new BarOrderDO();
            oUpd.setId(order.getId());
            oUpd.setTotalAmount(nextTotal);
            orderMapper.updateById(oUpd);
            order.setTotalAmount(nextTotal);
            totalNotifier.changed(order);
            BarPayService.Quote restoredQuote = payService.quote(order);
            // 若恢复原品后出现超付（说明存在未带 markItems 的整单部分收款覆盖了补差），禁止直接取消换品以免吞款复结
            if (restoredQuote.getNormalDue() < 0) {
                throw exception(SWAP_CANCEL_HAS_PAY);
            }
            boolean reClose = BarSettleService.inReopen(order) && restoredQuote.getRemaining() == 0 && restoredQuote.getNormalDue() >= 0;
            payService.afterTotalChanged(order, false, true);
            if (reClose) {
                payService.settle(order.getId(), false);
            } else if (restoredQuote.getRemaining() == 0 && restoredQuote.getNormalDue() >= 0
                    && nz(order.getVoucherDiscountAmount()) > 0) {
                // 1.5.0 Slice 1（Carbon P1-R2）：代金券留桌单取消待补差换品回到 0 欠款时，恢复原批次 settled_mark=1（不触碰 item.paid_mark）
                Set<Long> restoredBatchIds = oldEntries.stream()
                        .map(SwapOldEntry::getItemId).filter(Objects::nonNull)
                        .map(itemMapper::selectById).filter(Objects::nonNull)
                        .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                if (!restoredBatchIds.isEmpty()) {
                    batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                            .in(BarOrderBatchDO::getId, restoredBatchIds)
                            .set(BarOrderBatchDO::getSettledMark, true));
                }
            }

            String note = (req.getReviewNote() == null ? "" : req.getReviewNote() + " · ") + "已取消补差恢复原品";
            if (note.length() > 100) {
                note = note.substring(0, 100);
            }
            voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                    .eq(BarVoidRequestDO::getId, req.getId())
                    .set(BarVoidRequestDO::getReviewNote, note));
        });
    }

    // ==================== 6) 审批中心查询与待审统计（P0-3 权限数据隔离） ====================

    private boolean isApprover() {
        BarPermService.Perms p = permService.current();
        return p.isOwner() || p.isCanVoid() || p.isCanAdmin();
    }

    public PendingSummary pendingSummary() {
        LambdaQueryWrapperX<BarVoidRequestDO> qw = new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING);
        if (!isApprover()) {
            qw.eq(BarVoidRequestDO::getApplicantId, SecurityFrameworkUtils.getLoginUserId());
        }
        List<BarVoidRequestDO> list = voidRequestMapper.selectList(qw);
        int v = 0, s = 0, g = 0;
        for (BarVoidRequestDO r : list) {
            int t = BarVoidRequestDO.typeOf(r.getReqType());
            if (t == BarVoidRequestDO.TYPE_SWAP) s++;
            else if (t == BarVoidRequestDO.TYPE_OVER_GIFT) g++;
            else v++;
        }
        return new PendingSummary(v + s + g, v, s, g);
    }

    public List<BarVoidRequestDO> listApprovals(String tab, Integer reqType) {
        LambdaQueryWrapperX<BarVoidRequestDO> qw = new LambdaQueryWrapperX<>();
        if (!isApprover()) {
            qw.eq(BarVoidRequestDO::getApplicantId, SecurityFrameworkUtils.getLoginUserId());
        }
        if ("history".equalsIgnoreCase(tab)) {
            qw.in(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_APPROVED, BarVoidRequestDO.STATUS_REJECTED)
                    .orderByDesc(BarVoidRequestDO::getReviewedAt)
                    .orderByDesc(BarVoidRequestDO::getId)
                    .last("LIMIT 100");
        } else {
            qw.eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING);
            if (reqType != null && reqType >= 1 && reqType <= 3) {
                if (reqType == BarVoidRequestDO.TYPE_VOID) {
                    qw.and(w -> w.eq(BarVoidRequestDO::getReqType, BarVoidRequestDO.TYPE_VOID)
                            .or().isNull(BarVoidRequestDO::getReqType));
                } else {
                    qw.eq(BarVoidRequestDO::getReqType, reqType);
                }
            }
            qw.orderByDesc(BarVoidRequestDO::getId);
        }
        return voidRequestMapper.selectList(qw);
    }

    /** 直接退品时自动关闭该商品下残留的待审批记录（含多原品换品/多选超额赠送 extra_json 覆盖的非首行），防止旧「审」卡死结账 */
    public void closePendingByItem(Long itemId, Long operatorId, String note) {
        if (itemId == null) {
            return;
        }
        BarOrderItemDO item = itemMapper.selectById(itemId);
        List<Long> hitIds = new ArrayList<>();
        if (item != null && item.getOrderId() != null) {
            for (BarVoidRequestDO r : pendingOfOrder(item.getOrderId())) {
                if (coveredItemIds(r).contains(itemId)) {
                    hitIds.add(r.getId());
                }
            }
        }
        LambdaUpdateWrapper<BarVoidRequestDO> uw = new LambdaUpdateWrapper<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                .set(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_REJECTED)
                .set(BarVoidRequestDO::getReviewerId, operatorId)
                .set(BarVoidRequestDO::getReviewedAt, LocalDateTime.now())
                .set(BarVoidRequestDO::getReviewNote, note);
        if (!hitIds.isEmpty()) {
            uw.in(BarVoidRequestDO::getId, hitIds);
        } else {
            uw.eq(BarVoidRequestDO::getItemId, itemId);
        }
        voidRequestMapper.update(null, uw);
    }

    /** 整单存在待审事项（退品/换品/超额赠送）时拦住结账/呼叫收现/并台 */
    public void requireNoPending(Long orderId) {
        if (orderId != null && !pendingOfOrder(orderId).isEmpty()) {
            throw exception(VOID_APPROVAL_BLOCKS_PAY);
        }
    }

    /** P0-1 / P0-4：按品付款拦待审退品、换品及多选超额赠送关联的全部商品行 */
    public void requireItemsNotPending(Long orderId, Collection<Long> itemIds) {
        if (orderId == null || itemIds == null || itemIds.isEmpty()) {
            return;
        }
        Set<Long> idSet = new HashSet<>(itemIds);
        for (BarVoidRequestDO r : pendingOfOrder(orderId)) {
            for (Long pid : coveredItemIds(r)) {
                if (idSet.contains(pid)) {
                    throw exception(VOID_APPROVAL_BLOCKS_PAY);
                }
            }
        }
    }

    public List<BarVoidRequestDO> pendingOfOrder(Long orderId) {
        if (orderId == null) {
            return List.of();
        }
        return voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getOrderId, orderId)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                .orderByDesc(BarVoidRequestDO::getId));
    }

    public Map<Long, Integer> pendingCounts(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        List<BarVoidRequestDO> list = voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .in(BarVoidRequestDO::getOrderId, orderIds)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING));
        Map<Long, Integer> out = new HashMap<>();
        for (BarVoidRequestDO r : list) {
            out.merge(r.getOrderId(), 1, Integer::sum);
        }
        return out;
    }

    public Map<Long, List<BarVoidRequestDO>> pendingByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        return voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .in(BarVoidRequestDO::getOrderId, orderIds)
                        .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                        .orderByDesc(BarVoidRequestDO::getId))
                .stream().collect(Collectors.groupingBy(BarVoidRequestDO::getOrderId));
    }

    private String cleanReason(String reason) {
        String rsn = reason == null ? "" : reason.trim();
        if (rsn.isEmpty()) {
            throw exception(VOID_REQ_REASON_EMPTY);
        }
        return rsn.length() > 50 ? rsn.substring(0, 50) : rsn;
    }

    private void requireNoPendingPay(Long orderId) {
        long pendingPay = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING));
        if (pendingPay > 0) {
            throw exception(PAY_HAS_PENDING);
        }
    }

    private void requireNoPendingOnItem(Long orderId, Long itemId) {
        for (BarVoidRequestDO r : pendingOfOrder(orderId)) {
            if (coveredItemIds(r).contains(itemId)) {
                throw exception(VOID_REQ_ALREADY_PENDING);
            }
        }
    }

    private static SwapOldEntry createSingleOldEntry(Long itemId, Integer qty) {
        SwapOldEntry oe = new SwapOldEntry();
        oe.setItemId(itemId);
        oe.setQuantity(qty);
        return oe;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

}
