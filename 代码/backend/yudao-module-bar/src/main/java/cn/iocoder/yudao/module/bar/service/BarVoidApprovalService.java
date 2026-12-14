package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarVoidRequestMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 0.7.2 / 0.7.4 #4/#5 退品权限分流与审批流（含 Opus 5.5 红队加固）：
 * - 有退品权限（店主或 canVoid）：直接退品，自动关闭同项残留待审单，前端保留原位并标「退」；
 * - 无退品权限：先校验无待支付收款码（防先出码后挂审绕过），保存 part(charged/gift) 写入 bar_void_request(status=0)，挂审期间严拦结账；
 * - 审核通过：单事务锁单 + 原子抢占 status=0→1 + 复核剩余份数 + 带固定 requestId 与原 part 退品（杜绝并发双退与退错正价/赠送）。
 */
@Service
public class BarVoidApprovalService {

    public record SubmitResult(String mode, Long requestId) {}

    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarPermService permService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarGuestService guestService;
    @Resource
    private TransactionTemplate transactionTemplate;

    public SubmitResult submit(Long itemId, Integer quantity, String reason, String part, String requestId) {
        String rsn = reason == null ? "" : reason.trim();
        if (rsn.isEmpty()) {
            throw exception(VOID_REQ_REASON_EMPTY);
        }
        if (rsn.length() > 50) {
            rsn = rsn.substring(0, 50);
        }
        String normPart = BarAdjustService.PART_GIFT.equalsIgnoreCase(part)
                ? BarAdjustService.PART_GIFT : BarAdjustService.PART_CHARGED;
        BarOrderItemDO item = itemId == null ? null : itemMapper.selectById(itemId);
        if (item == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        int left = (item.getQuantity() == null ? 0 : item.getQuantity()) - (item.getVoidQuantity() == null ? 0 : item.getVoidQuantity());
        int qty = quantity == null || quantity <= 0 ? Math.max(1, left) : quantity;

        BarPermService.Perms perms = permService.current();
        if (perms.isOwner() || perms.isCanVoid()) {
            if (Boolean.TRUE.equals(item.getPaidMark())) {
                guestService.refundPaidItem(itemId, rsn);
            } else {
                adjustService.voidItem(itemId, qty, rsn, requestId, normPart, false);
            }
            // P1-7：有权人直接退品后，自动结掉该商品残留的待审单，避免旧挂审卡住结账
            closePendingByItem(itemId, SecurityFrameworkUtils.getLoginUserId(), "有权人员已直接退品");
            return new SubmitResult("voided", null);
        }

        // 无退品权限：生成待审批记录（审）
        String finalReason = rsn;
        Long reqId = transactionTemplate.execute(tx -> {
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, item.getOrderId()).last("FOR UPDATE"));
            if (order == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(ORDER_NOT_OPEN);
            }
            // P0-3c：存在待支付收款码时禁止挂审，防止客人扫码到账直接绕过挂审结清
            long pendingPay = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING));
            if (pendingPay > 0) {
                throw exception(PAY_HAS_PENDING);
            }
            BarOrderItemDO fresh = itemMapper.selectById(itemId);
            int avail = (fresh.getQuantity() == null ? 0 : fresh.getQuantity()) - (fresh.getVoidQuantity() == null ? 0 : fresh.getVoidQuantity());
            int giftAvail = Math.min(fresh.getGiftQuantity() == null ? 0 : fresh.getGiftQuantity(), avail);
            int chargedAvail = Math.max(0, avail - giftAvail);
            int maxPartAvail = BarAdjustService.PART_GIFT.equals(normPart) ? giftAvail : avail;
            // P1-8：已付款商品只能整行申请退品退款
            int finalQty = Boolean.TRUE.equals(fresh.getPaidMark()) ? avail : qty;
            if (avail <= 0 || finalQty <= 0 || finalQty > maxPartAvail || (BarAdjustService.PART_CHARGED.equals(normPart) && chargedAvail <= 0 && giftAvail <= 0)) {
                throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, maxPartAvail));
            }
            long pending = voidRequestMapper.selectCount(new LambdaQueryWrapperX<BarVoidRequestDO>()
                    .eq(BarVoidRequestDO::getItemId, itemId)
                    .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING));
            if (pending > 0) {
                throw exception(VOID_REQ_ALREADY_PENDING);
            }
            BarVoidRequestDO req = new BarVoidRequestDO();
            req.setOrderId(order.getId());
            req.setItemId(itemId);
            req.setQuantity(finalQty);
            req.setPart(normPart);
            req.setReason(finalReason);
            req.setStatus(BarVoidRequestDO.STATUS_PENDING);
            req.setApplicantId(SecurityFrameworkUtils.getLoginUserId());
            req.setAppliedAt(LocalDateTime.now());
            voidRequestMapper.insert(req);
            return req.getId();
        });
        return new SubmitResult("pending", reqId);
    }

    public void review(Long requestId, boolean approve, String note) {
        BarPermService.Perms perms = permService.current();
        if (!perms.isOwner() && !perms.isCanVoid()) {
            permService.requireVoid();
        }
        String rNote = note == null || note.isBlank() ? null : note.trim();
        if (rNote != null && rNote.length() > 100) {
            rNote = rNote.substring(0, 100);
        }
        String finalNote = rNote;
        Long reviewer = SecurityFrameworkUtils.getLoginUserId();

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

        // P0-2：全程单事务（先锁订单 -> 原子抢占审批单 status=0->1 -> 复核余量 -> 带固定 requestId 与原 part 退品）
        BarVoidRequestDO peek = requestId == null ? null : voidRequestMapper.selectById(requestId);
        if (peek == null || !Integer.valueOf(BarVoidRequestDO.STATUS_PENDING).equals(peek.getStatus())) {
            throw exception(VOID_REQ_NOT_EXISTS);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, peek.getOrderId()).last("FOR UPDATE"));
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
            BarOrderItemDO item = itemMapper.selectById(peek.getItemId());
            if (item == null) {
                throw exception(ADJUST_ITEM_NOT_EXISTS);
            }
            int avail = (item.getQuantity() == null ? 0 : item.getQuantity()) - (item.getVoidQuantity() == null ? 0 : item.getVoidQuantity());
            if (avail <= 0 || peek.getQuantity() == null || peek.getQuantity() > avail) {
                throw exception(ADJUST_QUANTITY_INVALID, Math.max(0, avail));
            }
            if (Boolean.TRUE.equals(item.getPaidMark())) {
                guestService.refundPaidItem(item.getId(), peek.getReason());
            } else {
                String fixedRid = "void-req-" + peek.getId();
                String part = peek.getPart() == null ? BarAdjustService.PART_CHARGED : peek.getPart();
                adjustService.voidItem(item.getId(), peek.getQuantity(), peek.getReason(), fixedRid, part, false);
            }
        });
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

    /** 整单存在待审退品时拦住结账/呼叫收现/并台 */
    public void requireNoPending(Long orderId) {
        if (orderId != null && !pendingOfOrder(orderId).isEmpty()) {
            throw exception(VOID_APPROVAL_BLOCKS_PAY);
        }
    }

    /** P0-1：按品付款（含客人扫码自付、跨桌赠酒）仅拦本次要付的商品里包含待审行的情况，不误杀客人付自己新点的酒 */
    public void requireItemsNotPending(Long orderId, Collection<Long> itemIds) {
        if (orderId == null || itemIds == null || itemIds.isEmpty()) {
            return;
        }
        long cnt = voidRequestMapper.selectCount(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getOrderId, orderId)
                .in(BarVoidRequestDO::getItemId, itemIds)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING));
        if (cnt > 0) {
            throw exception(VOID_APPROVAL_BLOCKS_PAY);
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

}
