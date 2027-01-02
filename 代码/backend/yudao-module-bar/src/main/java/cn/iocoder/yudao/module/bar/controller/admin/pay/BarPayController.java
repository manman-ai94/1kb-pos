package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.AdjustLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.ReopenLine;
import cn.iocoder.yudao.module.bar.framework.BarNoDeadlockRetry;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarAdjustService;
import cn.iocoder.yudao.module.bar.service.BarDiscountLogService;
import cn.iocoder.yudao.module.bar.service.BarMemberCouponService;
import cn.iocoder.yudao.module.bar.service.BarOrderService;
import cn.iocoder.yudao.module.bar.service.BarPayService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSettleService;
import cn.iocoder.yudao.module.bar.service.BarShareService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ORDER_NOT_EXISTS;

/**
 * 结账的接口。店主和店员都能用（收钱是店员每天的活）。每一笔收款都记着是谁收的。
 * 打折减免、退款要看岗位：老板在员工页里给这个岗位开了才行，打折还有"最多优惠到几折"的限度。
 * 抹零（/wipe，整改 D）谁都能点，不看折扣权限；别人给的折扣只有本人、店主、权限不低于他的人能改；用着预设优惠时改手动折扣要先确认（见 BarPayService 开头）。
 * 收团购券（结账页的"团购券"，/groupon；2026-12-01 用户定从"团购核销"改叫"团购券"：系统只记下这张券，不去美团、抖音核销）
 * 跟收现金一样不用权限，记在点确认的人名下；退团购券跟退款一样要退款权限（走 /refund）。
 * 结清后的退款先选"按杯退"（lines）还是"按比例"（prorate），按杯的只扣点这几杯的人；结账页的 settleItems 是能勾的杯。
 * 收款、团购券、退款可以带操作编号（requestId），同一个编号只做一次。没班时收款、退款、结清会自动开一班（在服务里，做成了才开）。
 * 写接口碰上数据库判死锁会自动从头再做一遍（BarRetryOnDeadlock）：这里每个写接口只调一次服务、一个事务做完，事务里只写数据库（不调支付通道、不发消息这类回滚不掉的），以后加的也要这样。
 */
@Tag(name = "酒吧 - 结账")
@RestController
@RequestMapping("/bar/pay")
@BarRetryOnDeadlock
@Validated
public class BarPayController {

    @Resource
    private cn.iocoder.yudao.module.bar.service.BarGuestService guestService;
    @Resource
    private BarPayService payService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPayMethodService payMethodService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarMemberPricingService memberPricingService;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarPermService permService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarCashCallService cashCallService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarDiscountLogService discountLogService;
    @Resource
    private BarMemberCouponService memberCouponService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarShopSettingService shopSettingService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarCreditStatusService creditStatusService;

