package cn.iocoder.yudao.module.bar.service;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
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

    public record SubmitResult(String mode, Long requestId) {}

    public record PendingSummary(int total, int voidCount, int swapCount, int overGiftCount) {}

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
    private BarProductMapper productMapper;
    @Resource
    private BarPermService permService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarPayService payService;
    @Resource
    @Lazy
    private BarOrderService orderService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private TransactionTemplate transactionTemplate;

    /** 提取一条审批单覆盖的全部商品明细 ID（含多选超额赠送 extraJson.itemIds） */
    public static Set<Long> coveredItemIds(BarVoidRequestDO r) {
        Set<Long> out = new LinkedHashSet<>();
        if (r == null) {
            return out;
        }
        if (r.getItemId() != null) {
            out.add(r.getItemId());
        }
        if (BarVoidRequestDO.typeOf(r.getReqType()) == BarVoidRequestDO.TYPE_OVER_GIFT
                && r.getExtraJson() != null && !r.getExtraJson().isBlank()) {
            try {
                OverGiftPayload p = JSONUtil.toBean(r.getExtraJson(), OverGiftPayload.class);
                if (p != null && p.getItemIds() != null) {
                    p.getItemIds().stream().filter(Objects::nonNull).forEach(out::add);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    // ==================== 1) 退品审批提交 ====================

    public SubmitResult submit(Long itemId, Integer quantity, String reason, String part, String requestId) {
        String rsn = cleanReason(reason);
        String normPart = BarAdjustService.PART_GIFT.equalsIgnoreCase(part)
                ? BarAdjustService.PART_GIFT : BarAdjustService.PART_CHARGED;
        BarOrderItemDO item = itemId == null ? null : itemMapper.selectById(itemId);
        if (item == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        int left = nz(item.getQuantity()) - nz(item.getVoidQuantity());
        int qty = quantity == null || quantity <= 0 ? Math.max(1, left) : quantity;

        Long reqId = transactionTemplate.execute(tx -> {
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, item.getOrderId()).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(ORDER_NOT_OPEN);
            }
            requireNoPendingPay(order.getId());
            BarOrderItemDO fresh = itemMapper.selectById(itemId);
            if (Boolean.TRUE.equals(fresh.getSwapDiffPending())) {
                throw exception(SWAP_DIFF_PENDING_LOCKED);
            }
            int avail = nz(fresh.getQuantity()) - nz(fresh.getVoidQuantity());
            int giftAvail = Math.min(nz(fresh.getGiftQuantity()), avail);
            int chargedAvail = Math.max(0, avail - giftAvail);
            int maxPartAvail = BarAdjustService.PART_GIFT.equals(normPart) ? giftAvail : avail;
            int finalQty = Boolean.TRUE.equals(fresh.getPaidMark()) ? avail : qty;
            if (avail <= 0 || finalQty <= 0 || finalQty > maxPartAvail || (BarAdjustService.PART_CHARGED.equals(normPart) && chargedAvail <= 0 && giftAvail <= 0)) {
                throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, maxPartAvail));
            }
            requireNoPendingOnItem(order.getId(), itemId);
            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setReqType(BarVoidRequestDO.TYPE_VOID);
            req.setItemId(itemId);
            req.setQuantity(finalQty);
            req.setPart(normPart);
            req.setReason(rsn);
            req.setStatus(BarVoidRequestDO.STATUS_PENDING);
            req.setApplicantId(SecurityFrameworkUtils.getLoginUserId());
            req.setAppliedAt(LocalDateTime.now());
            voidRequestMapper.insert(req);
            return req.getId();
        });
        return new SubmitResult("pending", reqId);
    }

    // ==================== 2) 已付款商品换品审批提交（#9） ====================

    public SubmitResult submitSwap(Long itemId, Long newProductId, Integer newQuantity, String reason) {
        String rsn = cleanReason(reason);
        int nQty = newQuantity == null ? 1 : newQuantity;
        if (nQty < 1 || nQty > 99) {
            throw exception(ADJUST_QUANTITY_INVALID, 99);
        }
        BarOrderItemDO peekItem = itemId == null ? null : itemMapper.selectById(itemId);
        if (peekItem == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        Long reqId = transactionTemplate.execute(tx -> {
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, peekItem.getOrderId()).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
            if (order.getStatus() != BarOrderDO.STATUS_OPEN && !onTablePaid) {
                throw exception(ORDER_NOT_OPEN);
            }
            // P0-2c：在座已结清单提前检查签单/售后退款条件，防止审批时才发现无法反结账
            if (onTablePaid) {
                if (order.getCreditAmount() != null && order.getCreditAmount() > 0) {
                    throw exception(CREDIT_BLOCKS_REOPEN);
                }
                if (orderService.getReopenableIds(List.of(order)).isEmpty() && !permService.current().isOwner()) {
                    // 普通员工提审时只需确认非售后退款/签单；最终审批由有权人执行，此处拦截有售后退款的已结单
                }
                List<BarRefundDO> postRefunds = payService.getRefundList(order.getId()).stream()
                        .filter(r -> Boolean.TRUE.equals(r.getAfterSettle())).toList();
                if (!postRefunds.isEmpty()) {
                    throw exception(REOPEN_HAS_REFUND);
                }
            }
            requireNoPendingPay(order.getId());
            BarOrderItemDO item = itemMapper.selectById(itemId);
            if (item == null || !order.getId().equals(item.getOrderId())) {
                throw exception(ADJUST_ITEM_NOT_EXISTS);
            }
            if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                    || Boolean.TRUE.equals(item.getOpenGift())
                    || nz(item.getGiftQuantity()) > 0
                    || Boolean.TRUE.equals(item.getSwapDiffPending())) {
                throw exception(SWAP_ITEM_INVALID);
            }
            int avail = nz(item.getQuantity()) - nz(item.getVoidQuantity());
            if (avail <= 0) {
                throw exception(SWAP_ITEM_INVALID);
            }
            boolean itemPaid = Boolean.TRUE.equals(item.getPaidMark()) || onTablePaid;
            if (!itemPaid) {
                throw exception(SWAP_ONLY_PAID_ITEM);
            }
            requireNoPendingOnItem(order.getId(), itemId);

            BarProductDO prod = newProductId == null ? null : productMapper.selectById(newProductId);
            if (prod == null || !Integer.valueOf(BarProductDO.STATUS_ON_SALE).equals(prod.getStatus())) {
                throw exception(SWAP_PRODUCT_INVALID);
            }
            int oldAmt = Math.multiplyExact(nz(item.getUnitPrice()), avail);
            int newUnit = nz(prod.getPrice());
            int newAmt = Math.multiplyExact(newUnit, nQty);
            if (newAmt < oldAmt) {
                throw exception(SWAP_PRICE_TOO_LOW);
            }
            int diff = newAmt - oldAmt;

            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setReqType(BarVoidRequestDO.TYPE_SWAP);
            req.setItemId(item.getId());
            req.setQuantity(avail);
            req.setPart(BarAdjustService.PART_CHARGED);
            req.setReason(rsn);
            req.setStatus(BarVoidRequestDO.STATUS_PENDING);
            req.setApplicantId(SecurityFrameworkUtils.getLoginUserId());
            req.setAppliedAt(LocalDateTime.now());
            req.setSwapProductId(prod.getId());
            req.setSwapProductName(prod.getName());
            req.setSwapUnitPrice(newUnit);
            req.setSwapQuantity(nQty);
            req.setSwapDiffAmount(diff);
            voidRequestMapper.insert(req);
            return req.getId();
        });
        return new SubmitResult("pending", reqId);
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
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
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
                    permService.requireGiftProductAllowed(it.getProductId());
                    int charged = nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity());
                    if (charged <= 0) {
                        throw exception(ADJUST_QUANTITY_INVALID, 0);
                    }
                    requireNoPendingOnItem(order.getId(), id);
                    totalAmt = Math.addExact(totalAmt, Math.multiplyExact(nz(it.getUnitPrice()), charged));
                    totalQty += charged;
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
                    BarProductDO prod = pi.getProductId() == null ? null : productMapper.selectById(pi.getProductId());
                    if (prod == null || !Integer.valueOf(BarProductDO.STATUS_ON_SALE).equals(prod.getStatus())) {
                        throw exception(SWAP_PRODUCT_INVALID);
                    }
                    int q = pi.getQuantity() == null ? 1 : pi.getQuantity();
                    if (q < 1 || q > 99) {
                        throw exception(ADJUST_QUANTITY_INVALID, 99);
                    }
                    totalAmt = Math.addExact(totalAmt, Math.multiplyExact(nz(prod.getPrice()), q));
                    totalQty += q;
                    labels.add(prod.getName() + "×" + q);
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
        BarVoidRequestDO peek = requestId == null ? null : voidRequestMapper.selectById(requestId);
        if (peek == null || !Integer.valueOf(BarVoidRequestDO.STATUS_PENDING).equals(peek.getStatus())) {
            throw exception(VOID_REQ_NOT_EXISTS);
        }
        int reqType = BarVoidRequestDO.typeOf(peek.getReqType());
        BarPermService.Perms perms = permService.current();
        Long reviewer = SecurityFrameworkUtils.getLoginUserId();

        // P0-3：无论同意还是驳回，均按审批类型严格校验权限，并严禁非店主自审自批超额赠送！
        if (reqType == BarVoidRequestDO.TYPE_OVER_GIFT) {
            if (!perms.isOwner() && !perms.isCanAdmin()) {
                throw exception(PERM_DENIED);
            }
            if (!perms.isOwner() && Objects.equals(peek.getApplicantId(), reviewer)) {
                throw exception(APPROVAL_SELF_DENIED);
            }
        } else {
            if (!perms.isOwner() && !perms.isCanVoid()) {
                permService.requireVoid();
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
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, peek.getOrderId()).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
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
                approveVoidInTx(peek);
            } else if (reqType == BarVoidRequestDO.TYPE_SWAP) {
                approveSwapInTx(order, peek, reviewer);
            } else if (reqType == BarVoidRequestDO.TYPE_OVER_GIFT) {
                approveOverGiftInTx(order, peek);
            }
        });
    }

    private void approveVoidInTx(BarVoidRequestDO peek) {
        BarOrderItemDO item = itemMapper.selectById(peek.getItemId());
        if (item == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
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
        adjustService.voidItemAfterApprove(item.getId(), peek.getQuantity(), peek.getReason(), fixedRid, part);
    }

    private void approveSwapInTx(BarOrderDO order, BarVoidRequestDO peek, Long reviewer) {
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
        BarOrderItemDO oldItem = itemMapper.selectById(peek.getItemId());
        if (oldItem == null || !order.getId().equals(oldItem.getOrderId())) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        int avail = nz(oldItem.getQuantity()) - nz(oldItem.getVoidQuantity());
        int swapOldQty = peek.getQuantity() == null ? avail : peek.getQuantity();
        if (avail <= 0 || swapOldQty <= 0 || swapOldQty > avail) {
            throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, avail));
        }
        int oldAmt = Math.multiplyExact(nz(oldItem.getUnitPrice()), swapOldQty);
        int newUnit = nz(peek.getSwapUnitPrice());
        int newQty = Math.max(1, nz(peek.getSwapQuantity()));
        int newAmt = Math.multiplyExact(newUnit, newQty);
        if (newAmt < oldAmt) {
            throw exception(SWAP_PRICE_TOO_LOW);
        }
        int diff = newAmt - oldAmt;

        BarShiftLock.Held held = shiftLock.hold("换品审批");
        LocalDateTime now = LocalDateTime.now();

        // 1) 退掉原已付商品行并记录调账留痕
        int newVoided = nz(oldItem.getVoidQuantity()) + swapOldQty;
        int leftCharged = Math.max(0, nz(oldItem.getQuantity()) - newVoided - nz(oldItem.getGiftQuantity()));
        BarOrderItemDO oldUpd = new BarOrderItemDO();
        oldUpd.setId(oldItem.getId());
        oldUpd.setVoidQuantity(newVoided);
        oldUpd.setAmount(Math.multiplyExact(nz(oldItem.getUnitPrice()), leftCharged));
        if (leftCharged <= 0) {
            oldUpd.setPaidMark(false);
        }
        itemMapper.updateById(oldUpd);

        BarOrderBatchDO oldBatch = oldItem.getBatchId() == null ? null : batchMapper.selectById(oldItem.getBatchId());
        if (oldBatch != null) {
            BarOrderBatchDO bUpd = new BarOrderBatchDO();
            bUpd.setId(oldBatch.getId());
            bUpd.setItemCount(Math.max(0, nz(oldBatch.getItemCount()) - swapOldQty));
            bUpd.setAmount(Math.max(0, nz(oldBatch.getAmount()) - oldAmt));
            batchMapper.updateById(bUpd);
        }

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
        adjLog.setShiftId(held.id());
        adjLog.setBizDate(held.bizDate());
        adjLog.setRequestId("swap-void-" + peek.getId());
        adjustMapper.insert(adjLog);

        // 2) 重算订单总额并核查低消/预收是否已覆盖补差（P0-2c：避免低消预付导致 normalDue==0 卡死新品）
        int nextTotal = nz(order.getTotalAmount()) - oldAmt + newAmt;
        BarOrderDO oUpd = new BarOrderDO();
        oUpd.setId(order.getId());
        oUpd.setTotalAmount(nextTotal);
        orderMapper.updateById(oUpd);
        order.setTotalAmount(nextTotal);
        totalNotifier.changed(order);

        BarPayService.Quote afterQuote = payService.quote(order);
        boolean needDiffPay = diff > 0 && afterQuote.getNormalDue() > 0;
        int effectiveDiff = needDiffPay ? Math.min(diff, afterQuote.getNormalDue()) : 0;

        // 3) 新增换品批次 + 新商品行
        int nextBatchNo = batchMapper.selectList(BarOrderBatchDO::getOrderId, order.getId()).stream()
                .mapToInt(b -> nz(b.getBatchNo())).max().orElse(0) + 1;
        BarOrderBatchDO newBatch = new BarOrderBatchDO();
        newBatch.setOrderId(order.getId());
        newBatch.setBatchNo(nextBatchNo);
        newBatch.setRemark(needDiffPay ? "换品待补差" : "平价换品");
        newBatch.setItemCount(newQty);
        newBatch.setAmount(newAmt);
        newBatch.setMade(!needDiffPay);
        if (!needDiffPay) {
            newBatch.setMadeBy(reviewer);
            newBatch.setMadeAt(now);
        }
        newBatch.setBackfill(false);
        newBatch.setSelfOrder(false);
        newBatch.setOrderedBy(oldItem.getOrderedBy() != null ? oldItem.getOrderedBy() : peek.getApplicantId());
        newBatch.setOrderedAt(now);
        newBatch.setShiftId(held.id());
        newBatch.setBizDate(held.bizDate());
        newBatch.setRequestId("swap-batch-" + peek.getId());
        batchMapper.insert(newBatch);

        BarProductDO prod = peek.getSwapProductId() == null ? null : productMapper.selectById(peek.getSwapProductId());
        BarOrderItemDO newItem = new BarOrderItemDO();
        newItem.setOrderId(order.getId());
        newItem.setBatchId(newBatch.getId());
        newItem.setKind(BarOrderItemDO.KIND_NORMAL);
        newItem.setProductId(peek.getSwapProductId());
        newItem.setProductName(peek.getSwapProductName());
        newItem.setPicUrl(prod != null ? prod.getPicUrl() : null);
        newItem.setSpecText(needDiffPay ? "换品·待补差" : "换品·平价直出");
        newItem.setSpecs(List.of());
        newItem.setUnitPrice(newUnit);
        newItem.setQuantity(newQty);
        newItem.setVoidQuantity(0);
        newItem.setVoidMadeQuantity(0);
        newItem.setVoidGiftQuantity(0);
        newItem.setGiftQuantity(0);
        newItem.setAmount(newAmt);
        newItem.setPromoOff(0);
        newItem.setOrderedBy(oldItem.getOrderedBy() != null ? oldItem.getOrderedBy() : peek.getApplicantId());
        newItem.setHeld(needDiffPay);
        newItem.setSwapDiffPending(needDiffPay);
        newItem.setSwapDiffAmount(needDiffPay ? effectiveDiff : null);
        newItem.setSwapRequestId(peek.getId());
        newItem.setPaidMark(!needDiffPay);
        newItem.setOpenGift(false);
        itemMapper.insert(newItem);

        // 平价换品同步更新原收款 markItems 以便支付渠道展示准确
        if (!needDiffPay) {
            replacePaymentMarkItem(order.getId(), oldItem.getId(), newItem.getId());
        }

        voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getId, peek.getId())
                .set(BarVoidRequestDO::getSwapNewItemId, newItem.getId()));

        // P0-2c：原本已在座结清的单，若换品后无欠款（平价或已被低消预收覆盖），显式重新结清保持账本与结清记录完整（仍保留占桌）
        boolean shouldReClose = wasSettled && !needDiffPay && afterQuote.getRemaining() == 0 && afterQuote.getNormalDue() >= 0;
        payService.afterTotalChanged(order, false, true);
        if (shouldReClose) {
            payService.settle(order.getId(), false);
        }
    }

    private void replacePaymentMarkItem(Long orderId, Long oldItemId, Long newItemId) {
        if (orderId == null || oldItemId == null || newItemId == null) {
            return;
        }
        String oldS = String.valueOf(oldItemId);
        String newS = String.valueOf(newItemId);
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNotNull(BarPaymentDO::getMarkItems));
        for (BarPaymentDO p : pays) {
            List<String> parts = new ArrayList<>(Arrays.asList(p.getMarkItems().split(",")));
            if (parts.contains(oldS)) {
                parts.replaceAll(s -> s.equals(oldS) ? newS : s);
                BarPaymentDO upd = new BarPaymentDO();
                upd.setId(p.getId());
                upd.setMarkItems(String.join(",", parts));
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
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, peekItem.getOrderId()).last("FOR UPDATE"));
            if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(ORDER_NOT_OPEN);
            }
            requireNoPendingPay(order.getId());
            BarOrderItemDO curNew = itemMapper.selectById(newItemId);
            if (curNew == null || !Boolean.TRUE.equals(curNew.getSwapDiffPending()) || curNew.getSwapRequestId() == null
                    || nz(curNew.getVoidQuantity()) > 0 || nz(curNew.getGiftQuantity()) > 0) {
                throw exception(SWAP_CANCEL_INVALID);
            }
            // P0-2d：若该待补差新品已收到部分现金/会员卡补差款，严禁直接取消（须先退回已收补差）
            String newIdStr = String.valueOf(curNew.getId());
            boolean hasDiffPay = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                            .eq(BarPaymentDO::getOrderId, order.getId())
                            .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                            .isNotNull(BarPaymentDO::getMarkItems)).stream()
                    .anyMatch(p -> Arrays.asList(p.getMarkItems().split(",")).contains(newIdStr)
                            && (nz(p.getAmount()) - nz(p.getRefundedAmount())) > 0);
            if (hasDiffPay) {
                throw exception(SWAP_CANCEL_HAS_PAY);
            }

            BarVoidRequestDO req = voidRequestMapper.selectById(curNew.getSwapRequestId());
            if (req == null || req.getItemId() == null) {
                throw exception(SWAP_CANCEL_INVALID);
            }
            BarOrderItemDO oldItem = itemMapper.selectById(req.getItemId());
            if (oldItem == null) {
                throw exception(ADJUST_ITEM_NOT_EXISTS);
            }
            int newAmt = nz(curNew.getAmount());
            int restoreQty = Math.min(nz(oldItem.getVoidQuantity()), Math.max(1, nz(req.getQuantity())));
            int restoreAmt = Math.multiplyExact(nz(oldItem.getUnitPrice()), restoreQty);

            // 1) 作废待补差新品及新批次
            BarOrderItemDO newUpd = new BarOrderItemDO();
            newUpd.setId(curNew.getId());
            newUpd.setVoidQuantity(curNew.getQuantity());
            newUpd.setAmount(0);
            newUpd.setHeld(false);
            newUpd.setSwapDiffPending(false);
            itemMapper.updateById(newUpd);
            if (curNew.getBatchId() != null) {
                BarOrderBatchDO nb = new BarOrderBatchDO();
                nb.setId(curNew.getBatchId());
                nb.setItemCount(0);
                nb.setAmount(0);
                batchMapper.updateById(nb);
            }

            // 2) 恢复原已付款商品及原批次
            BarOrderItemDO oldUpd = new BarOrderItemDO();
            oldUpd.setId(oldItem.getId());
            oldUpd.setVoidQuantity(Math.max(0, nz(oldItem.getVoidQuantity()) - restoreQty));
            oldUpd.setAmount(nz(oldItem.getAmount()) + restoreAmt);
            oldUpd.setPaidMark(true);
            itemMapper.updateById(oldUpd);
            if (oldItem.getBatchId() != null) {
                BarOrderBatchDO ob = batchMapper.selectById(oldItem.getBatchId());
                if (ob != null) {
                    BarOrderBatchDO obUpd = new BarOrderBatchDO();
                    obUpd.setId(ob.getId());
                    obUpd.setItemCount(nz(ob.getItemCount()) + restoreQty);
                    obUpd.setAmount(nz(ob.getAmount()) + restoreAmt);
                    batchMapper.updateById(obUpd);
                }
            }

            // 3) 逻辑删除换品退原品调账流水，避免看板/风控残留幽灵退品损失
            adjustMapper.delete(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                    .eq(BarOrderAdjustDO::getRequestId, "swap-void-" + req.getId()));

            // 4) 恢复订单总额
            int nextTotal = Math.max(0, nz(order.getTotalAmount()) - newAmt + restoreAmt);
            BarOrderDO oUpd = new BarOrderDO();
            oUpd.setId(order.getId());
            oUpd.setTotalAmount(nextTotal);
            orderMapper.updateById(oUpd);
            order.setTotalAmount(nextTotal);
            totalNotifier.changed(order);
            BarPayService.Quote restoredQuote = payService.quote(order);
            boolean reClose = BarSettleService.inReopen(order) && restoredQuote.getRemaining() == 0 && restoredQuote.getNormalDue() >= 0;
            payService.afterTotalChanged(order, false, true);
            if (reClose) {
                payService.settle(order.getId(), false);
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

    /** 直接退品时自动关闭该商品下残留的待审批记录，防止旧「审」卡死结账 */
    public void closePendingByItem(Long itemId, Long operatorId, String note) {
        if (itemId == null) {
            return;
        }
        voidRequestMapper.update(null, new LambdaUpdateWrapper<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getItemId, itemId)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                .set(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_REJECTED)
                .set(BarVoidRequestDO::getReviewerId, operatorId)
                .set(BarVoidRequestDO::getReviewedAt, LocalDateTime.now())
                .set(BarVoidRequestDO::getReviewNote, note));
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

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

}
