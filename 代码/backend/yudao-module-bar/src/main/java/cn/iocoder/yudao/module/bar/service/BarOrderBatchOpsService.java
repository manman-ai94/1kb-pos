package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * v1.7.0 Slice 3 批次级结账闭环服务（独立拆分防 BarOrderService 超 64KB 字节码上限）：
 * - #1.2 appendItemsToBatch：向当前未结批次直接追加商品明细（同 batchId、同 orderNo5，后结仅打新增出品单）；
 * - #1.3 cancelUnpaidBatch：结账页未付明细「取消订单」统一分流（未出票直消 / 已出票有权直退整批 / 无权提整批退品审批）。
 */
@Service
public class BarOrderBatchOpsService {

    /** v1.7.0 #1.3：结账页未付明细「取消订单」执行结果（canceled=未出票直消 / voided=有权直退整批 / pending=提交整批退品审批） */
    public record CancelBatchResult(String mode, int count, List<Long> requestIds) {}

    @Resource
    private BarOrderService orderService;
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
    private BarCreditTabMapper creditMapper;
    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    @Lazy
    private BarAdjustService adjustService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private BarTableRuleService tableRuleService;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private BarVoucherFit voucherFit;
    @Resource
    @Lazy
    private BarCashCallService cashCallService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    @Lazy
    private BarPrinterService printerService;
    @Resource
    @Lazy
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private TransactionTemplate transactionTemplate;

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /**
     * v1.7.0 #1.2：结账页「继续点单」向当前未结批次（同 batchId / 同 orderNo5）直接追加 BarOrderItemDO：
     * - 沿用目标批次先付/后结属性（prepayPending=true 仍挂起不打票，后结仅对本次新增明细出出品单，绝不重打旧商品）；
     * - 通过 bar_order_item.append_request_id 在订单行锁内 100% 防重试双插；
     * - 拦截已取消 / 已结清 / 补单 / 已全额付款或已挂账批次与存在在途扫码单的订单。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long appendItemsToBatch(Long batchId, List<BarOrderService.PlaceItem> items, String remark, String requestId) {
        // L3 Carbon P1-4：收银台继续点单须具备桌台点单权限
        permService.requireTableExt(BarPermService.ExtPerms::getTableOrder, "桌台点单");
        if (batchId == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        if (CollUtil.isEmpty(items)) {
            throw exception(ORDER_ITEMS_EMPTY);
        }
        for (BarOrderService.PlaceItem item : items) {
            if (item == null || (item.getProductId() == null && item.getGrouponId() == null)) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            if (item.getProductId() != null && item.getGrouponId() != null) {
                throw exception(GROUPON_PICK_INVALID, "酒和团购套餐要分开点");
            }
        }
        BarOrderBatchDO seen = batchMapper.selectById(batchId);
        if (seen == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        // 锁序铁律：永远先锁 bar_order FOR UPDATE
        BarOrderDO order = orderService.lockOrder(seen.getOrderId());
        String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (rid != null && rid.length() > 64) {
            rid = rid.substring(0, 64);
        }
        if (rid != null) {
            List<BarOrderItemDO> prev = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getAppendRequestId, rid));
            if (!prev.isEmpty()) {
                // L3 Helium P2-1：幂等重放同步核验 orderId / batchId 与商品内容签名，复用 rid 传不同商品/数量一律报 REQUEST_ID_REUSED
                boolean sameMeta = prev.stream().allMatch(x -> batchId.equals(x.getBatchId()) && order.getId().equals(x.getOrderId()));
                if (sameMeta && sameAppendPayload(prev, items)) {
                    return batchId;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        BarOrderBatchDO batch = batchMapper.selectById(batchId);
        if (batch == null || !order.getId().equals(batch.getOrderId())) {
            throw exception(BATCH_NOT_EXISTS);
        }
        if (Boolean.TRUE.equals(batch.getPrepayCanceled()) || Boolean.TRUE.equals(batch.getSettledMark())
                || Boolean.TRUE.equals(batch.getBackfill())) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该订单已结清或已取消，无法继续追加商品");
        }
        payService.requireNoPending(order.getId());
        List<BarOrderItemDO> existingItems = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
        Set<Long> existingItemIds = existingItems.stream().map(BarOrderItemDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        // L3 Helium P2-1：同步拦截同批次挂账、跨批次 mark_items 挂账与整单挂账
        if (payService.hasActiveCreditCoveringItems(order.getId(), batchId, existingItemIds)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该订单已挂账，无法继续追加商品");
        }
        boolean hasExistingUnpaid = false;
        for (BarOrderItemDO ex : existingItems) {
            int k = BarOrderItemDO.kindOf(ex.getKind());
            if (k == BarOrderItemDO.KIND_IN_SET) continue;
            if (Boolean.TRUE.equals(ex.getOpenGift())) continue;
            int avail = Math.max(0, nz(ex.getQuantity()) - nz(ex.getVoidQuantity()));
            if (avail <= 0) continue;
            if (k == BarOrderItemDO.KIND_SET) {
                if (couponQuery.recordedOf(order.getId(), ex.getId()) < avail) {
                    hasExistingUnpaid = true;
                }
            } else {
                int charged = Math.max(0, avail - nz(ex.getGiftQuantity()));
                if (charged > 0 && !Boolean.TRUE.equals(ex.getPaidMark())) {
                    hasExistingUnpaid = true;
                }
            }
        }
        // L3 Carbon P1-4：仅允许向仍含未付计费项的批次追加，杜绝污染开台例送/纯赠品/全退空批次
        if (!hasExistingUnpaid) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该订单已付清或无可追加的未付商品，请直接新点一轮");
        }

        Long target = order.getId();
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        Long owner = order.getStaffId();
        boolean isPrepay = Boolean.TRUE.equals(batch.getPrepayPending());
        boolean batchSelfOrder = Boolean.TRUE.equals(batch.getSelfOrder());

        List<BarOrderService.Entry> entries = new ArrayList<>();
        Map<Long, BarProductDO> products = new HashMap<>();
        int amount = 0;
        int setAmount = 0;
        int count = 0;
        Map<Long, Integer> batchQtyByProduct = new HashMap<>();
        for (BarOrderService.PlaceItem item : items) {
            if (item == null || item.getQuantity() == null || item.getQuantity() < 1 || item.getQuantity() > BarOrderService.MAX_ITEM_QUANTITY) {
                throw exception(ADJUST_QUANTITY_INVALID, BarOrderService.MAX_ITEM_QUANTITY);
            }
            if (item.getProductId() != null && item.getGrouponId() == null) {
                batchQtyByProduct.merge(item.getProductId(), item.getQuantity(), BarOrderService::safeAddQty);
            }
        }
        if (!batchQtyByProduct.isEmpty()) {
            tableRuleService.validateOrderItemsInTx(order, batchQtyByProduct, products);
        }
        for (BarOrderService.PlaceItem item : items) {
            // L3 Carbon P1-4：管理端收银台继续点单 selfOrder 必须固定为 false（即使追加到扫码批次，也允许点非扫码商品并完整保留促销员提成）
            BarOrderService.Entry entry = item.getGrouponId() != null
                    ? orderService.setEntry(item, target, owner, products)
                    : orderService.productOrComboEntry(item, target, owner, false, false, false, batchQtyByProduct);
            if ((Boolean.TRUE.equals(item.getHold()) || isPrepay) && !entry.isSet()) {
                entry.row().setHeld(true);
                for (BarOrderItemDO cup : entry.cups()) {
                    cup.setHeld(true);
                }
            }
            entries.add(entry);
            amount = BarOrderService.safeAddAmount(amount, entry.row().getAmount());
            if (entry.isSet()) {
                setAmount = BarOrderService.safeAddAmount(setAmount, entry.row().getAmount());
            }
            if (entry.hasCups()) {
                for (BarOrderItemDO cup : entry.cups()) {
                    count = BarOrderService.safeAddQty(count, cup.getQuantity());
                }
            } else {
                count = BarOrderService.safeAddQty(count, item.getQuantity());
            }
        }
        int nextOrderTotal = BarOrderService.safeAddAmount(nz(order.getTotalAmount()), amount);
        int nextGrouponTotal = setAmount > 0 ? BarOrderService.safeAddAmount(nz(order.getGrouponAmount()), setAmount) : nz(order.getGrouponAmount());
        int nextBatchAmount = BarOrderService.safeAddAmount(nz(batch.getAmount()), amount);
        int nextBatchCount = BarOrderService.safeAddQty(nz(batch.getItemCount()), count);

        cashCallService.closeZeroDueCalls(order, userId);
        shiftLock.hold("点单");

        List<BarOrderItemDO> pending = new ArrayList<>();
        List<BarOrderItemDO> insertedForSoldout = new ArrayList<>();
        List<BarOrderItemDO> insertedAllForPrint = new ArrayList<>();
        for (BarOrderService.Entry entry : entries) {
            entry.row().setBatchId(batch.getId());
            entry.row().setAppendRequestId(rid);
            if (!entry.hasCups()) {
                pending.add(entry.row());
                insertedForSoldout.add(entry.row());
                insertedAllForPrint.add(entry.row());
                continue;
            }
            orderService.insertRows(pending);
            itemMapper.insert(entry.row());
            insertedAllForPrint.add(entry.row());
            if (!entry.isSet()) {
                insertedForSoldout.add(entry.row());
            }
            for (BarOrderItemDO cup : entry.cups()) {
                cup.setBatchId(batch.getId());
                cup.setParentId(entry.row().getId());
                cup.setAppendRequestId(rid);
            }
            List<BarOrderItemDO> cupCopy = new ArrayList<>(entry.cups());
            orderService.insertRows(new ArrayList<>(cupCopy));
            insertedForSoldout.addAll(cupCopy);
            insertedAllForPrint.addAll(cupCopy);
        }
        orderService.insertRows(pending);

        if (!insertedForSoldout.isEmpty()) {
            soldoutService.deductForItemsInTx(target, insertedForSoldout);
        }
        LambdaUpdateWrapper<BarOrderBatchDO> bUpd = new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getId, batch.getId())
                .set(BarOrderBatchDO::getItemCount, nextBatchCount)
                .set(BarOrderBatchDO::getAmount, nextBatchAmount);
        if (remark != null && !remark.isBlank()) {
            String trimmedR = remark.trim();
            String mergedR = (batch.getRemark() == null || batch.getRemark().isBlank())
                    ? trimmedR : (batch.getRemark() + "；" + trimmedR);
            if (mergedR.length() > 100) {
                mergedR = mergedR.substring(0, 100);
            }
            bUpd.set(BarOrderBatchDO::getRemark, mergedR);
        }
        batchMapper.update(null, bUpd);

        BarOrderDO update = new BarOrderDO();
        update.setId(target);
        update.setTotalAmount(nextOrderTotal);
        if (setAmount > 0) {
            update.setGrouponAmount(nextGrouponTotal);
        }
        orderMapper.updateById(update);
        order.setTotalAmount(nextOrderTotal);
        if (setAmount > 0) {
            order.setGrouponAmount(nextGrouponTotal);
        }
        totalNotifier.changed(order);
        payService.syncAutoWipeInTx(order);
        if (BarOrderService.paidNet(order) > 0) {
            voucherFit.fit(order);
        }
        if (isPrepay && !batchSelfOrder) {
            payService.releasePrepayBatches(order);
        }
        // v1.7.0 #1.2：后结模式仅对本次新增明细出出品单（以新增首行 itemId 为独立幂等键，绝不重打旧商品）
        if (!isPrepay && !insertedAllForPrint.isEmpty()) {
            Long firstNewId = insertedAllForPrint.get(0).getId();
            String subNote = batch.getBatchNo() != null ? ("第 " + batch.getBatchNo() + " 轮继续点单") : "继续点单";
            printerService.dispatchItemsFiredAfterCommit(order, insertedAllForPrint, batch.getId(),
                    "append:batch:" + batch.getId() + ":" + firstNewId, subNote);
        }
        return batch.getId();
    }

    /** L3 Helium P2-1：校验 append_request_id 幂等重放商品明细内容一致（对比顶层行的 productId/grouponId + skuId + quantity 多重集） */
    private static boolean sameAppendPayload(List<BarOrderItemDO> prevRows, List<BarOrderService.PlaceItem> reqItems) {
        Map<String, Integer> prevMap = new HashMap<>();
        for (BarOrderItemDO row : prevRows) {
            if (row == null || row.getParentId() != null || BarOrderItemDO.kindOf(row.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            String key = BarOrderItemDO.kindOf(row.getKind()) == BarOrderItemDO.KIND_SET
                    ? ("g:" + (row.getGrouponId() == null ? 0L : row.getGrouponId()))
                    : ("p:" + (row.getProductId() == null ? 0L : row.getProductId()) + ":" + (row.getSkuId() == null ? 0L : row.getSkuId()));
            prevMap.merge(key, Math.max(0, nz(row.getQuantity())), Integer::sum);
        }
        Map<String, Integer> reqMap = new HashMap<>();
        for (BarOrderService.PlaceItem pi : reqItems) {
            if (pi == null) {
                continue;
            }
            String key = pi.getGrouponId() != null
                    ? ("g:" + pi.getGrouponId())
                    : ("p:" + (pi.getProductId() == null ? 0L : pi.getProductId()) + ":" + (pi.getSkuId() == null ? 0L : pi.getSkuId()));
            reqMap.merge(key, pi.getQuantity() == null ? 0 : pi.getQuantity(), Integer::sum);
        }
        // 当请求未显式传 skuId 而落单自动选了默认 SKU 时，退化按 productId/grouponId 汇总比对防合法重试误拒
        if (prevMap.equals(reqMap)) {
            return true;
        }
        boolean reqHasExplicitSku = reqItems.stream().anyMatch(pi -> pi != null && pi.getSkuId() != null);
        if (reqHasExplicitSku) {
            return false;
        }
        Map<String, Integer> prevNoSku = new HashMap<>();
        for (BarOrderItemDO row : prevRows) {
            if (row == null || row.getParentId() != null || BarOrderItemDO.kindOf(row.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            String key = BarOrderItemDO.kindOf(row.getKind()) == BarOrderItemDO.KIND_SET
                    ? ("g:" + (row.getGrouponId() == null ? 0L : row.getGrouponId()))
                    : ("p:" + (row.getProductId() == null ? 0L : row.getProductId()));
            prevNoSku.merge(key, Math.max(0, nz(row.getQuantity())), Integer::sum);
        }
        Map<String, Integer> reqNoSku = new HashMap<>();
        for (BarOrderService.PlaceItem pi : reqItems) {
            if (pi == null) continue;
            String key = pi.getGrouponId() != null ? ("g:" + pi.getGrouponId()) : ("p:" + (pi.getProductId() == null ? 0L : pi.getProductId()));
            reqNoSku.merge(key, pi.getQuantity() == null ? 0 : pi.getQuantity(), Integer::sum);
        }
        return prevNoSku.equals(reqNoSku);
    }

    /**
     * v1.7.0 #1.3：结账页未付明细「取消订单」统一分流入口：
     * - 未出票先付批次（prepayPending）：直接复用 cancelPrepayBatch 整单取消（不记退品损耗，支持 cancel_request_id 幂等）；
     * - 已出票后结批次（!prepayPending）：校验批次内无已付项/无已验券/无已挂账/无待审/不会造成整单超收，且全部未存酒；
     *   有 canVoid 权限（或店主）直接整批退品，无 canVoid 权限自动提交整批退品审批。
     */
    public CancelBatchResult cancelUnpaidBatch(Long batchId, String reason, String requestId) {
        if (batchId == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        BarOrderBatchDO seen = batchMapper.selectById(batchId);
        if (seen == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        String cleanReason = (reason == null || reason.isBlank()) ? "结账页取消订单" : reason.trim();
        if (cleanReason.length() > 50) {
            cleanReason = cleanReason.substring(0, 50);
        }
        String normRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (normRid != null && normRid.length() > 28) {
            normRid = normRid.substring(0, 28);
        }
        final String finalReason = cleanReason;
        final String baseRid = normRid;
        return transactionTemplate.execute(tx -> {
            BarOrderDO order = orderService.lockOrder(seen.getOrderId());
            BarOrderBatchDO batch = batchMapper.selectById(batchId);
            if (batch == null || !order.getId().equals(batch.getOrderId())) {
                throw exception(BATCH_NOT_EXISTS);
            }
            if (baseRid != null) {
                // L3 Carbon P2-1：先付未结批次取消幂等重放
                BarOrderBatchDO prevCanceled = batchMapper.selectOne(BarOrderBatchDO::getCancelRequestId, baseRid);
                if (prevCanceled != null) {
                    if (batchId.equals(prevCanceled.getId()) && order.getId().equals(prevCanceled.getOrderId())) {
                        return new CancelBatchResult("canceled", 0, List.of());
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
                String firstRid = baseRid + ":0";
                BarVoidRequestDO prevReq = voidRequestMapper.selectOne(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getRequestId, firstRid));
                if (prevReq != null) {
                    if (!order.getId().equals(prevReq.getOrderId())) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    List<BarVoidRequestDO> group = voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                            .eq(BarVoidRequestDO::getOrderId, order.getId())
                            .likeRight(BarVoidRequestDO::getRequestId, baseRid + ":")
                            .orderByAsc(BarVoidRequestDO::getId));
                    return new CancelBatchResult("pending", group.size(),
                            group.stream().map(BarVoidRequestDO::getId).toList());
                }
                BarOrderAdjustDO prevAdj = adjustMapper.selectOne(BarOrderAdjustDO::getRequestId, firstRid);
                if (prevAdj != null) {
                    if (!order.getId().equals(prevAdj.getOrderId()) || !batchId.equals(prevAdj.getBatchId())) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    // L3 Helium P2-2：统计该次整批退品实际写入的顶层条数，绝不硬编码返回 1
                    long voidedCnt = adjustMapper.selectCount(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                            .eq(BarOrderAdjustDO::getOrderId, order.getId())
                            .eq(BarOrderAdjustDO::getBatchId, batchId)
                            .likeRight(BarOrderAdjustDO::getRequestId, baseRid + ":"));
                    return new CancelBatchResult("voided", (int) Math.max(1L, voidedCnt), List.of());
                }
            }
            if (Boolean.TRUE.equals(batch.getPrepayPending())) {
                orderService.cancelPrepayBatch(batchId);
                if (baseRid != null) {
                    batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                            .eq(BarOrderBatchDO::getId, batchId)
                            .set(BarOrderBatchDO::getCancelRequestId, baseRid));
                }
                return new CancelBatchResult("canceled", 0, List.of());
            }
            if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (Boolean.TRUE.equals(batch.getPrepayCanceled()) || Boolean.TRUE.equals(batch.getSettledMark())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("该订单已结清或已取消");
            }
            payService.requireNoPending(order.getId());
            List<BarOrderItemDO> batchItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, batchId)
                    .orderByAsc(BarOrderItemDO::getId));
            Set<Long> batchItemIds = batchItems.stream().map(BarOrderItemDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
            List<BarCreditTabDO> activeCredits = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                    .eq(BarCreditTabDO::getOrderId, order.getId())
                    .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID));
            for (BarCreditTabDO ct : activeCredits) {
                if (batchId.equals(ct.getBatchId())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException("该订单已挂账，请先撤销挂账后再取消");
                }
                if (ct.getMarkItems() != null && !ct.getMarkItems().isBlank()) {
                    for (String tok : ct.getMarkItems().split(",")) {
                        try {
                            if (batchItemIds.contains(Long.valueOf(tok.trim()))) {
                                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                                        .invalidParamException("该订单已挂账，请先撤销挂账后再取消");
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
            for (BarVoidRequestDO req : voidApprovalService.pendingOfOrder(order.getId())) {
                for (Long pid : BarVoidApprovalService.coveredItemIds(req)) {
                    if (batchItemIds.contains(pid)) {
                        throw exception(VOID_APPROVAL_BLOCKS_PAY);
                    }
                }
            }
            List<BarOrderItemDO> liveItems = new ArrayList<>();
            int removeNormal = 0;
            int removeSet = 0;
            int removeNonMinSpend = 0;
            for (BarOrderItemDO it : batchItems) {
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                if (Boolean.TRUE.equals(it.getPaidMark())) {
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
                if (Boolean.TRUE.equals(it.getSwapDiffPending())) {
                    throw exception(SWAP_DIFF_PENDING_LOCKED);
                }
                int avail = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                if (avail <= 0) {
                    continue;
                }
                if (kind == BarOrderItemDO.KIND_SET) {
                    if (couponQuery.recordedOf(order.getId(), it.getId()) > 0) {
                        throw exception(PREPAY_CANCEL_HAS_PAY);
                    }
                    removeSet = Math.addExact(removeSet, nz(it.getAmount()));
                } else {
                    removeNormal = Math.addExact(removeNormal, nz(it.getAmount()));
                    if (Boolean.FALSE.equals(it.getCountMinSpend()) && (it.getCrossFrom() == null || it.getCrossFrom().isBlank())) {
                        removeNonMinSpend = Math.addExact(removeNonMinSpend, nz(it.getAmount()));
                    }
                }
                liveItems.add(it);
            }
            if (liveItems.isEmpty()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("该订单已无可取消的商品");
            }
            List<BarPaymentDO> receivedPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            for (BarPaymentDO p : receivedPays) {
                if (nz(p.getAmount()) - nz(p.getRefundedAmount()) <= 0) {
                    continue;
                }
                if (p.getGrouponItemId() != null && batchItemIds.contains(p.getGrouponItemId())) {
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
                if (p.getMarkItems() != null && !p.getMarkItems().isBlank()) {
                    for (String tok : p.getMarkItems().split(",")) {
                        try {
                            if (batchItemIds.contains(Long.valueOf(tok.trim()))) {
                                throw exception(PREPAY_CANCEL_HAS_PAY);
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
            int removeTotal = Math.addExact(removeNormal, removeSet);
            int afterTotal = Math.max(0, nz(order.getTotalAmount()) - removeTotal);
            int afterSet = Math.max(0, nz(order.getGrouponAmount()) - removeSet);
            // L3 Helium P1-6 / Carbon P2-1：同步校验已实收或已挂账余额不被打穿成负应收
            if (BarOrderService.paidNet(order) > 0 || nz(order.getCreditAmount()) > 0) {
                BarOrderDO sim = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(order, BarOrderDO.class);
                sim.setTotalAmount(afterTotal);
                sim.setGrouponAmount(afterSet);
                sim.setSimRemovedNonMinSpend(removeNonMinSpend);
                if (payService.quote(sim).getNormalDue() < 0) {
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
            }
            adjustService.checkVoidBatchItemsInTx(order, liveItems);

            BarPermService.Perms perms = permService.current();
            boolean directVoid = perms.isOwner() || perms.isCanVoid();
            if (directVoid) {
                adjustService.voidBatchItemsInTx(order.getId(), liveItems, finalReason, baseRid);
                // L3 Carbon P2-1：传入退品后的最新订单快照，确保 zeroNormalDue 精准清理残留现金呼叫
                BarOrderDO freshOrder = orderMapper.selectById(order.getId());
                orderService.cleanupAfterPrepayBatchClearedInTx(freshOrder != null ? freshOrder : order, batch, batchItemIds, false);
                return new CancelBatchResult("voided", liveItems.size(), List.of());
            }
            if (!shopSettingService.voidApprovalEnabled()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("门店参数已关闭退品审批，请联系有退品权限人员直接处理");
            }
            Long me = SecurityFrameworkUtils.getLoginUserId();
            LocalDateTime now = LocalDateTime.now();
            List<Long> reqIds = new ArrayList<>(liveItems.size());
            int idx = 0;
            for (BarOrderItemDO it : liveItems) {
                int avail = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                BarVoidRequestDO req = new BarVoidRequestDO();
                req.setOrderId(order.getId());
                req.setReqType(BarVoidRequestDO.TYPE_VOID);
                req.setItemId(it.getId());
                req.setQuantity(avail);
                req.setPart(BarAdjustService.PART_CHARGED);
                req.setReason(finalReason);
                req.setRequestId(baseRid == null ? null : baseRid + ":" + (idx++));
                req.setRefundedAmount(0);
                req.setApplicantId(me);
                req.setAppliedAt(now);
                req.setStatus(BarVoidRequestDO.STATUS_PENDING);
                voidRequestMapper.insert(req);
                reqIds.add(req.getId());
            }
            return new CancelBatchResult("pending", reqIds.size(), reqIds);
        });
    }

}