    @GetMapping("/info")
    @Operation(summary = "一张单的账：合计、优惠、团购优惠、应收、已收、还差（套餐待收、单点还差），单上的团购套餐，每一笔收款、退款，退单赠送和反结账的记录")
    public CommonResult<PayInfoRespVO> info(@RequestParam("orderId") Long orderId) {
        BarOrderDO order = orderService.getOrder(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        BarPayService.Quote quote = payService.quote(order);
        PayInfoRespVO vo = BeanUtils.toBean(quote, PayInfoRespVO.class);
        vo.setOrderId(orderId);
        vo.setTableNo(order.getTableNo());
        vo.setStatus(order.getStatus());
        vo.setReopened(BarSettleService.inReopen(order));
        vo.setReopenCount(order.getReopenCount() == null ? 0 : order.getReopenCount());
        vo.setOnTable(order.getOpenKey() != null);
        vo.setRecent(orderService.isRecent(order));
        vo.setCanReopen(orderService.getReopenableIds(List.of(order)).contains(orderId));
        vo.setPromoId(order.getPromoId());
        vo.setPromoName(order.getPromoName());
        BarOrderDO.PromoRule pRule = order.getPromoRule();
        vo.setPromoType(pRule == null ? null : pRule.getType());
        vo.setPromoRate(pRule == null ? null : pRule.getRate());
        vo.setPromoRuleText(cn.iocoder.yudao.module.bar.service.BarPromoService.ruleTextOf(pRule));
        vo.setPromoAuto(cn.iocoder.yudao.module.bar.service.BarPromoService.isAutoApplied(order));
        vo.setAutoPromoRevoked(Boolean.TRUE.equals(order.getAutoPromoRevoked()));
        boolean hasPendingScan = payService.getPaymentList(orderId).stream()
                .anyMatch(p -> Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.STATUS_PENDING).equals(p.getStatus()));
        boolean openStatus = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus());
        int normPaidFen = Math.max(0, quote.getPaid() - quote.getGrouponPaid());
        boolean discountUnlocked = openStatus && !hasPendingScan && (BarSettleService.inReopen(order) || normPaidFen <= 0);
        List<BarOrderDO.AppliedPromo> appliedPromos = cn.iocoder.yudao.module.bar.service.BarPromoService.effectiveAppliedPromos(order);
        vo.setCanTouchPromo(discountUnlocked && (appliedPromos.isEmpty() || payService.canTouchPromo(order)));
        vo.setPromoOrderLocked(!discountUnlocked);
        vo.setPromoLockedReason(!openStatus ? "订单已结清"
                : hasPendingScan ? "有挂起待付扫码，请先确认或取消"
                : (!BarSettleService.inReopen(order) && normPaidFen > 0) ? "已收部分款项，暂不可改活动折扣"
                : (!appliedPromos.isEmpty() && !payService.canTouchPromo(order)) ? "暂无权限撤销当前活动" : null);
        // v1.1.2 #3 结账页多活动叠加明细（主槽 promoId/promoName/promoOff 继续保留兼容旧视图）
        List<AppliedPromoRespVO> apVos = new ArrayList<>();
        for (BarOrderDO.AppliedPromo ap : appliedPromos) {
            AppliedPromoRespVO av = new AppliedPromoRespVO();
            av.setPromoId(ap.getPromoId());
            av.setName(ap.getName());
            av.setOff(ap.getOff() == null ? 0 : ap.getOff());
            av.setType(ap.getRule() == null ? null : ap.getRule().getType());
            av.setRate(ap.getRule() == null ? null : ap.getRule().getRate());
            av.setRuleText(cn.iocoder.yudao.module.bar.service.BarPromoService.ruleTextOf(ap.getRule()));
            av.setAuto(Boolean.TRUE.equals(ap.getAuto()));
            av.setStackWithPromo(ap.getRule() != null && Boolean.TRUE.equals(ap.getRule().getStackWithPromo()));
            av.setStackWithMember(ap.getRule() != null && Boolean.TRUE.equals(ap.getRule().getStackWithMember()));
            av.setCanTouch(discountUnlocked && payService.canTouchPromoEntry(ap));
            av.setByName(ap.getBy() == null ? null : staffNameService.getNickname(ap.getBy()));
            apVos.add(av);
        }
        vo.setAppliedPromos(apVos);
        vo.setMemberPriceCardId(order.getMemberPriceCardId());
        vo.setMemberPriceOff(order.getMemberPriceOff() == null ? 0 : order.getMemberPriceOff());
        vo.setVoucherOff(quote.getVoucherOff());
        vo.setAutoWipeOff(quote.getAutoWipeOff());
        vo.setRedeemedVouchers(memberCouponService.listUsedVouchers(orderId));
        vo.setPotentialMemberPriceOff(order.getMemberPriceCardId() != null
                ? (order.getMemberPriceOff() == null ? 0 : order.getMemberPriceOff())
                : memberPricingService.previewPotentialMemberPriceOff(order));
        vo.setFakePay(payService.isFakePayEnabled());
        Map<Long, String> names = new HashMap<>();
        Function<Long, String> name = userId -> names.computeIfAbsent(userId, staffNameService::getNickname);
        // 三个位置各是谁给的（整改 D）：是自己时也给，页面决定写不写
        vo.setRateBy(order.getRateBy());
        vo.setReduceBy(order.getReduceBy());
        vo.setWipeBy(order.getWipeBy());
        vo.setPromoBy(order.getPromoBy());
        vo.setRateByName(order.getRateBy() == null ? null : name.apply(order.getRateBy()));
        vo.setReduceByName(order.getReduceBy() == null ? null : name.apply(order.getReduceBy()));
        vo.setWipeByName(order.getWipeBy() == null ? null : name.apply(order.getWipeBy()));
        vo.setPromoByName(order.getPromoBy() == null ? null : name.apply(order.getPromoBy()));
        // 这张单用过送酒的预设优惠（按明细查，并台带过来的也算；送了又退的也算用过）：最近那一条
        orderService.getPromoGifts(orderId).stream().findFirst().ifPresent(g -> {
            GiftPromoRespVO gp = new GiftPromoRespVO();
            gp.setPromoId(g.getPromoId());
            String promoName = BarAdjustService.promoNameOf(g);
            gp.setName(promoName == null ? "优惠" : promoName);
            gp.setProductName(g.getProductName());
            vo.setGiftPromo(gp);
        });
        // 优惠记录，晚的在前；系统自动做的写"系统"
        vo.setLogs(discountLogService.list(orderId).stream().map(l -> {
            DiscountLogRespVO lv = new DiscountLogRespVO();
            lv.setAction(l.getAction());
            lv.setText(BarDiscountLogService.text(l));
            lv.setOperatorName(l.getOperatedBy() == null ? "系统" : name.apply(l.getOperatedBy()));
            lv.setOperatedAt(l.getOperatedAt());
            return lv;
        }).toList());
        // 已结清的单：能按杯退的单点（套餐那一行和杯不列）
        vo.setSettleItems(payService.getSettleItems(order).stream().map(x -> {
            SettleItemRespVO sv = BeanUtils.toBean(x, SettleItemRespVO.class);
            boolean self = x.getOrderedBy() == null || x.getOrderedBy() == BarShareService.SELF_ORDER;
            sv.setOrderedByName(self ? "客人自助" : name.apply(x.getOrderedBy()));
            return sv;
        }).toList());
        vo.setPayments(payService.getPaymentList(orderId).stream().map(p -> {
            PaymentRespVO pv = BeanUtils.toBean(p, PaymentRespVO.class);
            pv.setReceivedByName(name.apply(p.getReceivedBy()));
            // 1.6.0 #13（L2 P1-4）：遮罩归零前固化无金额语义布尔位，确保 hideOrderAmount && canRefund 员工仍可识别有效收款并原位改渠道
            int rawAmt = p.getAmount() == null ? 0 : p.getAmount();
            int rawRef = p.getRefundedAmount() == null ? 0 : p.getRefundedAmount();
            pv.setNetPositive((rawAmt - rawRef) > 0);
            return pv;
        }).toList());
        vo.setRefunds(payService.getRefundList(orderId).stream().map(r -> {
            RefundRespVO rv = BeanUtils.toBean(r, RefundRespVO.class);
            rv.setAfterSettle(Boolean.TRUE.equals(r.getAfterSettle()));
            rv.setRefundedByName(name.apply(r.getRefundedBy()));
            return rv;
        }).toList());
        vo.setAdjusts(adjustService.getAdjustList(orderId).stream()
                .map(a -> BarOrderController.toAdjustLine(a, order, name)).toList());
        vo.setReopens(reopenLines(order, name));
        vo.setSets(BeanUtils.toBean(payService.getSetLines(orderId), SetRespVO.class));
        // 1.4.0 #20（K3）+ v1.7.0 #6：附带本单当前未回款挂账明细（含 batchId / markItems，供结账页隔离过滤与桌台单笔撤销）
        vo.setCreditTabs(payService.unpaidCreditTabsOfOrder(orderId).stream().map(t -> {
            CreditTabVO cv = new CreditTabVO();
            cv.setId(t.getId());
            cv.setOrderId(t.getOrderId());
            cv.setBatchId(t.getBatchId());
            cv.setMarkItems(t.getMarkItems());
            cv.setTableNo(t.getTableNo());
            cv.setSigner(t.getSigner());
            cv.setCreditStaffId(t.getCreditStaffId());
            cv.setCreditStaffName(t.getCreditStaffId() == null ? t.getSigner() : name.apply(t.getCreditStaffId()));
            cv.setAmount(t.getAmount());
            cv.setNote(t.getNote());
            cv.setSettled(false);
            cv.setSignedByName(t.getSignedBy() == null ? "" : name.apply(t.getSignedBy()));
            cv.setSignedAt(t.getSignedAt());
            return cv;
        }).toList());
        // 1.1.0 L3 rc3 P1-1：遮罩归零前固化待付状态布尔位，确保 hideOrderAmount 员工亮码/呼吧台不误判为 ¥0 无需支付
        vo.setHasNormalDue(quote.getNormalDue() > 0);
        vo.setHasSetDue(quote.getSetDue() > 0);
        vo.setHasOverDeposit(quote.getNormalDue() < 0);
        // 1.1.0 L3 P1-4：对齐订单遮罩口径——非店主且开启 hideOrderAmount 时对结账账单汇总与全部收/退/反结账明细金额脱敏归零
        BarPermService.Perms curP = permService.current();
        if (!curP.isOwner() && curP.getExtPerms() != null && Boolean.TRUE.equals(curP.getExtPerms().getHideOrderAmount())) {
            applyPayInfoMask(vo);
        }
        return success(vo);
    }

    private static void applyPayInfoMask(PayInfoRespVO vo) {
        vo.setAmountMasked(true);
        vo.setTotal(0);
        vo.setReduceAmount(0);
        vo.setPromoOff(0);
        if (vo.getAppliedPromos() != null) {
            vo.getAppliedPromos().forEach(a -> a.setOff(0));
        }
        vo.setMemberPriceOff(0);
        vo.setVoucherOff(0);
        vo.setAutoWipeOff(0);
        vo.setPotentialMemberPriceOff(0);
        vo.setDiscount(0);
        vo.setGrouponAmount(0);
        vo.setGrouponPaid(0);
        vo.setGrouponOff(0);
        vo.setPayable(0);
        vo.setPaid(0);
        vo.setCredit(0);
        vo.setDeposit(0);
        vo.setMinSpend(0);
        vo.setMinDiff(0);
        vo.setRefunded(0);
        vo.setRemaining(0);
        vo.setSetDue(0);
        vo.setNormalDue(0);
        if (vo.getRedeemedVouchers() != null) {
            vo.setRedeemedVouchers(vo.getRedeemedVouchers().stream()
                    .map(v -> new BarMemberCouponService.VoucherRedeemResult(v.couponId(), v.code(), v.name(), 0, 0))
                    .toList());
        }
        if (vo.getLogs() != null) {
            vo.getLogs().forEach(l -> {
                if (l.getText() != null) {
                    l.setText(l.getText().replaceAll("¥\\s*[\\d,]+(?:\\.\\d+)?", "¥--"));
                }
            });
        }
        if (vo.getSettleItems() != null) {
            vo.getSettleItems().forEach(s -> {
                s.setShare(0);
                s.setRefundable(0);
                s.setCupRefunded(0);
            });
        }
        if (vo.getPayments() != null) {
            vo.getPayments().forEach(p -> {
                p.setAmount(0);
                p.setRefundedAmount(0);
                if (p.getCouponFace() != null) p.setCouponFace(0);
                if (p.getCouponOffset() != null) p.setCouponOffset(0);
            });
        }
        if (vo.getRefunds() != null) {
            vo.getRefunds().forEach(r -> r.setAmount(0));
        }
        if (vo.getAdjusts() != null) {
            vo.getAdjusts().forEach(a -> a.setAmount(0));
        }
        if (vo.getReopens() != null) {
            vo.getReopens().forEach(r -> {
                r.setBeforeAmount(0);
                if (r.getAfterAmount() != null) r.setAfterAmount(0);
            });
        }
        if (vo.getSets() != null) {
            vo.getSets().forEach(s -> s.setUnitPrice(0));
        }
        if (vo.getCreditTabs() != null) {
            vo.getCreditTabs().forEach(c -> c.setAmount(0));
        }
    }

    /** 这张单的每一次反结账：谁、几点、改前应收；改后应收是它之后下一次结清的应收（还没结就是空） */
    private List<ReopenLine> reopenLines(BarOrderDO order, Function<Long, String> name) {
        List<BarOrderSettleDO> records = settleService.listByOrder(order.getId());
        List<ReopenLine> lines = new ArrayList<>();
        for (int i = 0; i < records.size(); i++) {
            BarOrderSettleDO r = records.get(i);
            if (!BarSettleService.isReopen(r)) {
                continue;
            }
            ReopenLine line = new ReopenLine();
            line.setOrderId(order.getId());
            line.setTableNo(r.getTableNo());
            line.setOperatorName(name.apply(r.getOperatedBy()));
            line.setOperatedAt(r.getOperatedAt());
            line.setBeforeAmount(r.getPayAmount());
            for (int j = i + 1; j < records.size(); j++) {
                if (BarSettleService.isSettle(records.get(j))) {
                    line.setAfterAmount(records.get(j).getPayAmount());
                    break;
                }
            }
            lines.add(line);
        }
        return lines;
    }

    @PostMapping("/discount")
    @Operation(summary = "改手动折扣：折扣、减免。用着预设优惠时先报\"替换「熟客 9 折」 · 应收 ¥X\"，带 confirmReplace 才换。别人给的折扣要有相应权限")
    public CommonResult<Boolean> discount(@Valid @RequestBody DiscountReqVO reqVO) {
        payService.setDiscount(reqVO.getOrderId(), reqVO.getDiscountRate(), reqVO.getReduceAmount(), reqVO.getConfirmReplace());
        return success(true);
    }

    @PostMapping("/wipe")
    @Operation(summary = "抹零或者取消抹零。谁都能点，不看折扣权限；收过钱（反结账中除外）、有扫码在等时不能点")
    public CommonResult<Boolean> wipe(@Valid @RequestBody WipeReqVO reqVO) {
        payService.setWipe(reqVO.getOrderId(), reqVO.getWipeZero());
        return success(true);
    }

    @PostMapping("/wipe-amount")
    @Operation(summary = "0.8.0 #7 自定义抹零金额（单位：分；0 表示取消抹零）")
    public CommonResult<Boolean> wipeAmount(@Valid @RequestBody WipeAmountReqVO reqVO) {
        payService.setWipeAmount(reqVO.getOrderId(), reqVO.getAmount());
        return success(true);
    }

    @PostMapping("/pay")
    @Operation(summary = "收一笔钱（1.3.0 支持传 payMethodId 指定自定义支付方式）")
    public CommonResult<Long> pay(@Valid @RequestBody PayReqVO reqVO) {
        if (needsCashPerm(reqVO.getMethod(), reqVO.getPayMethodId())) {
            permService.requireCash("收现金或线下收款");
        }
        if (Boolean.TRUE.equals(reqVO.getPayFull())) {
            return success(payService.payFullOnline(reqVO.getOrderId(), reqVO.getMethod(), reqVO.getRemark(),
                    Boolean.TRUE.equals(reqVO.getClearTable()), BarOrderController.requestId(reqVO.getRequestId())));
        }
        return success(payService.pay(reqVO.getOrderId(), reqVO.getMethod(), reqVO.getPayMethodId(), reqVO.getAmount(), reqVO.getRemark(),
                Boolean.TRUE.equals(reqVO.getClearTable()), BarOrderController.requestId(reqVO.getRequestId())));
    }

    private boolean needsCashPerm(Integer method, Long payMethodId) {
        if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_CASH).equals(method)
                || Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_CUSTOM).equals(method)) {
            return true;
        }
        if (payMethodId != null) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO pm = payMethodService.get(payMethodId);
            if (pm != null && (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_CASH).equals(pm.getLegacyMethod())
                    || Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_CUSTOM).equals(pm.getLegacyMethod()))) {
                return true;
            }
        }
        return false;
    }

    @PostMapping("/groupon")
    @Operation(summary = "团购券：记团购券（套餐、代金券、手填），一张券记一笔，返回第一张那一笔的编号。只记下这张券，不去平台核销。手填团购券要能经手现金")
    public CommonResult<Long> groupon(@Valid @RequestBody GrouponReqVO reqVO) {
        if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.GROUPON_MANUAL).equals(reqVO.getType())) {
            permService.requireCash("手填团购券");
        }
        boolean clearTable = reqVO.getClearTable() != null ? reqVO.getClearTable() : shopSettingService.autoClearAfterPay();
        return success(payService.payGroupon(reqVO.getOrderId(), reqVO.getType(), reqVO.getItemId(), reqVO.getGrouponId(),
                reqVO.getPlatform(), reqVO.getCount(), reqVO.getAmount(), reqVO.getCodes(),
                clearTable, BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/fake-confirm")
    @Operation(summary = "模拟客人已经扫码付了（只有本机开发和体验环境能用）")
    public CommonResult<Boolean> fakeConfirm(@Valid @RequestBody PaymentIdReqVO reqVO) {
        payService.fakeConfirm(reqVO.getId(), reqVO.getMethod());
        return success(true);
    }

    @PostMapping("/pending-clear")
    @Operation(summary = "等客人扫码付的那一笔：点开或关掉\"结清并清台\"（只管这一笔，到账、正好收齐时清台）")
    public CommonResult<Boolean> pendingClear(@Valid @RequestBody PendingClearReqVO reqVO) {
        payService.setPendingClear(reqVO.getId(), reqVO.getClearTable());
        return success(true);
    }

    @PostMapping("/cancel-pending")
    @BarNoDeadlockRetry
    @Operation(summary = "取消一笔等待支付的收款")
    public CommonResult<Boolean> cancelPending(@Valid @RequestBody PaymentIdReqVO reqVO) {
        payService.cancelPending(reqVO.getId());
        return success(true);
    }

    @PostMapping("/settle")
    @Operation(summary = "不差钱了，直接结清：应收是 0 的单、反结账中改到正好的单")
    public CommonResult<Boolean> settle(@Valid @RequestBody SettleReqVO reqVO) {
        payService.settle(reqVO.getOrderId(), Boolean.TRUE.equals(reqVO.getClearTable()));
        return success(true);
    }

    @PostMapping("/refund")
    @BarNoDeadlockRetry
    @Operation(summary = "退一笔已经收到的钱，现金、扫码可以只退一部分，团购券只能整张退。要岗位有退款的权限。结清后的退款先选按杯退（lines）还是按比例（prorate）")
    public CommonResult<Long> refund(@Valid @RequestBody RefundReqVO reqVO) {
        permService.requireRefund();
        List<BarShareService.Line> lines = reqVO.getLines() == null ? null
                : reqVO.getLines().stream().map(l -> new BarShareService.Line(l.getItemId(), l.getQuantity())).toList();
        return success(payService.refund(reqVO.getPaymentId(), reqVO.getAmount(), reqVO.getReason(),
                BarOrderController.requestId(reqVO.getRequestId()), lines, reqVO.getProrate(), null, reqVO.getPrincipalFirst()));
    }

    @PostMapping("/undo-groupon")
    @Operation(summary = "0.9.11 Bug#1 结账页撤销已核销团购券：需要退款权限；扫码新挂自动作废 0 损耗，抵扣已点恢复为待核销")
    public CommonResult<BarPayService.UndoGrouponResult> undoGroupon(@Valid @RequestBody UndoGrouponReqVO reqVO) {
        permService.requireRefund();
        return success(payService.undoGrouponVerify(reqVO.getPaymentId(), reqVO.getReason(),
                BarOrderController.requestId(reqVO.getRequestId())));
    }

    @Data
    public static class UndoGrouponReqVO {
        @NotNull(message = "请选要撤销的团购核销记录")
        private Long paymentId;
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @PostMapping("/refund-item")
    @BarNoDeadlockRetry
    @Operation(summary = "6.2 已经付掉的一行酒（客人扫码自付、按品分账付掉的）原路退：钱从付它的那一笔里退回去，这一行退掉。回退了多少分。要退款权限和退单权限")
    public CommonResult<Integer> refundItem(@Valid @RequestBody RefundItemVO reqVO) {
        return success(guestService.refundPaidItem(reqVO.getItemId(), reqVO.getReason()));
    }

    @PostMapping("/settle-deposit")
    @BarNoDeadlockRetry
    @Operation(summary = "6.2 带着定金的单结清：定金比消费多的，把多的那一截退回去再结清。回退了多少分")
    public CommonResult<Integer> settleDeposit(@Valid @RequestBody SettleReqVO reqVO) {
        return success(payService.settleWithDeposit(reqVO.getOrderId(), Boolean.TRUE.equals(reqVO.getClearTable())));
    }

    @PostMapping("/min-waive")
    @Operation(summary = "6.2 免低消、取消免低消。要岗位有退款的权限")
    public CommonResult<Boolean> minWaive(@Valid @RequestBody MinWaiveReqVO reqVO) {
        permService.requireRefund();
        payService.waiveMinSpend(reqVO.getOrderId(), Boolean.TRUE.equals(reqVO.getWaived()));
        return success(true);
    }

    @Data
    public static class MinWaiveReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        private Boolean waived;
    }

    @PostMapping("/pay-items")
    @Operation(summary = "6.2 → 1.3.0 按品分账：勾几样酒先付掉（支持 method 或 payMethodId），金额后端算")
    public CommonResult<Long> payItems(@Valid @RequestBody PayItemsReqVO reqVO) {
        if (needsCashPerm(reqVO.getMethod(), reqVO.getPayMethodId())) {
            permService.requireCash("收现金或线下收款");
        }
        return success(payService.payItems(reqVO.getOrderId(), reqVO.getMethod(), reqVO.getPayMethodId(), reqVO.getItemIds(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/pay-items-mixed")
    @Operation(summary = "0.8.0 #6 按单/按品现金+微信/支付宝组合付款")
    public CommonResult<PayItemsMixedRespVO> payItemsMixed(@Valid @RequestBody PayItemsMixedReqVO reqVO) {
        permService.requireCash("收现金");
        BarPayService.MixedPayItemsResult r = payService.payItemsMixed(
                reqVO.getOrderId(), reqVO.getItemIds(), reqVO.getCashAmount(), reqVO.getOtherMethod(),
                BarOrderController.requestId(reqVO.getRequestId()));
        PayItemsMixedRespVO vo = new PayItemsMixedRespVO();
        vo.setCashPaymentId(r.cashPaymentId());
        vo.setScanPaymentId(r.scanPaymentId());
        vo.setScanAmount(r.scanAmount());
        return success(vo);
    }

    @Data
    public static class PayItemsMixedReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        @NotNull(message = "请填现金金额")
        private Integer cashAmount;
        @NotNull(message = "请选余款收款方式")
        private Integer otherMethod;
        private List<Long> itemIds;
        private String requestId;
    }

    @Data
    public static class PayItemsMixedRespVO {
        private Long cashPaymentId;
        private Long scanPaymentId;
        private Integer scanAmount;
    }

    @Data
    public static class PayItemsReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        private Integer method;
        private Long payMethodId;
        private List<Long> itemIds;
        private String requestId;
    }

    // ========== 0.6.0 外场呼吧台收现金（BarCashCallService） ==========

    @PostMapping("/call-cashier")
    @Operation(summary = "0.6.0 客人要付现金，外场呼吧台来收。人人能点；一张单同时只挂一条。回这一条的编号。"
            + "0.9.3 跟 /bar/cash-call/call 一样可带 amount（分）、itemIds")
    public CommonResult<Long> callCashier(@Valid @RequestBody BarCashCallController.CallReqVO reqVO) {
        return success(cashCallService.call(reqVO.getOrderId(), reqVO.getAmount(), reqVO.getItemIds()));
    }

    @GetMapping("/cash-calls")
    @Operation(summary = "0.6.0 待收现金的清单（早呼的在前，金额是现在该收的，含低消补差）。人人能看（外场要知道自己呼的那一桌吧台该收多少）；确认入箱才要能经手现金")
    public CommonResult<List<cn.iocoder.yudao.module.bar.service.BarCashCallService.Line>> cashCalls() {
        return success(cashCallService.open());
    }

    @PostMapping("/cash-confirm")
    @Operation(summary = "0.6.0 吧台确认现金入箱：收这张单现在还差的数（现金），收齐就结清、桌子空出来。回收了多少分。要能经手现金")
    public CommonResult<Integer> cashConfirm(@Valid @RequestBody CashCallVO reqVO) {
        permService.requireCash("确认现金入箱");
        return success(cashCallService.confirm(reqVO.getId(), reqVO.getExpectedAmount(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/cash-call-cancel")
    @Operation(summary = "0.6.0 撤掉一条待收现金（呼错了、客人改扫码了）。呼的人自己或者能经手现金的人")
    public CommonResult<Boolean> cashCallCancel(@Valid @RequestBody CashCallVO reqVO) {
        cashCallService.cancel(reqVO.getId(), permService.current().isCanCash());
        return success(true);
    }

    @Data
    public static class CashCallVO {
        @NotNull(message = "请选哪一条")
        private Long id;
        /** 0.6.10 前端界面上看到的应收金额（分）；传了就核对锁单后实欠金额，防中途加酒漏收 */
        private Integer expectedAmount;
        private String requestId;
    }

    @GetMapping("/credit-eligible-staff")
    @Operation(summary = "1.4.0 #21 本店可选挂账签单员工名单（在职启用且已开挂账签单的员工 + 店主免限）")
    public CommonResult<List<EligibleCreditStaffVO>> creditEligibleStaff() {
        permService.requireCash("签单挂账");
        permService.requireTableExt(BarPermService.ExtPerms::getTableCreditSign, "签单挂账");
        return success(payService.eligibleCreditStaff().stream().map(s -> {
            EligibleCreditStaffVO vo = new EligibleCreditStaffVO();
            vo.setUserId(s.userId());
            vo.setName(s.name());
            vo.setStaffNo(s.staffNo());
            vo.setOwner(s.owner());
            vo.setUnlimited(s.unlimited());
            vo.setCreditSignCap(s.creditSignCap());
            vo.setCreditInFlight(s.creditInFlight());
            vo.setCreditLeft(s.creditLeft());
            return vo;
        }).toList());
    }

    @PostMapping({"/credit-sign", "/sign-credit"})
    @Operation(summary = "6.2 → v1.7.0 #6 挂账（支持按批次/按品或整单余款挂账，永不自动清台）：必传本店在职已开通挂账员工 creditStaffUserId")
    public CommonResult<Long> creditSign(@Valid @RequestBody CreditSignReqVO reqVO) {
        permService.requireCash("挂账");
        // v1.7.0 #6：无论门店是否开启「付款后自动清台」或入参为何值，挂账一律强制 clearTable = false
        return success(payService.signCredit(reqVO.getOrderId(), reqVO.getCreditStaffUserId(), reqVO.getSigner(),
                reqVO.getNote(), BarOrderController.requestId(reqVO.getRequestId()),
                false, reqVO.getBatchId(), reqVO.getItemIds()));
    }

    @PostMapping("/revoke-credit")
    @Operation(summary = "1.4.0 #20 撤销未回款签单：原子置 STATUS_REVOKED(3)、释放挂账人额度、冲红 S_credit 及库存、恢复 STATUS_OPEN")
    public CommonResult<Boolean> revokeCredit(@Valid @RequestBody CreditRevokeReqVO reqVO) {
        payService.revokeCredit(reqVO.getOrderId(), reqVO.getTabId(), reqVO.getReason());
        return success(true);
    }

    @PostMapping("/credit-repay")
    @Operation(summary = "1.6.0 #18 挂账回款登记（线下/自定义/模拟通道）：进入待审核，绝不计入当天营业实收与交班盲盘现金")
    public CommonResult<Boolean> creditRepay(@Valid @RequestBody CreditRepayReqVO reqVO) {
        permService.requireShift();
        permService.requireCash("签单回款");
        payService.repayCredit(reqVO.getId(), reqVO.getMethod(), reqVO.getPayMethodId(), BarOrderController.requestId(reqVO.getRequestId()));
        return success(true);
    }

    @PostMapping("/credit-repay-channel")
    @BarNoDeadlockRetry
    @Operation(summary = "1.6.0 #18 挂账线上微信/支付宝通道回款出码（到账后自动转待审核，反审撤销时原路退回通道）")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarPayChannelService.OrderResult> creditRepayChannel(
            @Valid @RequestBody CreditRepayReqVO reqVO) {
        return success(creditStatusService.createChannelRepayOrder(
                reqVO.getId(), reqVO.getMethod(), reqVO.getPayMethodId(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/credit-audit")
    @Operation(summary = "1.6.0 #18 挂账回款审核通过（待审核 → 已审核）")
    public CommonResult<Boolean> creditAudit(@Valid @RequestBody CreditAuditReqVO reqVO) {
        creditStatusService.auditRepay(reqVO.getId(), BarOrderController.requestId(reqVO.getRequestId()));
        return success(true);
    }

    @PostMapping("/credit-unaudit")
    @Operation(summary = "1.6.0 #18 挂账回款反审（已审核 → 待审核）")
    public CommonResult<Boolean> creditUnaudit(@Valid @RequestBody CreditUnauditReqVO reqVO) {
        creditStatusService.unauditRepay(reqVO.getId(), reqVO.getReason(), BarOrderController.requestId(reqVO.getRequestId()));
        return success(true);
    }

    @PostMapping("/credit-repay-revoke")
    @BarNoDeadlockRetry
    @Operation(summary = "1.6.0 #18 挂账回款反审后撤销原路退回（待审核 → 未回款，线上通道原路退款，撤销后可重选方式回款）")
    public CommonResult<Boolean> creditRepayRevoke(@Valid @RequestBody CreditUnauditReqVO reqVO) {
        creditStatusService.revokeRepay(reqVO.getId(), reqVO.getReason(), BarOrderController.requestId(reqVO.getRequestId()));
        return success(true);
    }

    @GetMapping("/credit-status")
    @Operation(summary = "1.6.0 #18 挂账状况：顶部统计 + 4维筛选（时间/签单人/桌台/回款方式）+ 状态分布列表")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarCreditStatusService.CreditStatusResp> creditStatus(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "signer", required = false) String signer,
            @RequestParam(value = "creditStaffId", required = false) Long creditStaffId,
            @RequestParam(value = "tableNo", required = false) String tableNo,
            @RequestParam(value = "payMethodKey", required = false) String payMethodKey,
            @RequestParam(value = "statusFilter", required = false) String statusFilter) {
        cn.iocoder.yudao.module.bar.service.BarCreditStatusService.CreditStatusQuery q =
                new cn.iocoder.yudao.module.bar.service.BarCreditStatusService.CreditStatusQuery();
        q.setFromDate(fromDate);
        q.setToDate(toDate);
        q.setSigner(signer);
        q.setCreditStaffId(creditStaffId);
        q.setTableNo(tableNo);
        q.setPayMethodKey(payMethodKey);
        q.setStatusFilter(statusFilter);
        return success(creditStatusService.creditStatus(q));
    }

    @GetMapping("/credit-detail")
    @Operation(summary = "1.6.0 #18 挂账卡片详情：订单消费明细 + 回款/审核/反审/撤销完整流水")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarCreditStatusService.CreditDetailResp> creditDetail(
            @RequestParam("id") Long id) {
        return success(creditStatusService.creditDetail(id));
    }

    @GetMapping("/credit-list")
    @Operation(summary = "6.2 → 1.6.0 挂账列表兼容接口：没回款的在前。要能看营业数、有交班权限或白名单含 credit_tabs")
    public CommonResult<List<CreditTabVO>> creditList() {
        permService.requireShiftOrReportModule("挂账状况", "credit_tabs", "shift_close");
        // 1.4.0 #20（Helium P1-4）：白名单放宽入口同步执行 hideOrderAmount 金额脱敏遮罩
        BarPermService.Perms curP = permService.current();
        boolean maskAmt = !curP.isOwner() && curP.getExtPerms() != null
                && Boolean.TRUE.equals(curP.getExtPerms().getHideOrderAmount());
        Map<Long, String> names = new HashMap<>();
        return success(payService.creditTabs().stream().map(t -> {
            CreditTabVO vo = new CreditTabVO();
            vo.setId(t.getId());
            vo.setOrderId(t.getOrderId());
            vo.setTableNo(t.getTableNo());
            vo.setSigner(t.getSigner());
            vo.setCreditStaffId(t.getCreditStaffId());
            vo.setCreditStaffName(t.getCreditStaffId() == null ? t.getSigner() : names.computeIfAbsent(t.getCreditStaffId(), staffNameService::getNickname));
            vo.setAmount(maskAmt ? 0 : t.getAmount());
            vo.setNote(t.getNote());
            boolean repaid = Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(t.getStatus());
            vo.setSettled(repaid);
            vo.setAuditStatus(repaid ? (t.getAuditStatus() == null ? 0 : t.getAuditStatus()) : 0);
            vo.setSignedByName(names.computeIfAbsent(t.getSignedBy(), staffNameService::getNickname));
            vo.setSignedAt(t.getSignedAt());
            vo.setRepaidAmount(maskAmt ? 0 : (repaid ? (t.getRepaidAmount() != null ? t.getRepaidAmount() : t.getAmount()) : 0));
            vo.setRepaidMethod(t.getRepaidMethod());
            vo.setRepaidPayMethodId(t.getRepaidPayMethodId());
            vo.setRepaidPayMethodName(t.getRepaidPayMethodName());
            vo.setRepaidAt(t.getRepaidAt());
            vo.setRepaidBizDate(t.getRepaidBizDate() == null ? null : t.getRepaidBizDate().toString());
            vo.setAuditedByName(t.getAuditedBy() == null ? null : (t.getAuditedBy() == 0L ? "历史自动审核" : names.computeIfAbsent(t.getAuditedBy(), staffNameService::getNickname)));
            vo.setAuditedAt(t.getAuditedAt());
            vo.setChannelRepay(t.getRepaidChannelTxnNo() != null && !t.getRepaidChannelTxnNo().isBlank());
            return vo;
        }).toList());
    }

    @GetMapping("/credit-signers")
    @Operation(summary = "6.2 以前签过单的人（最近的在前），结账页选谁签的用。人人能看")
    public CommonResult<List<String>> creditSigners() {
        return success(payService.creditSigners());
    }

    @Data
    public static class EligibleCreditStaffVO {
        private Long userId;
        private String name;
        private String staffNo;
        private Boolean owner;
        private Boolean unlimited;
        private Integer creditSignCap;
        private Integer creditInFlight;
        private Integer creditLeft;
    }

    @Data
    public static class CreditSignReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        /** 1.4.0 #21 必传：挂账归属员工 userId（本店在职且已开挂账签单的员工或店主） */
        private Long creditStaffUserId;
        private String signer;
        private String note;
        private String requestId;
        /** v1.7.0 #6：挂账永不清台（此字段兼容旧入参但后端强制按 false 处理） */
        private Boolean clearTable;
        /** v1.7.0 #6：可选，按单挂账指定批次 ID */
        private Long batchId;
        /** v1.7.0 #6：可选，按品/按单挂账指定明细 ID 列表 */
        private List<Long> itemIds;
    }

    @Data
    public static class CreditRevokeReqVO {
        private Long orderId;
        private Long tabId;
        private String reason;
    }

    @Data
    public static class CreditRepayReqVO {
        @NotNull(message = "请选哪一笔签单")
        private Long id;
        private Integer method;
        private Long payMethodId;
        private String requestId;
    }

    @Data
    public static class CreditAuditReqVO {
        @NotNull(message = "请选哪一笔挂账")
        private Long id;
        private String requestId;
    }

    @Data
    public static class CreditUnauditReqVO {
        @NotNull(message = "请选哪一笔挂账")
        private Long id;
        @Size(max = 120, message = "原因最多 120 字")
        private String reason;
        private String requestId;
    }

    @Data
    public static class CreditTabVO {
        private Long id;
        private Long orderId;
        /** v1.7.0 #6：按单挂账关联批次 ID */
        private Long batchId;
        /** v1.7.0 #6：按单/按品挂账覆盖的明细 ID 列表（逗号分隔） */
        private String markItems;
        private String tableNo;
        private String signer;
        private Long creditStaffId;
        private String creditStaffName;
        /** 单位：分 */
        private Integer amount;
        private String note;
        /** 回款了 */
        private Boolean settled;
        /** 1.6.0 #18 审核状态：0 待审核 1 已审核 */
        private Integer auditStatus;
        private String signedByName;
        private LocalDateTime signedAt;
        private Integer repaidAmount;
        private Integer repaidMethod;
        private Long repaidPayMethodId;
        private String repaidPayMethodName;
        private LocalDateTime repaidAt;
        private String repaidBizDate;
        private String auditedByName;
        private LocalDateTime auditedAt;
        private Boolean channelRepay;
    }

    @PostMapping("/refund-all")
    @BarNoDeadlockRetry
    @Operation(summary = "6.2 订单里原位全退冲回：已结清的单收到的钱按原来的方式全部退回，单子仍是已结清。回这次退了多少分。要岗位有退款的权限")
    public CommonResult<Integer> refundAll(@Valid @RequestBody RefundAllReqVO reqVO) {
        permService.requireRefund();
        return success(payService.refundAll(reqVO.getOrderId(), reqVO.getReason(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/change-method")
    @Operation(summary = "6.2 → 1.3.0 订单里原位改收款方式：支持现金及自定义线下方式原位改渠道。要岗位有退款的权限")
    public CommonResult<Boolean> changeMethod(@Valid @RequestBody ChangeMethodReqVO reqVO) {
        permService.requireRefund();
        payService.changeMethod(reqVO.getPaymentId(), reqVO.getMethod(), reqVO.getPayMethodId(), BarOrderController.requestId(reqVO.getRequestId()));
        return success(true);
    }

    @Data
    public static class RefundAllReqVO {
        @NotNull(message = "请选哪张单")
        private Long orderId;
        private String reason;
        private String requestId;
    }

    @Data
    public static class ChangeMethodReqVO {
        @NotNull(message = "请选改哪一笔")
        private Long paymentId;
        private Integer method;
        private Long payMethodId;
        private String requestId;
    }

    @Data
    public static class RefundReqVO {
        @NotNull(message = "请选退哪一笔")
        private Long paymentId;
        /** 退多少，单位：分 */
        @NotNull(message = "请填金额")
        @Min(value = 1, message = "金额要大于 0")
        private Integer amount;
        @NotBlank(message = "请选原因")
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
        /** 操作编号，同一个编号只退一次。可以不带 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        /** 结清后的按杯退：勾了哪几杯（结账页 settleItems 里的单点）。结清前的退款不能带 */
        @Size(max = 100, message = "勾的酒太多了")
        @Valid
        private List<RefundLineVO> lines;
        /** 结清后的按比例退。两样都不带的当按比例 */
        private Boolean prorate;
        /** 1.0.5 Batch 4A（4A）：结清前部分退会员卡是否优先退本金（解除退 B1 限卡品项死锁；null 自动智能判定） */
        private Boolean principalFirst;
    }

    /** 按杯退勾的一样酒 */
    @Data
    public static class RefundLineVO {
        /** 订单明细的编号 */
        @NotNull(message = "选的酒不对，刷新后再试")
        private Long itemId;
        /** 勾了几杯 */
        @NotNull(message = "请填杯数")
        @Min(value = 1, message = "杯数至少是 1")
        private Integer quantity;
    }

    @Data
    public static class DiscountReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 手动整单折扣，百分数：100 是不打折，90 是 9 折 */
        @NotNull(message = "请填折扣")
        private Integer discountRate;
        /** 手动减免，单位：分 */
        @NotNull(message = "请填减免")
        private Integer reduceAmount;
        /** 用着预设优惠时，确认用这次的手动折扣把它换掉（第一下报"替换「熟客 9 折」 · 应收 ¥X"，再点带上它） */
        private Boolean confirmReplace;
        /** 整改 D 起抹零只走 /wipe，这里传了也不看（老的调用带着它不报错，抹零不动） */
        private Boolean wipeZero;
    }

    @Data
    public static class WipeReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 抹零是 true，取消抹零是 false */
        @NotNull(message = "请选抹不抹零")
        private Boolean wipeZero;
    }

    @Data
    public static class WipeAmountReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotNull(message = "请填抹零金额")
        private Integer amount;
    }

    @Data
    public static class GrouponReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 记法：1 套餐 2 代金券 3 手填 */
        @NotNull(message = "请选团购项目")
        @Min(value = 1, message = "没有这种记法")
        @Max(value = 3, message = "没有这种记法")
        private Integer type;
        /** 套餐：单上哪一行套餐（结账页 sets 里的 itemId） */
        private Long itemId;
        /** 代金券：哪个代金券（团购项目的编号） */
        private Long grouponId;
        /** 手填：平台，1 美团 2 抖音 */
        private Integer platform;
        /** 几张，1 到 20，不传是 1 */
        @Min(value = 1, message = "张数 1 到 20 张")
        @Max(value = BarPayService.COUPON_MAX, message = "张数 1 到 20 张")
        private Integer count;
        /** 手填：一共多少，单位：分 */
        private Integer amount;
        /** 券码，选填，最多跟张数一样多；空白去掉以后存 */
        @Size(max = BarPayService.COUPON_MAX, message = "券码最多 20 个")
        private List<String> codes;
        /** 结清并清台：这一下正好收齐时顺手清台 */
        private Boolean clearTable;
        /** 操作编号，同一个编号只记一次。可以不带 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class PayReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 收款方式：1 微信 2 支付宝 3 现金 90 自定义（或直接传 payMethodId）。团购券（4）走 /groupon */
        private Integer method;
        /** 1.3.0 Slice 3：指定支付方式 ID（bar_pay_method.id） */
        private Long payMethodId;
        /** 这一次收多少，单位：分 */
        @NotNull(message = "请填金额")
        private Integer amount;
        @Size(max = 200, message = "备注最多 200 个字")
        private String remark;
        /** 结清并清台：这一笔正好收齐时顺手清台。扫码的记在这一笔上，到账时照它办 */
        private Boolean clearTable;
        /** 1.1.0 L3 rc3 P1-1：金额遮罩角色亮码收款传 true，由后端在锁内直接按单点实欠全额发起线上扫码收款 */
        private Boolean payFull;
        /** 操作编号，同一个编号只收一次。可以不带 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class PaymentIdReqVO {
        @NotNull(message = "请选收款")
        private Long id;
        /** 客人用的是哪一家：1 微信 2 支付宝。不传就照出码时的 */
        private Integer method;
    }

    @Data
    public static class PendingClearReqVO {
        @NotNull(message = "请选收款")
        private Long id;
        /** 结清并清台：点开是 true，关掉是 false */
        @NotNull(message = "请选清不清台")
        private Boolean clearTable;
    }

    @Data
    public static class RefundItemVO {
        @NotNull(message = "请选哪一行")
        private Long itemId;
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
    }

    @Data
    public static class SettleReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 结清并清台 */
        private Boolean clearTable;
    }

    /** 金额单位都是分 */
    @Data
    public static class PayInfoRespVO {
        private Long orderId;
        private String tableNo;
        /** 订单状态：0 进行中（反结账中的也是 0） 1 已结账 */
        private Integer status;
        /** 反结账中 */
        private Boolean reopened;
        /** 反结账过几次 */
        private Integer reopenCount;
        /** 占着桌（结清了没清台也算）。不占桌的不出"清台""结清并清台" */
        private Boolean onTable;
        /**
         * 营业日在最近 7 天以内（今天往前 7 天，含今天，跟今日订单一样）：进行中的（含反结账中）都是；已结清的看结清那天。
         * 在单上存酒只认这种单，结账页的"存酒"入口只对它出现（同桌台列表的 recent）
         */
        private Boolean recent;
        /** 已结清的单，现在登录的人能不能反结账（给界面藏按钮；真做时以后端的判断为准） */
        private Boolean canReopen;
        /** 合计（含套餐部分） */
        private Integer total;
        /** 手动整单折扣，只打单点部分。用着预设优惠时是 100 */
        private Integer discountRate;
        /** 手动减免，只减单点部分。用着预设优惠时是 0 */
        private Integer reduceAmount;
        /** 抹零，只抹单点部分 */
        private Boolean wipeZero;
        /** 用了哪条预设优惠（打折、满减）。手动打折的是空 */
        private Long promoId;
        private String promoName;
        /** 预设优惠（打折、满减）让掉多少（整改 D）。用着手动折扣时是 0 */
        private Integer promoOff;
        /** 1.0.14 结账页活动折扣展示与操作态 */
        private Integer promoType;
        private Integer promoRate;
        private String promoRuleText;
        private Boolean promoAuto;
        private Boolean autoPromoRevoked;
        private Boolean canTouchPromo;
        /** v1.1.2 #3 仅订单级锁定（已结清 / 有挂起扫码 / 已收部分款）；权限控制单条看 appliedPromos[].canTouch */
        private Boolean promoOrderLocked;
        private String promoLockedReason;
        /** v1.1.2 #3 当前订单已叠加的活动列表（与 promoOff == Σ off 严格一致） */
        private List<AppliedPromoRespVO> appliedPromos;
        /** 1.0.5 Batch 4A（3A）：结账启用会员价绑定的会员卡 ID、已省会员价（分）、未启用时若绑卡可省金额（分） */
        private Long memberPriceCardId;
        private Integer memberPriceOff;
        private Integer voucherOff;
        /** 1.1.0 Batch 1 系统自动抹零减免（分） */
        private Integer autoWipeOff;
        /** 1.0.6 已核销门店代金券明细，供结账页重进后持久展示与撤销 */
        private List<BarMemberCouponService.VoucherRedeemResult> redeemedVouchers;
        private Integer potentialMemberPriceOff;
        /** 优惠 = 打折 + 减免 + 预设优惠 + 抹零（团购优惠不在里面） */
        private Integer discount;
        // ---------- 三个位置各是谁给的（整改 D）：编号和名字，是自己时也给，页面决定写不写；没有的是空 ----------
        /** 手动打折是谁打的 */
        private Long rateBy;
        private String rateByName;
        /** 手动减免是谁减的 */
        private Long reduceBy;
        private String reduceByName;
        /** 谁抹的零 */
        private Long wipeBy;
        private String wipeByName;
        /** 谁用的预设优惠 */
        private Long promoBy;
        private String promoByName;
        /** 这张单用过送酒的预设优惠（按明细查，送了又退的也算）：哪条、叫什么、送的哪款酒。没有是空 */
        private GiftPromoRespVO giftPromo;
        /** 优惠记录，晚的在前 */
        private List<DiscountLogRespVO> logs;
        /** 已结清的单才有：能按杯退的单点（套餐那一行和杯不列）。没结清的是空列表 */
        private List<SettleItemRespVO> settleItems;
        /** 套餐部分：单上没退的团购套餐金额之和 */
        private Integer grouponAmount;
        /** 套餐券收了多少（还有效的） */
        private Integer grouponPaid;
        /** 团购优惠：代金券抵掉的 − 售价。没有就是 0 */
        private Integer grouponOff;
        /** 应收 = 合计 − 优惠 − 团购优惠 */
        private Integer payable;
        /** 已收 = 收到过的 − 退回去的 */
        private Integer paid;
        /** 6.2 签单还没回款的（不在已收里，不算实收） */
        private Integer credit;
        /** 6.2 预订定金带进来多少（已经在已收里） */
        private Integer deposit;
        /** 6.2 低消（分）、免没免、低消补差（已经含在应收、单点还差里） */
        private Integer minSpend;
        private Boolean minWaived;
        private Integer minDiff;
        /** 退回去的 */
        private Integer refunded;
        /** 还差 = 套餐待收 + 单点还差。反结账中单点多收时可以是负数：要先退款才能结清 */
        private Integer remaining;
        /** 套餐待收：还没收券的套餐一共多少（结账页"待收券 ¥99"）。结清的单是 0 */
        private Integer setDue;
        /**
         * 单点还差：现金、收款码、手填最多收这么多，"本次收"默认填它；是 0 时代金券也不收（代金券能记几张按售价看"单点还差 + 团购优惠"）。
         * 反结账中单点多收时是负数（"多收 ¥X"）。结清的单是 0
         */
        private Integer normalDue;
        /** 能不能模拟"客人已付"。正式环境是 false */
        private Boolean fakePay;
        /** 1.1.0 L3 P1-4 & rc3 P1-1：订单金额已遮罩标志与遮罩前固化的待付布尔位 */
        private Boolean amountMasked;
        private Boolean hasNormalDue;
        private Boolean hasSetDue;
        private Boolean hasOverDeposit;
        /** 单上的团购套餐（团购券面板用），全退掉了的不列 */
        private List<SetRespVO> sets;
        private List<PaymentRespVO> payments;
        private List<RefundRespVO> refunds;
        /** 这张单的退单、赠送，带原因 */
        private List<AdjustLine> adjusts;
        /** 这张单的反结账记录 */
        private List<ReopenLine> reopens;
        /** 1.4.0 #20 本单当前未回款签单记录（供结账页/桌台详情展示撤销） */
        private List<CreditTabVO> creditTabs;
    }

    /** v1.1.2 #3 结账页单条已叠加活动展示 */
    @Data
    public static class AppliedPromoRespVO {
        private Long promoId;
        private String name;
        private Integer type;
        private Integer rate;
        private String ruleText;
        private Integer off;
        private Boolean auto;
        private Boolean stackWithPromo;
        private Boolean stackWithMember;
        private Boolean canTouch;
        private String byName;
    }

    /** 这张单用过的送酒的预设优惠（结账页"生日赠饮 · 送金汤力 1 杯"） */
    @Data
    public static class GiftPromoRespVO {
        private Long promoId;
        /** 送的时候那条优惠的名字 */
        private String name;
        /** 送的哪款酒 */
        private String productName;
    }

    /** 一条优惠记录 */
    @Data
    public static class DiscountLogRespVO {
        /** 1 打折 2 减免 3 抹零 4 用预设优惠 5 取消预设优惠 6 手动和预设互相换掉 7 退单后减免自动降 8 删掉的优惠自动取消 */
        private Integer action;
        /** 写成一句给人看的："打折 无 → 8 折""减 ¥13.60 → 减 ¥6.80""用「熟客 9 折」" */
        private String text;
        /** 谁改的；系统自动的是"系统" */
        private String operatorName;
        private LocalDateTime operatedAt;
    }

    /** 已结清的单上一样能按杯退的单点。金额单位是分 */
    @Data
    public static class SettleItemRespVO {
        /** 订单明细的编号：按杯退时带它 */
        private Long itemId;
        private String productName;
        /** 规格，老结清记录是空 */
        private String specText;
        /** 谁点的；客人自己扫码点的写"客人自助" */
        private String orderedByName;
        /** 结清时收钱的份数 */
        private Integer chargeQty;
        /** 这样酒在那次结清里分到多少（每杯约是 share ÷ chargeQty） */
        private Integer share;
        /** 还能勾几杯（0 就是退完了）：收钱的份数 − 钱已经按杯退满的杯。只勾了、钱没退满的那一杯还能接着勾 */
        private Integer refundableQty;
        /** 还剩多少没被之前的退款扣掉：勾完剩下的全部杯数时最多退这么多 */
        private Integer refundable;
        /** 按杯退过多少钱：再勾 q 杯值 = 头"收钱的份数 − 还能勾的 + q"杯的值 − 它，不超过 refundable（商家端 cupValue） */
        private Integer cupRefunded;
    }

    /** 单上的一行团购套餐。金额单位是分 */
    @Data
    public static class SetRespVO {
        /** 套餐那一行的编号：记这一份的券时带它 */
        private Long itemId;
        /** 哪个团购项目 */
        private Long grouponId;
        /** 1 美团 2 抖音 */
        private Integer platform;
        /** 套餐名（下单时抄的） */
        private String name;
        /** 团购价（下单时的），一张券记这么多 */
        private Integer unitPrice;
        /** 还剩几份没退 */
        private Integer liveQty;
        /** 收了几张还有效的券。比 liveQty 少就是"待收" */
        private Integer couponCount;
        /** 第几轮点的（同一个套餐点在两轮里时分两行，写"第 2 轮"） */
        private Integer batchNo;
    }

    @Data
    public static class RefundRespVO {
        private Long id;
        private Long paymentId;
        private Integer method;
        private Long payMethodId;
        private String payMethodName;
        private Boolean countInRev;
        private Integer perfRatio;
        private Integer amount;
        private String reason;
        /** 结清之后才退的 */
        private Boolean afterSettle;
        /** 结清之后的退款怎么扣业绩（整改 D）：1 按杯 2 按比例。结清前的和老数据是空 */
        private Integer shareMode;
        private String refundedByName;
        private LocalDateTime refundedAt;
    }

    @Data
    public static class PaymentRespVO {
        private Long id;
        /** 1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义 */
        private Integer method;
        private Long payMethodId;
        private String payMethodName;
        private Boolean countInRev;
        private Integer perfRatio;
        /** 金额。团购券一笔就是一张：套餐是团购价、代金券是售价、手填是分到这一张的钱 */
        private Integer amount;
        /** 这一笔已经退回去多少 */
        private Integer refundedAmount;
        /** 1.6.0 #13（L2 P1-4）：遮罩前固化的无金额布尔位（amount - refundedAmount > 0），避免 hideOrderAmount 员工改渠道误判 */
        private Boolean netPositive;
        private Integer status;
        /** 扫码的：收款码那一屏点开了"结清并清台"，这一笔到账、正好收齐时顺手清台 */
        private Boolean clearTable;
        private String remark;
        private String receivedByName;
        private LocalDateTime paidAt;
        private LocalDateTime createTime;
        /** 0.8.0 #6/#13 按单/分账绑定的商品明细 ID 列表（逗号分隔），前端据此精确扣减本批已收部分金额 */
        private String markItems;
        // ---------- 团购券才有（整改 C） ----------
        /** 记法：1 套餐 2 代金券 3 手填。以前记的团购券补成了手填 */
        private Integer grouponType;
        /** 1 美团 2 抖音；以前记的是空（平台未记） */
        private Integer grouponPlatform;
        /** 哪个团购项目。手填的是空 */
        private Long grouponId;
        /** 套餐券：付的是单上哪一行套餐（sets 里的 itemId） */
        private Long grouponItemId;
        /** 记的时候项目的名字。手填的是空 */
        private String grouponName;
        /** 同一次记的几张都是第一张的编号：界面按它合成一行 */
        private Long grouponBatchId;
        /** 代金券：券面 */
        private Integer couponFace;
        /** 代金券：现在抵掉多少 */
        private Integer couponOffset;
        /** 券码（去掉了空白），没填是空 */
        private String couponCode;
        /** 1 = 还有效；退了是空 */
        private Integer couponActive;
    }

}
