package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCouponTemplateDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCouponMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 0.9.2 #3/#4 会员充值赠送「系统商品券」服务：
 * - 发券（充值命中送券方案时按张生成 1K 开头唯一核销码）
 * - 查券（按手机号或后 4 位查有效/全部商品券）
 * - 验券核销（扫/输券码或点选会员券，单事务挂入本桌 ¥0 赠饮并绑定 usedItemId）
 * - 退品释放（桌台退掉该券商品时自动恢复为可用，解锁原充值撤销）
 * - 撤充联动（有券已核销拦截撤充；全未核销则随撤充原子作废）
 */
@Service
public class BarMemberCouponService {

    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RNG = new SecureRandom();

    public record RedeemResult(Long couponId, Long itemId, Long productId, String productName, int quantity, String code) {}

    public record BatchRedeemResult(int count, List<RedeemResult> items) {}

    public record VoucherBatchRedeemResult(int count, int totalFaceValue, int totalActualDiscount,
                                           List<VoucherRedeemResult> items, boolean autoSettled,
                                           boolean keptOpenSettled) {
        public VoucherBatchRedeemResult(int count, int totalFaceValue, int totalActualDiscount, List<VoucherRedeemResult> items) {
            this(count, totalFaceValue, totalActualDiscount, items, false, false);
        }

        public VoucherBatchRedeemResult(int count, int totalFaceValue, int totalActualDiscount, List<VoucherRedeemResult> items, boolean autoSettled) {
            this(count, totalFaceValue, totalActualDiscount, items, autoSettled, false);
        }
    }

    @lombok.Data
    public static class ItemComboPickReq {
        private Integer itemIndex;
        private Long productId;
        private List<BarComboService.ComboPickGroupReq> comboPicks;
    }

    @Resource
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    @Resource
    private BarMemberCouponMapper couponMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @Lazy
    private BarOrderService orderService;
    @Resource
    @Lazy
    private BarAdjustService adjustService;
    @Resource
    private BarRecipeService recipeService;
    @Resource
    private BarCouponTemplateService templateService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarSmsDispatchService smsDispatchService;
    @Resource
    @Lazy
    private BarPrinterService printerService;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    @Lazy
    private BarPayService payService;
    @Resource
    @Lazy
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper paymentMapper;
    @Resource
    private BarVoucherFit voucherFit;
    @Resource
    private BarPermService permService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper cardMapper;
    @Resource
    @Lazy
    private BarMinSpendService minSpendService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper batchMapper;
    @Resource
    @Lazy
    private BarSoldoutService soldoutService;
    @Resource
    private BarComboService comboService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper skuMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarCouponQuery couponQuery;

    /** 1.1.3 #12（3A）：商品券单品自选组验券选择 */
    @lombok.Data
    public static class GroupPickReq {
        private Integer groupIndex;
        private List<Long> productIds;
    }

    public record VoucherRedeemResult(Long couponId, String code, String name, int faceValue, int actualDiscount,
                                      boolean autoSettled, boolean keptOpenSettled, List<Long> usedBatchIds) {
        public VoucherRedeemResult(Long couponId, String code, String name, int faceValue, int actualDiscount) {
            this(couponId, code, name, faceValue, actualDiscount, false, false, null);
        }

        public VoucherRedeemResult(Long couponId, String code, String name, int faceValue, int actualDiscount, List<Long> usedBatchIds) {
            this(couponId, code, name, faceValue, actualDiscount, false, false, usedBatchIds);
        }

        public VoucherRedeemResult(Long couponId, String code, String name, int faceValue, int actualDiscount, boolean autoSettled) {
            this(couponId, code, name, faceValue, actualDiscount, autoSettled, false, null);
        }

        public VoucherRedeemResult(Long couponId, String code, String name, int faceValue, int actualDiscount,
                                   boolean autoSettled, boolean keptOpenSettled) {
            this(couponId, code, name, faceValue, actualDiscount, autoSettled, keptOpenSettled, null);
        }
    }

    /** 按充值方案附赠配置签发商品券（调用前已在 topup 事务内） */
    public List<BarMemberCouponDO> issueForTopup(Long cardId, Long topupTxnId, String phone,
                                                 List<BarMemberPresetService.CouponDef> defs, LocalDate bizDate) {
        if (defs == null || defs.isEmpty()) {
            return List.of();
        }
        LocalDate baseDay = bizDate != null ? bizDate : bizDayService.today();
        List<BarMemberCouponDO> issued = new ArrayList<>();
        for (BarMemberPresetService.CouponDef def : defs) {
            if (def == null || def.productId() == null || def.quantity() <= 0) {
                continue;
            }
            BarProductDO prod = productMapper.selectById(def.productId());
            String pName = prod != null ? prod.getName() : (def.productName() == null ? "赠送商品" : def.productName());
            LocalDate expire = def.validDays() > 0 && baseDay != null ? baseDay.plusDays(def.validDays()) : null;
            for (int i = 0; i < def.quantity(); i++) {
                BarMemberCouponDO c = new BarMemberCouponDO();
                c.setCardId(cardId);
                c.setTopupTxnId(topupTxnId);
                c.setIssueSource(BarMemberCouponDO.ISSUE_TOPUP);
                c.setPhone(phone);
                c.setCode(genUniqueCode());
                c.setProductId(def.productId());
                c.setProductName(pName);
                c.setQuantity(1);
                c.setCouponType(BarCouponTemplateDO.TYPE_PRODUCT);
                c.setFaceValue(0);
                c.setThresholdMode(0);
                c.setThresholdAmount(0);
                c.setMaxPerTable(99);
                c.setUsedDiscountAmount(0);
                c.setStatus(BarMemberCouponDO.STATUS_UNUSED);
                c.setExpireDate(expire);
                c.setBizDate(baseDay);
                couponMapper.insert(c);
                issued.add(c);
            }
        }
        return issued;
    }

    /** 1.0.6 #5h/#6 按礼品券模板签发商品券或代金券（扣减模板库存，计算生效时间与有效期） */
    public List<BarMemberCouponDO> issueFromTemplates(Long cardId, Long topupTxnId, String phone,
                                                      List<BarMemberPresetService.TemplateDef> defs, LocalDate bizDate) {
        if (defs == null || defs.isEmpty()) {
            return List.of();
        }
        LocalDate baseDay = bizDate != null ? bizDate : bizDayService.today();
        LocalDateTime now = LocalDateTime.now();
        List<BarMemberCouponDO> issued = new ArrayList<>();
        // Helium P1-12：按 templateId 升序聚合再锁行，彻底杜绝并发发多模板券时的 AB-BA 死锁
        java.util.TreeMap<Long, Integer> qtyByTpl = new java.util.TreeMap<>();
        for (BarMemberPresetService.TemplateDef def : defs) {
            if (def == null || def.templateId() == null || def.quantity() <= 0) {
                continue;
            }
            qtyByTpl.merge(def.templateId(), def.quantity(), Integer::sum);
        }
        for (java.util.Map.Entry<Long, Integer> entry : qtyByTpl.entrySet()) {
            Long templateId = entry.getKey();
            int quantity = entry.getValue();
            BarCouponTemplateDO tpl = templateService.lockAndConsumeStock(templateId, quantity);
            LocalDateTime validFrom = null;
            LocalDate expire = null;
            int vMode = tpl.getValidMode() == null ? BarCouponTemplateDO.VALID_REL_DAYS : tpl.getValidMode();
            if (vMode == BarCouponTemplateDO.VALID_FIXED) {
                validFrom = tpl.getValidStart() == null ? null : tpl.getValidStart().atStartOfDay();
                expire = tpl.getValidEnd();
            } else {
                int delayVal = tpl.getDelayValue() == null ? 0 : Math.max(0, tpl.getDelayValue());
                if (delayVal > 0) {
                    validFrom = Integer.valueOf(BarCouponTemplateDO.DELAY_HOURS).equals(tpl.getDelayUnit())
                            ? now.plusHours(delayVal)
                            : baseDay.plusDays(delayVal).atStartOfDay();
                }
                if (vMode == BarCouponTemplateDO.VALID_REL_UNTIL) {
                    expire = tpl.getValidEnd();
                } else {
                    int days = tpl.getValidDays() == null ? 90 : Math.max(1, tpl.getValidDays());
                    LocalDate effDay = validFrom == null ? baseDay : validFrom.toLocalDate();
                    expire = effDay.plusDays(days);
                }
            }
            int cType = tpl.getCouponType() == null ? BarCouponTemplateDO.TYPE_PRODUCT : tpl.getCouponType();
            for (int i = 0; i < quantity; i++) {
                BarMemberCouponDO c = new BarMemberCouponDO();
                c.setCardId(cardId);
                c.setTopupTxnId(topupTxnId);
                c.setIssueSource(BarMemberCouponDO.ISSUE_TOPUP);
                c.setTemplateId(tpl.getId());
                c.setCouponType(cType);
                c.setFaceValue(cType == BarCouponTemplateDO.TYPE_VOUCHER ? (tpl.getFaceValue() == null ? 0 : tpl.getFaceValue()) : 0);
                c.setThresholdMode(tpl.getThresholdMode() == null ? 0 : tpl.getThresholdMode());
                c.setThresholdAmount(tpl.getThresholdAmount() == null ? 0 : tpl.getThresholdAmount());
                c.setMaxPerTable(tpl.getMaxPerTable() == null ? 99 : tpl.getMaxPerTable());
                c.setPhone(phone);
                c.setCode(genUniqueCode());
                c.setProductId(tpl.getProductId() != null ? tpl.getProductId() : 0L);
                c.setProductName(cType == BarCouponTemplateDO.TYPE_VOUCHER ? tpl.getName() : (tpl.getProductName() != null ? tpl.getProductName() : tpl.getName()));
                c.setItemsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getItemsJson() : null);
c.setGroupsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getGroupsJson() : null);
                c.setQuantity(1);
                c.setStatus(BarMemberCouponDO.STATUS_UNUSED);
                c.setExpireDate(expire);
                c.setBizDate(baseDay);
                c.setValidFrom(validFrom);
                c.setUsedDiscountAmount(0);
                couponMapper.insert(c);
                issued.add(c);
            }
        }
        return issued;
    }

    /**
     * 1.0.11 #7（1A）：管理员修改会员手机号时，同事务将该卡全部未核销礼券 phone 同步迁至新号，防改号后按新号查不到旧券。
     */
    public void migrateUnusedPhoneInTx(Long cardId, String oldPhone, String newPhone) {
        if (cardId == null || newPhone == null || newPhone.isBlank()) {
            return;
        }
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getCardId, cardId)
                .in(BarMemberCouponDO::getStatus, List.of(BarMemberCouponDO.STATUS_UNUSED, BarMemberCouponDO.STATUS_UNDO_FROZEN))
                .set(BarMemberCouponDO::getPhone, newPhone.trim()));
    }

    /**
     * 1.0.11 #15：管理员批量给多位会员发券（cardId ASC 排他锁 -> 当前读 ridKeeper 幂等 -> templateId ASC 一次性扣总库存，任一会员停用或库存不足整批回滚）。
     */
    public int issueManualBatch(List<Long> cardIds, List<BarMemberPresetService.TemplateDef> defs, String reason, String requestId) {
        moduleService.require(BarModules.MEMBER);
        if (cardIds == null || cardIds.isEmpty() || defs == null || defs.isEmpty()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请选择会员与要发放的礼券");
        }
        java.util.TreeSet<Long> uniqueIds = new java.util.TreeSet<>();
        for (Long id : cardIds) {
            if (id != null && id > 0) uniqueIds.add(id);
        }
        if (uniqueIds.isEmpty()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请至少选择 1 位有效会员");
        }
        if (uniqueIds.size() > 100) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次批量发券最多选择 100 位会员");
        }
        List<Long> sortedCardIds = new ArrayList<>(uniqueIds);
        if (sortedCardIds.size() == 1) {
            return issueManual(sortedCardIds.get(0), defs, reason, requestId).size();
        }
        java.util.TreeMap<Long, Integer> qtyByTpl = new java.util.TreeMap<>();
        int perCardTotal = 0;
        for (BarMemberPresetService.TemplateDef def : defs) {
            if (def == null || def.templateId() == null || def.quantity() <= 0) continue;
            if (def.quantity() > 50) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单人单次手工发券最多 50 张");
            }
            int mergedQty = Math.addExact(qtyByTpl.getOrDefault(def.templateId(), 0), def.quantity());
            perCardTotal = Math.addExact(perCardTotal, def.quantity());
            if (mergedQty > 50 || perCardTotal > 50) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单人单次手工发券最多 50 张");
            }
            qtyByTpl.put(def.templateId(), mergedQty);
        }
        if (qtyByTpl.isEmpty() || perCardTotal <= 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请至少选择 1 张礼券");
        }
        int grandTotal = Math.multiplyExact(perCardTotal, sortedCardIds.size());
        if (grandTotal > 1000) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次批量发券总张数不能超过 1000 张");
        }
        String normRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (normRid != null && normRid.length() > 48) {
            throw exception(REQUEST_ID_REUSED);
        }
        final int finalGrandTotal = grandTotal;
        final String finalRid = normRid;
        final List<String> replayKeys = finalRid == null ? List.of() : buildIssueReplayKeys(finalRid, finalGrandTotal);
        try {
            Integer cnt = transactionTemplate.execute(tx -> {
                // 统一锁序：按 cardId ASC 锁卡 -> 当前读查幂等 -> 按 templateId ASC 扣总库存
                List<BarMemberCardDO> lockedCards = cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .in(BarMemberCardDO::getId, sortedCardIds)
                        .orderByAsc(BarMemberCardDO::getId)
                        .last("FOR UPDATE"));
                if (lockedCards.size() != sortedCardIds.size()) {
                    throw exception(MEMBER_CARD_NOT_EXISTS);
                }
                for (BarMemberCardDO c : lockedCards) {
                    if (Integer.valueOf(BarMemberCardDO.STATUS_OFF).equals(c.getStatus())) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("会员「" + (c.getName() != null ? c.getName() : c.getPhoneTail()) + "」已停用，无法批量发券");
                    }
                }
                if (finalRid != null) {
                    List<BarMemberCouponDO> done = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                            .in(BarMemberCouponDO::getIssueRequestId, replayKeys)
                            .orderByAsc(BarMemberCouponDO::getId)
                            .last("FOR UPDATE"));
                    if (!done.isEmpty()) {
                        return verifyBatchIssueReplayOrThrow(done, sortedCardIds, finalGrandTotal, qtyByTpl).size();
                    }
                }

                LocalDate baseDay = bizDayService.today();
                LocalDateTime now = LocalDateTime.now();
                Long operatorId = SecurityFrameworkUtils.getLoginUserId();
                String cleanReason = reason == null || reason.isBlank() ? "后台批量手工发券" : reason.trim();
                if (cleanReason.length() > 120) cleanReason = cleanReason.substring(0, 120);

                int seq = 0;
                int issuedCnt = 0;
                for (java.util.Map.Entry<Long, Integer> entry : qtyByTpl.entrySet()) {
                    Long templateId = entry.getKey();
                    int qtyPerCard = entry.getValue();
                    int totalNeed = Math.multiplyExact(qtyPerCard, lockedCards.size());
                    BarCouponTemplateDO tpl = templateService.lockAndConsumeStock(templateId, totalNeed);
                    LocalDateTime validFrom = null;
                    LocalDate expire = null;
                    int vMode = tpl.getValidMode() == null ? BarCouponTemplateDO.VALID_REL_DAYS : tpl.getValidMode();
                    if (vMode == BarCouponTemplateDO.VALID_FIXED) {
                        validFrom = tpl.getValidStart() == null ? null : tpl.getValidStart().atStartOfDay();
                        expire = tpl.getValidEnd();
                    } else {
                        int delayVal = tpl.getDelayValue() == null ? 0 : Math.max(0, tpl.getDelayValue());
                        if (delayVal > 0) {
                            validFrom = Integer.valueOf(BarCouponTemplateDO.DELAY_HOURS).equals(tpl.getDelayUnit())
                                    ? now.plusHours(delayVal)
                                    : baseDay.plusDays(delayVal).atStartOfDay();
                        }
                        if (vMode == BarCouponTemplateDO.VALID_REL_UNTIL) {
                            expire = tpl.getValidEnd();
                        } else {
                            int days = tpl.getValidDays() == null ? 90 : Math.max(1, tpl.getValidDays());
                            LocalDate effDay = validFrom == null ? baseDay : validFrom.toLocalDate();
                            expire = effDay.plusDays(days);
                        }
                    }
                    if (expire != null && expire.isBefore(baseDay)) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("礼券模板「" + tpl.getName() + "」已过期，无法发放");
                    }
                    int cType = tpl.getCouponType() == null ? BarCouponTemplateDO.TYPE_PRODUCT : tpl.getCouponType();
                    for (BarMemberCardDO card : lockedCards) {
                        for (int i = 0; i < qtyPerCard; i++) {
                            BarMemberCouponDO c = new BarMemberCouponDO();
                            c.setCardId(card.getId());
                            c.setTopupTxnId(null);
                            c.setIssueSource(BarMemberCouponDO.ISSUE_MANUAL);
                            c.setOperatorId(operatorId);
                            c.setIssueReason(cleanReason);
                            c.setIssueRequestId(finalRid == null ? null : (finalRid + ":" + (++seq)));
                            c.setTemplateId(tpl.getId());
                            c.setCouponType(cType);
                            c.setFaceValue(cType == BarCouponTemplateDO.TYPE_VOUCHER ? (tpl.getFaceValue() == null ? 0 : tpl.getFaceValue()) : 0);
                            c.setThresholdMode(tpl.getThresholdMode() == null ? 0 : tpl.getThresholdMode());
                            c.setThresholdAmount(tpl.getThresholdAmount() == null ? 0 : tpl.getThresholdAmount());
                            c.setMaxPerTable(tpl.getMaxPerTable() == null ? 99 : tpl.getMaxPerTable());
                            c.setPhone(card.getPhone());
                            c.setCode(genUniqueCode());
                            c.setProductId(tpl.getProductId() != null ? tpl.getProductId() : 0L);
                            c.setProductName(cType == BarCouponTemplateDO.TYPE_VOUCHER ? tpl.getName() : (tpl.getProductName() != null ? tpl.getProductName() : tpl.getName()));
                            c.setItemsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getItemsJson() : null);
c.setGroupsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getGroupsJson() : null);
                            c.setQuantity(1);
                            c.setStatus(BarMemberCouponDO.STATUS_UNUSED);
                            c.setExpireDate(expire);
                            c.setBizDate(baseDay);
                            c.setValidFrom(validFrom);
                            c.setUsedDiscountAmount(0);
                            couponMapper.insert(c);
                            issuedCnt++;
                        }
                    }
                }
                int totalPerCard = qtyByTpl.values().stream().mapToInt(Integer::intValue).sum();
                List<java.util.Map.Entry<String, Long>> smsTargets = new ArrayList<>();
                for (BarMemberCardDO card : lockedCards) {
                    if (card.getPhone() != null && card.getPhone().matches("1\\d{10}")) {
                        smsTargets.add(java.util.Map.entry(card.getPhone(), card.getId()));
                    }
                }
                smsDispatchService.dispatchBatch(BarSmsDispatchService.TYPE_MEMBER_MANUAL_COUPON, smsTargets,
                        "门店为您发放了 " + totalPerCard + " 张专属礼券，到店报手机号即可核销。");
                return issuedCnt;
            });
            return cnt == null ? 0 : cnt;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            if (finalRid == null) {
                throw e;
            }
            List<BarMemberCouponDO> done = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getIssueRequestId, replayKeys)
                    .orderByAsc(BarMemberCouponDO::getId));
            if (!done.isEmpty()) {
                return verifyBatchIssueReplayOrThrow(done, sortedCardIds, finalGrandTotal, qtyByTpl).size();
            }
            throw exception(REQUEST_ID_REUSED);
        }
    }

    private List<BarMemberCouponDO> verifyBatchIssueReplayOrThrow(List<BarMemberCouponDO> done, List<Long> sortedCardIds,
                                                                  int grandTotal, java.util.Map<Long, Integer> qtyByTpl) {
        if (done.size() != grandTotal) {
            throw exception(REQUEST_ID_REUSED);
        }
        java.util.Map<Long, java.util.Map<Long, Integer>> byCard = new java.util.HashMap<>();
        for (BarMemberCouponDO d : done) {
            if (d.getCardId() == null || d.getTemplateId() == null) {
                throw exception(REQUEST_ID_REUSED);
            }
            byCard.computeIfAbsent(d.getCardId(), k -> new java.util.HashMap<>())
                    .merge(d.getTemplateId(), 1, Integer::sum);
        }
        if (byCard.size() != sortedCardIds.size()) {
            throw exception(REQUEST_ID_REUSED);
        }
        for (Long cid : sortedCardIds) {
            if (!qtyByTpl.equals(byCard.get(cid))) {
                throw exception(REQUEST_ID_REUSED);
            }
        }
        return done;
    }

    /**
     * 1.0.10 今日-11 & rc2 P1-1：管理员手工给会员发券（四把锁：ADMIN权限 + 锁卡/锁模板库存(id ASC) + 当前读 ridKeeper 幂等 + 事务外 DuplicateKey 重查幂等返回 + 审计源标记 ISSUE_MANUAL 不受撤充误伤）。
     */
    public List<BarMemberCouponDO> issueManual(Long cardId, List<BarMemberPresetService.TemplateDef> defs, String reason, String requestId) {
        moduleService.require(BarModules.MEMBER);
        if (cardId == null || defs == null || defs.isEmpty()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请选择会员与要发放的礼券");
        }
        java.util.TreeMap<Long, Integer> qtyByTpl = new java.util.TreeMap<>();
        int totalCount = 0;
        for (BarMemberPresetService.TemplateDef def : defs) {
            if (def == null || def.templateId() == null || def.quantity() <= 0) continue;
            if (def.quantity() > 50) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次手工发券最多 50 张");
            }
            int mergedQty = Math.addExact(qtyByTpl.getOrDefault(def.templateId(), 0), def.quantity());
            totalCount = Math.addExact(totalCount, def.quantity());
            if (mergedQty > 50 || totalCount > 50) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次手工发券最多 50 张");
            }
            qtyByTpl.put(def.templateId(), mergedQty);
        }
        if (qtyByTpl.isEmpty() || totalCount <= 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请至少选择 1 张礼券");
        }
        String normRid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (normRid != null && normRid.length() > 48) {
            throw exception(REQUEST_ID_REUSED);
        }
        final int finalTotal = totalCount;
        final String finalRid = normRid;
        final List<String> replayKeys = finalRid == null ? List.of() : buildIssueReplayKeys(finalRid, finalTotal);
        try {
            return transactionTemplate.execute(tx -> {
                // 锁序：先锁会员卡 -> 当前读(FOR UPDATE)查幂等 -> 按 templateId ASC 锁模板扣库存
                BarMemberCardDO card = cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getId, cardId).last("FOR UPDATE"));
                if (card == null) {
                    throw exception(MEMBER_CARD_NOT_EXISTS);
                }
                if (Integer.valueOf(BarMemberCardDO.STATUS_OFF).equals(card.getStatus())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该会员卡已停用，无法发券");
                }
                if (finalRid != null) {
                    List<BarMemberCouponDO> done = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                            .in(BarMemberCouponDO::getIssueRequestId, replayKeys)
                            .orderByAsc(BarMemberCouponDO::getId)
                            .last("FOR UPDATE"));
                    if (!done.isEmpty()) {
                        return verifyIssueReplayOrThrow(done, cardId, finalTotal, qtyByTpl);
                    }
                }

                LocalDate baseDay = bizDayService.today();
                LocalDateTime now = LocalDateTime.now();
                Long operatorId = SecurityFrameworkUtils.getLoginUserId();
                String cleanReason = reason == null || reason.isBlank() ? "后台手工发券" : reason.trim();
                if (cleanReason.length() > 120) cleanReason = cleanReason.substring(0, 120);

                List<BarMemberCouponDO> issued = new ArrayList<>(finalTotal);
                int seq = 0;
                for (java.util.Map.Entry<Long, Integer> entry : qtyByTpl.entrySet()) {
                    Long templateId = entry.getKey();
                    int quantity = entry.getValue();
                    BarCouponTemplateDO tpl = templateService.lockAndConsumeStock(templateId, quantity);
                    LocalDateTime validFrom = null;
                    LocalDate expire = null;
                    int vMode = tpl.getValidMode() == null ? BarCouponTemplateDO.VALID_REL_DAYS : tpl.getValidMode();
                    if (vMode == BarCouponTemplateDO.VALID_FIXED) {
                        validFrom = tpl.getValidStart() == null ? null : tpl.getValidStart().atStartOfDay();
                        expire = tpl.getValidEnd();
                    } else {
                        int delayVal = tpl.getDelayValue() == null ? 0 : Math.max(0, tpl.getDelayValue());
                        if (delayVal > 0) {
                            validFrom = Integer.valueOf(BarCouponTemplateDO.DELAY_HOURS).equals(tpl.getDelayUnit())
                                    ? now.plusHours(delayVal)
                                    : baseDay.plusDays(delayVal).atStartOfDay();
                        }
                        if (vMode == BarCouponTemplateDO.VALID_REL_UNTIL) {
                            expire = tpl.getValidEnd();
                        } else {
                            int days = tpl.getValidDays() == null ? 90 : Math.max(1, tpl.getValidDays());
                            LocalDate effDay = validFrom == null ? baseDay : validFrom.toLocalDate();
                            expire = effDay.plusDays(days);
                        }
                    }
                    if (expire != null && expire.isBefore(baseDay)) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("礼券模板「" + tpl.getName() + "」已过期，无法发放");
                    }
                    int cType = tpl.getCouponType() == null ? BarCouponTemplateDO.TYPE_PRODUCT : tpl.getCouponType();
                    for (int i = 0; i < quantity; i++) {
                        BarMemberCouponDO c = new BarMemberCouponDO();
                        c.setCardId(card.getId());
                        c.setTopupTxnId(null);
                        c.setIssueSource(BarMemberCouponDO.ISSUE_MANUAL);
                        c.setOperatorId(operatorId);
                        c.setIssueReason(cleanReason);
                        c.setIssueRequestId(finalRid == null ? null : (finalRid + ":" + (++seq)));
                        c.setTemplateId(tpl.getId());
                        c.setCouponType(cType);
                        c.setFaceValue(cType == BarCouponTemplateDO.TYPE_VOUCHER ? (tpl.getFaceValue() == null ? 0 : tpl.getFaceValue()) : 0);
                        c.setThresholdMode(tpl.getThresholdMode() == null ? 0 : tpl.getThresholdMode());
                        c.setThresholdAmount(tpl.getThresholdAmount() == null ? 0 : tpl.getThresholdAmount());
                        c.setMaxPerTable(tpl.getMaxPerTable() == null ? 99 : tpl.getMaxPerTable());
                        c.setPhone(card.getPhone());
                        c.setCode(genUniqueCode());
                        c.setProductId(tpl.getProductId() != null ? tpl.getProductId() : 0L);
                        c.setProductName(cType == BarCouponTemplateDO.TYPE_VOUCHER ? tpl.getName() : (tpl.getProductName() != null ? tpl.getProductName() : tpl.getName()));
                        c.setItemsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getItemsJson() : null);
c.setGroupsJson(cType == BarCouponTemplateDO.TYPE_PRODUCT ? tpl.getGroupsJson() : null);
                        c.setQuantity(1);
                        c.setStatus(BarMemberCouponDO.STATUS_UNUSED);
                        c.setExpireDate(expire);
                        c.setBizDate(baseDay);
                        c.setValidFrom(validFrom);
                        c.setUsedDiscountAmount(0);
                        couponMapper.insert(c);
                        issued.add(c);
                    }
                }
                return issued;
            });
        } catch (org.springframework.dao.DuplicateKeyException e) {
            if (finalRid == null) {
                throw e;
            }
            List<BarMemberCouponDO> done = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getIssueRequestId, replayKeys)
                    .orderByAsc(BarMemberCouponDO::getId));
            if (!done.isEmpty()) {
                return verifyIssueReplayOrThrow(done, cardId, finalTotal, qtyByTpl);
            }
            throw exception(REQUEST_ID_REUSED);
        }
    }

    private static List<String> buildIssueReplayKeys(String normRid, int totalCount) {
        List<String> keys = new ArrayList<>(totalCount + 1);
        for (int k = 1; k <= totalCount + 1; k++) {
            keys.add(normRid + ":" + k);
        }
        return keys;
    }

    private List<BarMemberCouponDO> verifyIssueReplayOrThrow(List<BarMemberCouponDO> done, Long cardId, int totalCount,
                                                             java.util.Map<Long, Integer> qtyByTpl) {
        java.util.Map<Long, Integer> doneDist = new java.util.HashMap<>();
        for (BarMemberCouponDO d : done) {
            if (d.getTemplateId() != null) doneDist.merge(d.getTemplateId(), 1, Integer::sum);
        }
        if (done.size() == totalCount
                && done.stream().allMatch(x -> cardId.equals(x.getCardId()))
                && doneDist.equals(qtyByTpl)) {
            return done;
        }
        throw exception(REQUEST_ID_REUSED);
    }

    /** 1.5.3 #5（Carbon P0-2）：同款券匹配分组键——除模板 ID 外严格绑定发券时冻结的权益快照，严禁模板改面值/改品后以小抵大套利撤充 */
    private static String undoCouponGroupKey(BarMemberCouponDO c) {
        int type = c.getCouponType() == null ? BarCouponTemplateDO.TYPE_PRODUCT : c.getCouponType();
        long pid = c.getProductId() == null ? 0L : c.getProductId();
        int face = c.getFaceValue() == null ? 0 : c.getFaceValue();
        int qty = c.getQuantity() == null ? 1 : c.getQuantity();
        int tMode = c.getThresholdMode() == null ? 0 : c.getThresholdMode();
        int tAmt = c.getThresholdAmount() == null ? 0 : c.getThresholdAmount();
        String items = c.getItemsJson() == null ? "" : c.getItemsJson().trim();
        String groups = c.getGroupsJson() == null ? "" : c.getGroupsJson().trim();
        String prefix = c.getTemplateId() != null ? ("tpl:" + c.getTemplateId()) : "legacy";
        return prefix + ":" + type + ":" + face + ":" + pid + ":" + qty + ":" + tMode + ":" + tAmt + ":" + items + ":" + groups;
    }

    /**
     * 1.5.3 #5：按 cardId 行锁全卡礼券（id ASC FOR UPDATE，严守全局锁序 bar_member_card -> bar_member_coupon），
     * 按原充值签发的各款券张数，优先扣回原笔未用券；原笔有已核销/已作废时，从同卡未核销未过期同款券替代扣回；
     * 任一款可用张数不足则抛 MEMBER_TOPUP_COUPON_USED。
     */
    private List<BarMemberCouponDO> lockAndSelectCouponsForUndo(Long cardId, Long topupTxnId) {
        if (topupTxnId == null) {
            return List.of();
        }
        Long targetCardId = cardId;
        if (targetCardId == null) {
            List<BarMemberCouponDO> peek = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .select(BarMemberCouponDO::getCardId)
                    .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                    .last("LIMIT 1"));
            if (peek.isEmpty() || peek.get(0).getCardId() == null) {
                return List.of();
            }
            targetCardId = peek.get(0).getCardId();
        }
        List<BarMemberCouponDO> cardCoupons = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getCardId, targetCardId)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        java.util.Map<String, Integer> requiredByKey = new java.util.LinkedHashMap<>();
        for (BarMemberCouponDO r : cardCoupons) {
            if (topupTxnId.equals(r.getTopupTxnId())) {
                requiredByKey.merge(undoCouponGroupKey(r), 1, Integer::sum);
            }
        }
        if (requiredByKey.isEmpty()) {
            return List.of();
        }
        LocalDate today = bizDayService.today();
        List<BarMemberCouponDO> selected = new ArrayList<>();
        long totalMissing = 0;
        for (java.util.Map.Entry<String, Integer> entry : requiredByKey.entrySet()) {
            String groupKey = entry.getKey();
            int need = entry.getValue();
            List<BarMemberCouponDO> origUnused = new ArrayList<>();
            List<BarMemberCouponDO> subUnused = new ArrayList<>();
            for (BarMemberCouponDO c : cardCoupons) {
                if (!Integer.valueOf(BarMemberCouponDO.STATUS_UNUSED).equals(c.getStatus())) {
                    continue;
                }
                if (!groupKey.equals(undoCouponGroupKey(c))) {
                    continue;
                }
                if (topupTxnId.equals(c.getTopupTxnId())) {
                    origUnused.add(c);
                } else {
                    // 替代券严格要求未过期（防拿过期废券抵顶已核销有效券）
                    if (c.getExpireDate() == null || !c.getExpireDate().isBefore(today)) {
                        subUnused.add(c);
                    }
                }
            }
            // 替代券优先选同为充值赠券且后到期/最新签发的券
            subUnused.sort(java.util.Comparator
                    .comparing((BarMemberCouponDO c) -> Integer.valueOf(BarMemberCouponDO.ISSUE_MANUAL).equals(c.getIssueSource()) ? 1 : 0)
                    .thenComparing(BarMemberCouponDO::getExpireDate, java.util.Comparator.nullsFirst(java.util.Comparator.reverseOrder()))
                    .thenComparing(BarMemberCouponDO::getId, java.util.Comparator.reverseOrder()));
            int picked = 0;
            for (BarMemberCouponDO c : origUnused) {
                if (picked >= need) break;
                selected.add(c);
                picked++;
            }
            for (BarMemberCouponDO c : subUnused) {
                if (picked >= need) break;
                selected.add(c);
                picked++;
            }
            if (picked < need) {
                totalMissing += (need - picked);
            }
        }
        if (totalMissing > 0) {
            throw exception(MEMBER_TOPUP_COUPON_USED, totalMissing);
        }
        selected.sort(java.util.Comparator.comparing(BarMemberCouponDO::getId));
        return selected;
    }

    /** 撤回充值前校验并作废对应张数未用券（向后兼容 1 参签名） */
    public void validateAndVoidForUndoTopup(Long topupTxnId) {
        validateAndVoidForUndoTopup(null, topupTxnId);
    }

    /** 1.5.3 #5：撤回充值前校验并作废本笔或同卡同款替代未用券（同卡仍有足够未用同款券即允许撤销并扣回相应券） */
    public void validateAndVoidForUndoTopup(Long cardId, Long topupTxnId) {
        List<BarMemberCouponDO> toVoid = lockAndSelectCouponsForUndo(cardId, topupTxnId);
        if (toVoid.isEmpty()) {
            return;
        }
        List<Long> voidIds = toVoid.stream().map(BarMemberCouponDO::getId).toList();
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getId, voidIds)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_VOIDED)
                .set(BarMemberCouponDO::getVoidedByUndoTxnId, topupTxnId));
        // Helium P0-4：撤回充值作废未用模板券，按 templateId 升序回补模板已发库存
        java.util.Map<Long, Integer> releaseMap = new java.util.HashMap<>();
        for (BarMemberCouponDO r : toVoid) {
            if (r.getTemplateId() != null) {
                releaseMap.merge(r.getTemplateId(), 1, Integer::sum);
            }
        }
        templateService.releaseStock(releaseMap);
    }

    /** 1.0.0 Batch 2（Helium R2 P1）：扫码储值三阶段撤回 Step 1（向后兼容 1 参签名） */
    public void freezeForUndoTopup(Long topupTxnId) {
        freezeForUndoTopup(null, topupTxnId);
    }

    /** 1.5.3 #5：扫码储值三阶段撤回 Step 1——锁全卡券、支持同卡同款替代券校验并临时冻结（记录 voided_by_undo_txn_id 供 Step 3 / 解冻精确追溯） */
    public void freezeForUndoTopup(Long cardId, Long topupTxnId) {
        List<BarMemberCouponDO> toFreeze = lockAndSelectCouponsForUndo(cardId, topupTxnId);
        if (toFreeze.isEmpty()) {
            return;
        }
        List<Long> freezeIds = toFreeze.stream().map(BarMemberCouponDO::getId).toList();
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getId, freezeIds)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .set(BarMemberCouponDO::getVoidedByUndoTxnId, topupTxnId));
    }

    /** 1.0.0 Batch 2 + 1.5.3 #5（Helium/Carbon P0-1）：扫码储值三阶段撤回 Step 3——通道退款成功后仅正式作废已冻结券（两步点查消除 OR 扩锁，绝不误吞在途释放回 UNUSED 的原笔券） */
    public void finalizeVoidForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        List<BarMemberCouponDO> toVoid = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getVoidedByUndoTxnId, topupTxnId)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (toVoid.isEmpty()) {
            // 兼容 v1.5.2 升级前遗留在途冻结记录（voided_by_undo_txn_id IS NULL 且仅限 STATUS_UNDO_FROZEN）
            toVoid = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                    .isNull(BarMemberCouponDO::getVoidedByUndoTxnId)
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                    .orderByAsc(BarMemberCouponDO::getId)
                    .last("FOR UPDATE"));
        }
        if (toVoid.isEmpty()) {
            return;
        }
        List<Long> ids = toVoid.stream().map(BarMemberCouponDO::getId).toList();
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getId, ids)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_VOIDED)
                .set(BarMemberCouponDO::getVoidedByUndoTxnId, topupTxnId));
        java.util.Map<Long, Integer> releaseMap = new java.util.HashMap<>();
        for (BarMemberCouponDO r : toVoid) {
            if (r.getTemplateId() != null) {
                releaseMap.merge(r.getTemplateId(), 1, Integer::sum);
            }
        }
        templateService.releaseStock(releaseMap);
    }

    /** 1.0.0 Batch 2 + 1.5.3 #5（Helium/Carbon P0-1）：通道明确拒退时两步点查恢复冻结券（消除 OR 扩锁） */
    public void unfreezeForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        List<BarMemberCouponDO> frozen = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getVoidedByUndoTxnId, topupTxnId)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (frozen.isEmpty()) {
            frozen = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                    .isNull(BarMemberCouponDO::getVoidedByUndoTxnId)
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                    .orderByAsc(BarMemberCouponDO::getId)
                    .last("FOR UPDATE"));
        }
        if (frozen.isEmpty()) {
            return;
        }
        List<Long> ids = frozen.stream().map(BarMemberCouponDO::getId).toList();
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getId, ids)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getVoidedByUndoTxnId, null));
    }

    /** 0.9.2 #4 PM 1b + 1.0.10 2B：已核销商品券（含多品打包券）在桌台全部退品后，恢复券为可用状态 */
    public void releaseByVoidedItem(Long itemId) {
        if (itemId == null) {
            return;
        }
        int direct = couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedItemId, itemId)
                .isNull(BarMemberCouponDO::getUsedItemIdsJson)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getUsedOrderId, null)
                .set(BarMemberCouponDO::getUsedItemId, null)
                .set(BarMemberCouponDO::getUsedItemIdsJson, null)
                .set(BarMemberCouponDO::getUsedAt, null)
                .set(BarMemberCouponDO::getUsedBizDate, null)
                .set(BarMemberCouponDO::getUsedBy, null));
        if (direct > 0) return;
        BarOrderItemDO targetItem = itemMapper.selectById(itemId);
        if (targetItem == null || targetItem.getOrderId() == null) return;
        List<BarMemberCouponDO> orderCoupons = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedOrderId, targetItem.getOrderId())
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .isNotNull(BarMemberCouponDO::getUsedItemIdsJson)
                .last("FOR UPDATE"));
        for (BarMemberCouponDO c : orderCoupons) {
            List<Long> ids = cn.hutool.json.JSONUtil.toList(c.getUsedItemIdsJson(), Long.class);
            if (ids == null || !ids.contains(itemId)) continue;
            List<BarOrderItemDO> rows = itemMapper.selectBatchIds(ids);
            boolean allVoided = rows.size() == ids.size() && rows.stream().allMatch(r ->
                    (r.getVoidQuantity() == null ? 0 : r.getVoidQuantity()) >= (r.getQuantity() == null ? 0 : r.getQuantity()));
            if (allVoided) {
                couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                        .eq(BarMemberCouponDO::getId, c.getId())
                        .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                        .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                        .set(BarMemberCouponDO::getUsedOrderId, null)
                        .set(BarMemberCouponDO::getUsedItemId, null)
                        .set(BarMemberCouponDO::getUsedItemIdsJson, null)
                        .set(BarMemberCouponDO::getUsedAt, null)
                        .set(BarMemberCouponDO::getUsedBizDate, null)
                        .set(BarMemberCouponDO::getUsedBy, null));
            }
        }
    }

    /** 检查一个核销码是否是本店的系统商品券（不抛异常，供统一验券入口识别路由） */
    public boolean existsByCode(String rawCode) {
        String code = cleanCode(rawCode);
        if (code.isEmpty()) {
            return false;
        }
        return couponMapper.selectCount(BarMemberCouponDO::getCode, code) > 0;
    }

    /** 0.9.11 #6 & 1.0.10-rc2 P1-7：按已核销的商品明细编号反查 1K 系统商品券码（含 2B 多品打包券 used_item_ids_json 全部子项） */
    public java.util.Map<Long, String> codesByUsedItemIds(java.util.Collection<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Set<Long> targetSet = new java.util.HashSet<>(itemIds);
        java.util.Map<Long, String> out = new java.util.HashMap<>();
        List<BarMemberCouponDO> list = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getUsedItemId, targetSet));
        if (list != null) {
            for (BarMemberCouponDO c : list) {
                if (c.getUsedItemId() != null && c.getCode() != null) {
                    out.putIfAbsent(c.getUsedItemId(), c.getCode());
                }
            }
        }
        // 补查同订单下多品打包券 used_item_ids_json，确保第 2..N 项同样标「券」
        List<BarOrderItemDO> dbItems = itemMapper.selectBatchIds(targetSet);
        java.util.Set<Long> orderIds = new java.util.HashSet<>();
        for (BarOrderItemDO it : dbItems) {
            if (it != null && it.getOrderId() != null) orderIds.add(it.getOrderId());
        }
        if (!orderIds.isEmpty()) {
            List<BarMemberCouponDO> multiList = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getUsedOrderId, orderIds)
                    .isNotNull(BarMemberCouponDO::getUsedItemIdsJson));
            for (BarMemberCouponDO c : multiList) {
                if (c.getCode() == null || c.getUsedItemIdsJson() == null) continue;
                try {
                    List<Long> ids = cn.hutool.json.JSONUtil.toList(c.getUsedItemIdsJson(), Long.class);
                    if (ids != null) {
                        for (Long id : ids) {
                            if (id != null && targetSet.contains(id)) {
                                out.putIfAbsent(id, c.getCode());
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
        }
        return out;
    }

    /** 1.0.10-rc2 P1-8：按充值流水号精确查询本次充值获赠的可用券（非店主无全号时也能走 4A 弹窗） */
    /** 1.1.3 P1-5：按券码精确查询单张会员礼券（扫码/直输 1K 券码核销前拉取单品组/套餐信息用） */
    public List<BarMemberCouponDO> listByCode(String code) {
        if (code == null || code.isBlank()) return List.of();
        BarMemberCouponDO row = couponMapper.selectOne(BarMemberCouponDO::getCode, code.trim().toUpperCase());
        return row == null ? List.of() : List.of(row);
    }

    public List<BarMemberCouponDO> listByTopupTxnId(Long topupTxnId) {
        if (topupTxnId == null) {
            return List.of();
        }
        LocalDate today = bizDayService.today();
        return couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                        .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                        .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                        .orderByAsc(BarMemberCouponDO::getId))
                .stream()
                .filter(c -> c.getExpireDate() == null || !c.getExpireDate().isBefore(today))
                .toList();
    }

    /** 0.9.2 P0-8：必须输入完整 11 位会员手机号精确查询（严禁 4 位尾号枚举他人核销码） */
    public List<BarMemberCouponDO> listByPhone(String keyword, boolean onlyUnused) {
        String k = keyword == null ? "" : keyword.replaceAll("\\D", "").trim();
        if (!k.matches("^1\\d{10}$")) {
            return List.of();
        }
        LambdaQueryWrapperX<BarMemberCouponDO> qw = new LambdaQueryWrapperX<>();
        qw.eq(BarMemberCouponDO::getPhone, k)
                .orderByAsc(BarMemberCouponDO::getStatus)
                .orderByAsc(BarMemberCouponDO::getExpireDate)
                .orderByDesc(BarMemberCouponDO::getId);
        if (onlyUnused) {
            qw.eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED);
        } else {
            qw.notIn(BarMemberCouponDO::getStatus, List.of(BarMemberCouponDO.STATUS_VOIDED, BarMemberCouponDO.STATUS_UNDO_FROZEN));
        }
        List<BarMemberCouponDO> list = couponMapper.selectList(qw);
        if (!onlyUnused) {
            return list;
        }
        LocalDate today = bizDayService.today();
        return list.stream()
                .filter(c -> c.getExpireDate() == null || !c.getExpireDate().isBefore(today))
                .toList();
    }

    /** 核销一张系统商品券并自动以 ¥0 赠饮挂入本桌消费（向后兼容 3 参签名） */
    @Transactional(rollbackFor = Exception.class)
    public RedeemResult redeemToOrder(Long orderId, String rawCode, String requestId) {
        return redeemToOrder(orderId, rawCode, requestId, null);
    }

    /** 1.0.13 #5/#6：核销一张系统商品券（支持透传可选套餐换品选择 itemPicks） */
    @Transactional(rollbackFor = Exception.class)
    public RedeemResult redeemToOrder(Long orderId, String rawCode, String requestId, List<ItemComboPickReq> itemPicks) {
        BatchRedeemResult br = redeemBatchToOrder(orderId, List.of(rawCode), requestId, itemPicks);
        return br.items().get(0);
    }

    /**
     * 1.0.13 #5/#6/#10（Helium 闭门会定稿）：单事务原子批量核销 1~20 张系统商品券：
     * - 严格锁序：bar_order(FOR UPDATE) -> bar_shift -> bar_member_coupon(id ASC FOR UPDATE)，与 undoTopup 零环路；
     * - 每张券独立调 placeOrderForCoupon(skipAutoPromo=true) 防止先原价落单误挂 0 元自动折扣，且独立生成明细行一对一绑定 usedItemId（保留单张退券能力）；
     * - 支持 itemPicks(itemIndex + productId 双校验) 透传可选套餐换品选择（由 BarComboService 强校验候选池防抓包篡改）；
     * - 任一券或任一子品估清/下架，整事务原子回滚，零部分吞券。
     */
    @Transactional(rollbackFor = Exception.class)
    public BatchRedeemResult redeemBatchToOrder(Long orderId, List<String> rawCodes, String requestId, List<ItemComboPickReq> itemPicks) {
        return redeemBatchToOrder(orderId, rawCodes, requestId, itemPicks, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public BatchRedeemResult redeemBatchToOrder(Long orderId, List<String> rawCodes, String requestId,
                                                List<ItemComboPickReq> itemPicks, List<GroupPickReq> groupPicks) {
        moduleService.require(BarModules.MEMBER);
        List<String> codes = rawCodes == null ? List.of() : rawCodes.stream()
                .map(BarMemberCouponService::cleanCode)
                .filter(c -> c.length() >= 4)
                .distinct()
                .toList();
        if (codes.isEmpty()) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        if (codes.size() > 20) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次最多批量核销 20 张商品券");
        }
        // Helium B5：统一按 sitId 组 id ASC 锁齐拼台全部订单，在持班次锁前完成，杜绝 O2 -> shift -> O1 AB-BA 死锁
        BarOrderDO order = orderId == null ? null : minSpendService.lockOrderWithSit(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        shiftLock.hold("商品券核销");

        // 1) 查出候选券 IDs 后严格按 id ASC 加 FOR UPDATE，杜绝并发 AB-BA 死锁
        List<BarMemberCouponDO> found = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getCode, codes));
        if (found.size() != codes.size()) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        List<Long> sortedIds = found.stream().map(BarMemberCouponDO::getId).sorted().toList();
        List<BarMemberCouponDO> lockedCoupons = new ArrayList<>(sortedIds.size());
        for (Long cid : sortedIds) {
            BarMemberCouponDO c = couponMapper.selectOne(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getId, cid).last("FOR UPDATE"));
            if (c == null) {
                throw exception(MEMBER_COUPON_NOT_EXISTS);
            }
            lockedCoupons.add(c);
        }
        // 锁完在内存按最早到期优先排序
        lockedCoupons.sort(java.util.Comparator
                .comparing(BarMemberCouponDO::getExpireDate, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(BarMemberCouponDO::getValidFrom, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(BarMemberCouponDO::getId));

        // 建立 itemIndex + productId 换品选择索引，提前为每张券解析计划落单的 PlaceItems（同时用于幂等指纹核对与全局 sku_id ASC 预锁）
        java.util.Map<String, List<BarComboService.ComboPickGroupReq>> pickByIdxProd = new java.util.HashMap<>();
        java.util.Map<Long, List<BarComboService.ComboPickGroupReq>> pickByProdFallback = new java.util.HashMap<>();
        if (itemPicks != null) {
            for (ItemComboPickReq pr : itemPicks) {
                if (pr == null || pr.getProductId() == null || pr.getComboPicks() == null || pr.getComboPicks().isEmpty()) {
                    continue;
                }
                if (pr.getItemIndex() != null) {
                    pickByIdxProd.put(pr.getItemIndex() + ":" + pr.getProductId(), pr.getComboPicks());
                }
                pickByProdFallback.putIfAbsent(pr.getProductId(), pr.getComboPicks());
            }
        }
        // 1.1.3 #12：建立单品自选组选择索引（groupIndex -> productIds）
        java.util.Map<Integer, List<Long>> groupPickByIdx = new java.util.HashMap<>();
        if (groupPicks != null) {
            for (GroupPickReq gp : groupPicks) {
                if (gp == null || gp.getGroupIndex() == null || gp.getProductIds() == null) continue;
                groupPickByIdx.put(gp.getGroupIndex(), gp.getProductIds().stream().filter(java.util.Objects::nonNull).distinct().toList());
            }
        }
        // Helium Red-Team P1-6：多张券批量核销若含单品组，必须属于同一模板且单品组一致，防 groupIndex 跨模板串位
        if (lockedCoupons.size() > 1) {
            boolean anyHasGroups = lockedCoupons.stream().anyMatch(c -> !BarCouponTemplateService.parseGroups(c.getGroupsJson()).isEmpty());
            if (anyHasGroups) {
                Long firstTpl = lockedCoupons.get(0).getTemplateId();
                String firstGroupsJson = lockedCoupons.get(0).getGroupsJson() == null ? "" : lockedCoupons.get(0).getGroupsJson();
                for (BarMemberCouponDO c : lockedCoupons) {
                    String gj = c.getGroupsJson() == null ? "" : c.getGroupsJson();
                    if (!java.util.Objects.equals(firstTpl, c.getTemplateId()) || !firstGroupsJson.equals(gj)) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                                .invalidParamException("不同单品组规则的商品券请分开核销");
                    }
                }
            }
        }
        List<List<BarOrderService.PlaceItem>> plannedList = new ArrayList<>(lockedCoupons.size());
        for (BarMemberCouponDO coupon : lockedCoupons) {
            List<BarCouponTemplateService.TemplateGroup> itemGroups = BarCouponTemplateService.parseGroups(coupon.getGroupsJson());
            List<BarCouponTemplateService.TemplateItem> bundleItems = BarCouponTemplateService.parseItems(
                    coupon.getItemsJson(),
                    itemGroups.isEmpty() ? coupon.getProductId() : null,
                    coupon.getProductName(),
                    coupon.getQuantity());
            List<BarOrderService.PlaceItem> placeItems = new ArrayList<>(bundleItems.size() + itemGroups.size());
            for (int biIdx = 0; biIdx < bundleItems.size(); biIdx++) {
                BarCouponTemplateService.TemplateItem bi = bundleItems.get(biIdx);
                BarOrderService.PlaceItem pi = new BarOrderService.PlaceItem();
                pi.setProductId(bi.productId());
                pi.setQuantity(Math.max(1, bi.quantity()));
                List<Long> couponRecipeIds = recipeService.defaultOrFallbackOptionIds(bi.productId());
                if (!couponRecipeIds.isEmpty()) {
                    pi.setRecipeOptionIds(couponRecipeIds);
                }
                List<BarComboService.ComboPickGroupReq> chosenCombo = pickByIdxProd.get(biIdx + ":" + bi.productId());
                if (chosenCombo == null) {
                    chosenCombo = pickByProdFallback.get(bi.productId());
                }
                if (chosenCombo != null && !chosenCombo.isEmpty()) {
                    pi.setComboPicks(chosenCombo);
                }
                placeItems.add(pi);
            }
            // 1.1.3 #12（3A）：严格校验每个单品自选组已选满 pickQty 种且均在候选池内
            for (int gIdx = 0; gIdx < itemGroups.size(); gIdx++) {
                BarCouponTemplateService.TemplateGroup grp = itemGroups.get(gIdx);
                List<Long> pickedPids = groupPickByIdx.get(gIdx);
                if (pickedPids == null || pickedPids.size() != grp.pickQty()) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException("请为单品组「" + grp.name() + "」选择 " + grp.pickQty() + " 种商品");
                }
                java.util.Map<Long, BarCouponTemplateService.TemplateItem> allowedByPid = new java.util.HashMap<>();
                for (BarCouponTemplateService.TemplateItem opt : grp.items()) {
                    allowedByPid.put(opt.productId(), opt);
                }
                for (Long pid : pickedPids) {
                    BarCouponTemplateService.TemplateItem opt = allowedByPid.get(pid);
                    if (opt == null) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                                .invalidParamException("所选商品不在单品组「" + grp.name() + "」可选范围内");
                    }
                    BarOrderService.PlaceItem pi = new BarOrderService.PlaceItem();
                    pi.setProductId(opt.productId());
                    pi.setQuantity(Math.max(1, opt.quantity()));
                    List<Long> couponRecipeIds = recipeService.defaultOrFallbackOptionIds(opt.productId());
                    if (!couponRecipeIds.isEmpty()) {
                        pi.setRecipeOptionIds(couponRecipeIds);
                    }
                    placeItems.add(pi);
                }
            }
            if (placeItems.isEmpty()) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            plannedList.add(placeItems);
        }

        // 1.1.2 #7：同一次验券操作将所有券的 PlaceItem 扁平合并入单个 BarOrderBatchDO（操作一次验券生成一次订单，同时保留每张券 1:1 usedItemId 绑定与单张退券能力）
        List<BarOrderService.PlaceItem> allPlaceItems = new ArrayList<>();
        int[] sliceOffsets = new int[lockedCoupons.size()];
        int[] sliceCounts = new int[lockedCoupons.size()];
        for (int i = 0; i < plannedList.size(); i++) {
            sliceOffsets[i] = allPlaceItems.size();
            List<BarOrderService.PlaceItem> one = plannedList.get(i);
            sliceCounts[i] = one.size();
            allPlaceItems.addAll(one);
        }

        // 1.0.13-rc2 P1-1 & 1.1.2 #7：单批次幂等重放判定（ridBase:b），阻断换券双核销与改 itemPicks 静默吞参
        String ridBase = (requestId == null || requestId.isBlank()) ? null
                : cn.hutool.crypto.digest.DigestUtil.sha256Hex(requestId.trim()).substring(0, 20);
        String singleBatchRid = ridBase == null ? null : (ridBase + ":b");
        if (singleBatchRid != null) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO existedBatch = batchMapper.selectOne(
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getRequestId, singleBatchRid);
            if (existedBatch != null) {
                if (!orderId.equals(existedBatch.getOrderId())
                        || !orderService.matchesCouponPlaceBatch(existedBatch, order, allPlaceItems)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                List<RedeemResult> replayed = new ArrayList<>(lockedCoupons.size());
                for (BarMemberCouponDO c : lockedCoupons) {
                    if (!Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(c.getStatus())
                            || !orderId.equals(c.getUsedOrderId())
                            || c.getUsedItemId() == null) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    BarOrderItemDO usedItem = itemMapper.selectById(c.getUsedItemId());
                    if (usedItem == null || !existedBatch.getId().equals(usedItem.getBatchId())) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    replayed.add(new RedeemResult(c.getId(), c.getUsedItemId(), c.getProductId(),
                            c.getProductName(), c.getQuantity() == null ? 1 : c.getQuantity(), c.getCode()));
                }
                return new BatchRedeemResult(replayed.size(), replayed);
            }
        }

        LocalDate today = bizDayService.today();
        LocalDateTime now = LocalDateTime.now();
        java.util.Map<String, Integer> batchCountByKey = new java.util.HashMap<>();
        for (BarMemberCouponDO coupon : lockedCoupons) {
            if (Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(coupon.getStatus())) {
                throw exception(MEMBER_COUPON_USED);
            }
            if (Integer.valueOf(BarMemberCouponDO.STATUS_VOIDED).equals(coupon.getStatus())
                    || Integer.valueOf(BarMemberCouponDO.STATUS_UNDO_FROZEN).equals(coupon.getStatus())) {
                throw exception(MEMBER_COUPON_VOIDED);
            }
            if (coupon.getValidFrom() != null && now.isBefore(coupon.getValidFrom())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该礼券尚未到生效时间");
            }
            if (coupon.getExpireDate() != null && coupon.getExpireDate().isBefore(today)) {
                throw exception(MEMBER_COUPON_EXPIRED);
            }
            if (Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(coupon.getCouponType())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该券为代金券，请在结账页使用「核销代金券」抵扣（不计实收）");
            }
            String limitKey = coupon.getTemplateId() != null ? ("tpl:" + coupon.getTemplateId()) : ("val:" + (coupon.getFaceValue() == null ? 0 : coupon.getFaceValue()));
            int nextBatchCnt = batchCountByKey.merge(limitKey, 1, Integer::sum);
            validateTemplateRules(order, coupon, "cashier", BarCouponTemplateDO.TYPE_PRODUCT, nextBatchCnt);
        }

        // 1.0.13-rc2 P2-2：多张跨 SKU 商品券进入落单前，按全局 sku_id ASC 一次性预锁全部 bar_sku_soldout 行防 AB-BA 死锁
        prelockCouponSoldoutSkusAsc(plannedList);

        String batchRemark = lockedCoupons.size() == 1
                ? ("商品券核销 " + lockedCoupons.get(0).getCode())
                : ("商品券核销 ×" + lockedCoupons.size() + "张");
        Long batchId = orderService.placeOrderForCoupon(orderId, allPlaceItems, batchRemark, singleBatchRid);
        List<BarOrderItemDO> allPlaced = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getBatchId, batchId)
                .in(BarOrderItemDO::getKind, List.of(BarOrderItemDO.KIND_NORMAL, BarOrderItemDO.KIND_SET))
                .orderByAsc(BarOrderItemDO::getId));
        if (allPlaced.size() != allPlaceItems.size()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }

        List<RedeemResult> results = new ArrayList<>(lockedCoupons.size());
        for (int i = 0; i < lockedCoupons.size(); i++) {
            BarMemberCouponDO coupon = lockedCoupons.get(i);
            List<BarOrderItemDO> placedList = allPlaced.subList(sliceOffsets[i], sliceOffsets[i] + sliceCounts[i]);
            for (BarOrderItemDO pItem : placedList) {
                adjustService.giftItemByCoupon(pItem.getId(), pItem.getQuantity(), "商品券核销：" + coupon.getCode());
            }
            BarOrderItemDO firstPlaced = placedList.get(0);
            String usedItemIdsJson = placedList.size() > 1
                    ? cn.hutool.json.JSONUtil.toJsonStr(placedList.stream().map(BarOrderItemDO::getId).toList())
                    : null;
            int totalQty = placedList.stream().mapToInt(x -> x.getQuantity() == null ? 1 : x.getQuantity()).sum();
            String summaryName = placedList.size() == 1 ? firstPlaced.getProductName()
                    : placedList.stream().map(BarOrderItemDO::getProductName).collect(java.util.stream.Collectors.joining(" + "));

            int updated = couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getId, coupon.getId())
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                    .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                    .set(BarMemberCouponDO::getUsedOrderId, firstPlaced.getOrderId())
                    .set(BarMemberCouponDO::getUsedItemId, firstPlaced.getId())
                    .set(BarMemberCouponDO::getUsedItemIdsJson, usedItemIdsJson)
                    .set(BarMemberCouponDO::getUsedAt, LocalDateTime.now())
                    .set(BarMemberCouponDO::getUsedBizDate, today)
                    .set(BarMemberCouponDO::getUsedBy, SecurityFrameworkUtils.getLoginUserId()));
            if (updated != 1) {
                throw exception(MEMBER_COUPON_USED);
            }
            results.add(new RedeemResult(coupon.getId(), firstPlaced.getId(), firstPlaced.getProductId(), summaryName, totalQty, coupon.getCode()));
        }
        if (!lockedCoupons.isEmpty()) {
            String ph = lockedCoupons.get(0).getPhone();
            if (ph != null && ph.matches("1\\d{10}")) {
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_VOUCHER_REDEEM, ph,
                        "您已核销 " + results.size() + " 张商品礼券，已为您安排出品。", orderId);
            }
            // 1.3.0 Slice 6A（红队加固 Helium P1-4 + Carbon P2-2）：事件级防重键支持撤券恢复再核，并逐条打印每张商品券明细
            Long firstCid = lockedCoupons.get(0).getId();
            String eventSuffix = (requestId != null && !requestId.isBlank())
                    ? cn.hutool.crypto.digest.DigestUtil.sha256Hex(requestId.trim()).substring(0, 12)
                    : (orderId + "_" + System.currentTimeMillis());
            List<cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine> vLines = results.stream()
                    .map(r -> new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                            cn.hutool.core.util.StrUtil.blankToDefault(r.productName(), "系统商品券"),
                            "券码：" + BarPrinterService.maskCode(r.code()),
                            "x" + Math.max(1, r.quantity()),
                            ""))
                    .toList();
            printerService.dispatchVerifyLinesAfterCommit(order, firstCid, "mcoupon:" + firstCid + ":" + eventSuffix,
                    "商品礼券核销", vLines, 0L);
        }
        return new BatchRedeemResult(results.size(), results);
    }

    /**
     * 1.0.6 #6 核销单张会员代金券（向后兼容 3 参签名）
     */
    @Transactional(rollbackFor = Exception.class)
    public VoucherRedeemResult redeemVoucherToOrder(Long orderId, String rawCode, String channel) {
        VoucherBatchRedeemResult br = redeemVoucherBatchToOrder(orderId, List.of(rawCode), channel, true);
        VoucherRedeemResult first = br.items().get(0);
        return new VoucherRedeemResult(first.couponId(), first.code(), first.name(), first.faceValue(),
                first.actualDiscount(), br.autoSettled(), br.keptOpenSettled());
    }

    /**
     * 1.0.13 #10（Helium 闭门会定稿）：单事务原子批量核销 1~20 张门店代金券（纯优惠抵扣，绝不计入实收！）
     * - 严格锁序：bar_order(FOR UPDATE) -> pendingPay 检 -> bar_shift -> bar_member_coupon(id ASC FOR UPDATE)；
     * - 锁完按 expireDate ASC NULLS LAST, validFrom ASC, id ASC 优先核销最快过期券；
     * - 严禁把 actualOff == 0 的多余代金券白烧为 USED；若总面值超出实际抵扣额且 !confirmOverflow 则明确报错拦截；
     * - 整批结束统一调用一次 voucherFit.fit(order) + payService.requireBucketInvariants(order)。
     */
    @Transactional(rollbackFor = Exception.class)
    public VoucherBatchRedeemResult redeemVoucherBatchToOrder(Long orderId, List<String> rawCodes, String channel, boolean confirmOverflow) {
        moduleService.require(BarModules.MEMBER);
        List<String> codes = rawCodes == null ? List.of() : rawCodes.stream()
                .map(BarMemberCouponService::cleanCode)
                .filter(c -> c.length() >= 4)
                .distinct()
                .toList();
        if (codes.isEmpty()) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        if (codes.size() > 20) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次最多批量抵扣 20 张代金券");
        }
        BarOrderDO order = orderId == null ? null : minSpendService.lockOrderWithSit(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        // 1.4.0 #4（Carbon P1-1）：存在待审批退品/换品/超额赠送时严禁核销代金券（防抵清触发自动结账/清台致审批死锁）
        voidApprovalService.requireNoPending(order.getId());
        // Helium P0-3：存在未完成扫码待付单时严禁核销代金券改动应收
        long pendingPay = paymentMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO::getOrderId, order.getId())
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.STATUS_PENDING));
        if (pendingPay > 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前有扫码待付单，请先确认到账或取消待付后再操作代金券");
        }
        shiftLock.hold("代金券核销");

        List<BarMemberCouponDO> found = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getCode, codes));
        if (found.size() != codes.size()) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        List<Long> sortedIds = found.stream().map(BarMemberCouponDO::getId).sorted().toList();
        List<BarMemberCouponDO> lockedCoupons = new ArrayList<>(sortedIds.size());
        for (Long cid : sortedIds) {
            BarMemberCouponDO c = couponMapper.selectOne(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getId, cid).last("FOR UPDATE"));
            if (c == null) {
                throw exception(MEMBER_COUPON_NOT_EXISTS);
            }
            lockedCoupons.add(c);
        }
        lockedCoupons.sort(java.util.Comparator
                .comparing(BarMemberCouponDO::getExpireDate, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(BarMemberCouponDO::getValidFrom, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(BarMemberCouponDO::getId));

        LocalDate today = bizDayService.today();
        LocalDateTime now = LocalDateTime.now();
        BarPayService.Quote q = payService.quote(order);
        // Helium P0-2：代金券门槛与可抵上限按自动抹零前单点应付校验，核销后再由 syncAutoWipeInTx 重算剩余抹零
        int preAutoWipe = Math.max(0, q.getAutoWipeOff());
        int normalBeforeVoucher = Math.max(0, q.getPayable() + preAutoWipe - q.getMinDiff() - q.getGrouponAmount() + q.getVoucherOff());
        int remainNormalDue = Math.max(0, q.getNormalDue() + preAutoWipe - q.getMinDiff());
        int remainRawNormal = Math.max(0, q.getPayable() + preAutoWipe - q.getMinDiff() - q.getGrouponAmount());
        if (Math.min(remainNormalDue, remainRawNormal) <= 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前非团购待付金额为 ¥0，无需核销代金券");
        }

        // 先做全批规则与每桌限额预检（尚未写 DB，确保 usedOnOrder + batchSeq 精确无双计）
        java.util.Map<String, Integer> preBatchCountByKey = new java.util.HashMap<>();
        for (BarMemberCouponDO coupon : lockedCoupons) {
            if (!Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(coupon.getCouponType())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该券为商品券，请使用商品券核销入口");
            }
            if (Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(coupon.getStatus())) {
                throw exception(MEMBER_COUPON_USED);
            }
            if (Integer.valueOf(BarMemberCouponDO.STATUS_VOIDED).equals(coupon.getStatus())
                    || Integer.valueOf(BarMemberCouponDO.STATUS_UNDO_FROZEN).equals(coupon.getStatus())) {
                throw exception(MEMBER_COUPON_VOIDED);
            }
            if (coupon.getValidFrom() != null && now.isBefore(coupon.getValidFrom())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该代金券尚未到生效时间");
            }
            if (coupon.getExpireDate() != null && coupon.getExpireDate().isBefore(today)) {
                throw exception(MEMBER_COUPON_EXPIRED);
            }
            String limitKey = coupon.getTemplateId() != null ? ("tpl:" + coupon.getTemplateId()) : ("val:" + (coupon.getFaceValue() == null ? 0 : coupon.getFaceValue()));
            int preSeq = preBatchCountByKey.merge(limitKey, 1, Integer::sum);
            validateTemplateRules(order, coupon, channel, BarCouponTemplateDO.TYPE_VOUCHER, preSeq);
        }

        // 1.5.3 #4：在标 settled_mark 之前采集本次代金券实际覆盖的未结批次 ID 列表，供各批次独立展示各自结算方式
        List<Long> coveredBatchIds = collectUnsettledNormalBatchIds(order.getId());
        String coveredBatchIdsJson = coveredBatchIds.isEmpty() ? null : cn.hutool.json.JSONUtil.toJsonStr(coveredBatchIds);

        java.util.Map<String, Integer> batchCountByKey = new java.util.HashMap<>();
        java.util.Map<String, Long> baseUsedByKey = new java.util.HashMap<>();
        List<VoucherRedeemResult> results = new ArrayList<>(lockedCoupons.size());
        int totalFace = 0;
        int totalActual = 0;

        for (BarMemberCouponDO coupon : lockedCoupons) {
            String limitKey = coupon.getTemplateId() != null ? ("tpl:" + coupon.getTemplateId()) : ("val:" + (coupon.getFaceValue() == null ? 0 : coupon.getFaceValue()));
            int batchSeq = batchCountByKey.merge(limitKey, 1, Integer::sum);

            long baseUsed = baseUsedByKey.computeIfAbsent(limitKey, k -> {
                LambdaQueryWrapperX<BarMemberCouponDO> tplUsedQ = new LambdaQueryWrapperX<BarMemberCouponDO>()
                        .eq(BarMemberCouponDO::getUsedOrderId, order.getId())
                        .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                        .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED);
                if (coupon.getTemplateId() != null) {
                    tplUsedQ.eq(BarMemberCouponDO::getTemplateId, coupon.getTemplateId());
                } else {
                    tplUsedQ.isNull(BarMemberCouponDO::getTemplateId)
                            .eq(BarMemberCouponDO::getFaceValue, coupon.getFaceValue() == null ? 0 : coupon.getFaceValue());
                }
                return couponMapper.selectCount(tplUsedQ);
            });
            long usedSoFar = baseUsed + (batchSeq - 1);
            int thMode = coupon.getThresholdMode() == null ? 0 : coupon.getThresholdMode();
            int thAmt = coupon.getThresholdAmount() == null ? 0 : coupon.getThresholdAmount();
            if (thMode == BarCouponTemplateDO.THRESHOLD_FULL && thAmt > 0) {
                if (normalBeforeVoucher < thAmt) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("应付金额未满 ¥" + yuanStr(thAmt) + "，暂不可用该代金券");
                }
                if (usedSoFar >= 1) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该满减代金券每单限用 1 张");
                }
            } else if (thMode == BarCouponTemplateDO.THRESHOLD_EVERY_FULL && thAmt > 0) {
                int allowedCnt = normalBeforeVoucher / thAmt;
                if (allowedCnt <= usedSoFar) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前应付金额每满 ¥" + yuanStr(thAmt) + " 用 1 张，最多还可用 " + Math.max(0, allowedCnt - baseUsed) + " 张");
                }
            }
            int face = coupon.getFaceValue() == null ? 0 : coupon.getFaceValue();
            int availCap = Math.min(remainNormalDue, remainRawNormal);
            int actualOff = Math.min(face, availCap);
            if (actualOff <= 0) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("本单仅需抵扣 " + results.size() + " 张即可归零，请减少核销张数（不浪费多余券）");
            }
            remainNormalDue -= actualOff;
            remainRawNormal -= actualOff;
            totalFace += face;
            totalActual += actualOff;

            int updated = couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                    .eq(BarMemberCouponDO::getId, coupon.getId())
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                    .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                    .set(BarMemberCouponDO::getUsedOrderId, order.getId())
                    .set(BarMemberCouponDO::getUsedBatchIdsJson, coveredBatchIdsJson)
                    .set(BarMemberCouponDO::getUsedDiscountAmount, actualOff)
                    .set(BarMemberCouponDO::getUsedAt, now)
                    .set(BarMemberCouponDO::getUsedBizDate, today)
                    .set(BarMemberCouponDO::getUsedBy, SecurityFrameworkUtils.getLoginUserId()));
            if (updated != 1) {
                throw exception(MEMBER_COUPON_USED);
            }
            results.add(new VoucherRedeemResult(coupon.getId(), coupon.getCode(), coupon.getProductName(), face, actualOff, coveredBatchIds));
        }

        if (totalFace > totalActual && !confirmOverflow) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("本次代金券总面值 ¥" + yuanStr(totalFace) + " 超出本单可抵金额 ¥" + yuanStr(totalActual) + "（不找零），请确认后再抵扣");
        }
        int curVoucherOff = order.getVoucherDiscountAmount() == null ? 0 : order.getVoucherDiscountAmount();
        int nextVoucherOff = curVoucherOff + totalActual;
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getVoucherDiscountAmount, nextVoucherOff));
        order.setVoucherDiscountAmount(nextVoucherOff);
        voucherFit.fit(order);
        payService.syncAutoWipeInTx(order);
        payService.requireBucketInvariants(order);
        // 1.5.0 #8（K1 + P0-4 + P1-1 + P1-2）：在 voucherFit.fit + syncAutoWipeInTx 之后重算 quote(order)；
        // 仅当开启「付款后自动清台」或吧台直点/离桌单时调用 payService.close(...) 自动结清；
        // 关自动清台且占物理桌时保持 STATUS_OPEN 留桌，将当前有效非取消批次标 settled_mark=1 并释放换品待补差与先付挂起批次，
        // 返回 autoSettled=false, keptOpenSettled=true（编辑桌台不报错、返回点单加新酒仍在同一主单下、旧验券不消失）；
        // 短信与验券票据统一下移至状态更新之后派发（均经事务 AFTER_COMMIT 异步执行，防回滚误发）
        boolean autoSettled = false;
        boolean keptOpenSettled = false;
        BarPayService.Quote afterQ = payService.quote(order);
        if (afterQ.getRemaining() == 0
                && afterQ.getNormalDue() >= 0
                && afterQ.getSetDue() == 0) {
            boolean autoClear = shopSettingService.autoClearAfterPay();
            if (autoClear || order.isQuickOrder() || order.getOpenKey() == null) {
                payService.close(order, autoClear || order.isQuickOrder());
                autoSettled = true;
            } else {
                // 1.5.0 Slice 1（Helium P1-1 + Carbon P0-2）：留桌态释放待补差传 markPaid=false，不伪造单品 paid_mark=true
                payService.releasePendingSwapItems(order, false);
                payService.releasePrepayBatches(order);
                batchMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getOrderId, order.getId())
                        .and(w -> w.isNull(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getPrepayCanceled)
                                .or().eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getPrepayCanceled, false))
                        .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getSettledMark, true));
                keptOpenSettled = true;
            }
        }
        if (!lockedCoupons.isEmpty()) {
            String ph = lockedCoupons.get(0).getPhone();
            if (ph != null && ph.matches("1\\d{10}")) {
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_VOUCHER_REDEEM, ph,
                        "您已核销 " + results.size() + " 张代金券，实抵 ¥" + yuanStr(totalActual) + "。", orderId);
            }
            // 1.3.0 Slice 6A（红队加固 Helium P1-4 + Carbon P2-2）：事件级防重键支持撤券恢复再核，并逐条打印每张代金券明细
            Long firstCid = lockedCoupons.get(0).getId();
            String eventSuffix = orderId + "_" + System.currentTimeMillis();
            List<cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine> vLines = results.stream()
                    .map(r -> new cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver.TicketLine(
                            cn.hutool.core.util.StrUtil.blankToDefault(r.name(), "门店代金券"),
                            "券码：" + BarPrinterService.maskCode(r.code()),
                            "x1",
                            cn.iocoder.yudao.module.bar.service.printer.BarTicketFormatter.yuan(r.actualDiscount())))
                    .toList();
            printerService.dispatchVerifyLinesAfterCommit(order, firstCid, "mvoucher:" + firstCid + ":" + eventSuffix,
                    "代金券核销", vLines, totalActual);
        }
        return new VoucherBatchRedeemResult(results.size(), totalFace, totalActual, results, autoSettled, keptOpenSettled);
    }

    /** 1.0.6 #6 撤销已核销的代金券（需退款权或店主；恢复券可用并扣回订单优惠额） */
    @Transactional(rollbackFor = Exception.class)
    public void unredeemVoucher(Long orderId, Long couponId) {
        moduleService.requireMemberReadOrSpend();
        permService.requireRefund();
        BarOrderDO order = orderId == null ? null : minSpendService.lockOrderWithSit(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        long pendingPay = paymentMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO::getOrderId, order.getId())
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.STATUS_PENDING));
        if (pendingPay > 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前有扫码待付单，请先确认到账或取消待付后再操作代金券");
        }
        shiftLock.hold("撤销代金券");
        BarMemberCouponDO coupon = couponId == null ? null : couponMapper.selectOne(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getId, couponId).last("FOR UPDATE"));
        if (coupon == null || !order.getId().equals(coupon.getUsedOrderId())
                || !Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(coupon.getStatus())
                || !Integer.valueOf(BarCouponTemplateDO.TYPE_VOUCHER).equals(coupon.getCouponType())) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        int off = coupon.getUsedDiscountAmount() == null ? 0 : coupon.getUsedDiscountAmount();
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getId, coupon.getId())
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getUsedOrderId, null)
                .set(BarMemberCouponDO::getUsedBatchIdsJson, null)
                .set(BarMemberCouponDO::getUsedDiscountAmount, 0)
                .set(BarMemberCouponDO::getUsedAt, null)
                .set(BarMemberCouponDO::getUsedBizDate, null)
                .set(BarMemberCouponDO::getUsedBy, null));
        int cur = order.getVoucherDiscountAmount() == null ? 0 : order.getVoucherDiscountAmount();
        int next = Math.max(0, cur - off);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getVoucherDiscountAmount, next));
        order.setVoucherDiscountAmount(next);
        voucherFit.fit(order);
        payService.syncAutoWipeInTx(order);
        // 1.5.0 #8（P1-2 + Helium P1-1 + Carbon P0-2）：撤券导致整单重新产生欠款时（含复台在桌单），经唯一收口 reconcileOpenSettledMarksInTx
        // 基于真实有效收款（activeMarkedItemIds）与团购核销复位无真实收款支撑的批次 settled_mark 与虚标 paid_mark
        payService.reconcileOpenSettledMarksInTx(order, true);
    }

    /** Carbon P0-1：撤台 / 取消先付自动撤台 / 原位全退冲回时，原子释放本单已核销的门店代金券并清零 voucherDiscountAmount，防吞券锁撤充 */
    public void releaseVouchersOfOrder(Long orderId) {
        if (orderId == null) {
            return;
        }
        List<BarMemberCouponDO> used = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedOrderId, orderId)
                .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (!used.isEmpty()) {
            List<Long> ids = used.stream().map(BarMemberCouponDO::getId).toList();
            couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getId, ids)
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                    .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                    .set(BarMemberCouponDO::getUsedOrderId, null)
                    .set(BarMemberCouponDO::getUsedBatchIdsJson, null)
                    .set(BarMemberCouponDO::getUsedDiscountAmount, 0)
                    .set(BarMemberCouponDO::getUsedAt, null)
                    .set(BarMemberCouponDO::getUsedBizDate, null)
                    .set(BarMemberCouponDO::getUsedBy, null));
        }
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getVoucherDiscountAmount, 0));
    }

    /** Carbon P1-1：退品/改优惠后重验本单已核销代金券门槛与可抵上限，失格或溢出时自动退回对应券并同步 voucherDiscountAmount，返回抵扣额是否发生缩减 */
    public boolean recheckVouchersAfterChange(BarOrderDO order) {
        if (order == null || order.getId() == null) {
            return false;
        }
        int prevVoucherOff = order.getVoucherDiscountAmount() == null ? 0 : order.getVoucherDiscountAmount();
        if (prevVoucherOff <= 0) {
            return false;
        }
        List<BarMemberCouponDO> used = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedOrderId, order.getId())
                .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (used.isEmpty()) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, order.getId())
                    .set(BarOrderDO::getVoucherDiscountAmount, 0));
            order.setVoucherDiscountAmount(0);
            return true;
        }
        BarPayService.Quote q = payService.quote(order);
        // Helium P0-2：代金券门槛按自动抹零前单点应付校验，避免旧 autoWipeOff 误撤有效满减代金券
        int normalBeforeVoucher = Math.max(0, q.getPayable() + Math.max(0, q.getAutoWipeOff()) - q.getMinDiff() - q.getGrouponAmount() + q.getVoucherOff());
        int remainNormal = normalBeforeVoucher;
        java.util.Map<Long, Integer> keptByTpl = new java.util.HashMap<>();
        int totalKeptOff = 0;
        for (BarMemberCouponDO c : used) {
            int thMode = c.getThresholdMode() == null ? 0 : c.getThresholdMode();
            int thAmt = c.getThresholdAmount() == null ? 0 : c.getThresholdAmount();
            Long tplKey = c.getTemplateId() == null ? -1L : c.getTemplateId();
            int already = keptByTpl.getOrDefault(tplKey, 0);
            boolean qualified = true;
            if (thMode == BarCouponTemplateDO.THRESHOLD_FULL && thAmt > 0) {
                qualified = normalBeforeVoucher >= thAmt && already < 1;
            } else if (thMode == BarCouponTemplateDO.THRESHOLD_EVERY_FULL && thAmt > 0) {
                qualified = (normalBeforeVoucher / thAmt) > already;
            }
            int face = c.getFaceValue() == null ? 0 : c.getFaceValue();
            // 1.5.0 #8（P0-1 只缩不扩硬锁）：严禁将核销时已作废的溢出面值在后续加酒/微调时重新吃进新酒
            int cap = c.getUsedDiscountAmount() != null && c.getUsedDiscountAmount() > 0
                    ? Math.min(face, c.getUsedDiscountAmount())
                    : face;
            int newOff = qualified ? Math.min(cap, remainNormal) : 0;
            if (!qualified || newOff <= 0) {
                couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                        .eq(BarMemberCouponDO::getId, c.getId())
                        .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                        .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                        .set(BarMemberCouponDO::getUsedOrderId, null)
                        .set(BarMemberCouponDO::getUsedBatchIdsJson, null)
                        .set(BarMemberCouponDO::getUsedDiscountAmount, 0)
                        .set(BarMemberCouponDO::getUsedAt, null)
                        .set(BarMemberCouponDO::getUsedBizDate, null)
                        .set(BarMemberCouponDO::getUsedBy, null));
            } else {
                keptByTpl.put(tplKey, already + 1);
                remainNormal -= newOff;
                totalKeptOff += newOff;
                if (!Integer.valueOf(newOff).equals(c.getUsedDiscountAmount())) {
                    couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                            .eq(BarMemberCouponDO::getId, c.getId())
                            .set(BarMemberCouponDO::getUsedDiscountAmount, newOff));
                }
            }
        }
        if (!Integer.valueOf(totalKeptOff).equals(order.getVoucherDiscountAmount())) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, order.getId())
                    .set(BarOrderDO::getVoucherDiscountAmount, totalKeptOff));
            order.setVoucherDiscountAmount(totalKeptOff);
        }
        return totalKeptOff < prevVoucherOff;
    }

    /** Helium P1-5 只读预判：若将本单会员折扣改为 newMemberPriceOff，是否会导致已核销的门店代金券失格被摘除（纯读不加锁不写库） */
    public boolean wouldDropVoucherOnMemberDiscount(BarOrderDO order, int newMemberPriceOff) {
        if (order == null || order.getId() == null) {
            return false;
        }
        int prevVoucherOff = order.getVoucherDiscountAmount() == null ? 0 : order.getVoucherDiscountAmount();
        if (prevVoucherOff <= 0) {
            return false;
        }
        List<BarMemberCouponDO> used = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedOrderId, order.getId())
                .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .orderByAsc(BarMemberCouponDO::getId));
        if (used.isEmpty()) {
            return false;
        }
        int setPart = order.getGrouponAmount() == null ? 0 : order.getGrouponAmount();
        int totalAmt = order.getTotalAmount() == null ? 0 : order.getTotalAmount();
        int rate = order.getDiscountRate() == null ? 100 : order.getDiscountRate();
        int reduce = order.getReduceAmount() == null ? 0 : order.getReduceAmount();
        int promoOff = order.getPromoOff() == null ? 0 : order.getPromoOff();
        int grouponOff = order.getGrouponOff() == null ? 0 : order.getGrouponOff();
        int simBase = BarPayService.payable(totalAmt, setPart, rate, reduce, promoOff,
                Math.max(0, newMemberPriceOff), Boolean.TRUE.equals(order.getWipeZero()), grouponOff);
        int normalBeforeVoucher = Math.max(0, simBase - setPart);
        int remainNormal = normalBeforeVoucher;
        java.util.Map<Long, Integer> keptByTpl = new java.util.HashMap<>();
        for (BarMemberCouponDO c : used) {
            int thMode = c.getThresholdMode() == null ? 0 : c.getThresholdMode();
            int thAmt = c.getThresholdAmount() == null ? 0 : c.getThresholdAmount();
            Long tplKey = c.getTemplateId() == null ? -1L : c.getTemplateId();
            int already = keptByTpl.getOrDefault(tplKey, 0);
            boolean qualified = true;
            if (thMode == BarCouponTemplateDO.THRESHOLD_FULL && thAmt > 0) {
                qualified = normalBeforeVoucher >= thAmt && already < 1;
            } else if (thMode == BarCouponTemplateDO.THRESHOLD_EVERY_FULL && thAmt > 0) {
                qualified = (normalBeforeVoucher / thAmt) > already;
            }
            int face = c.getFaceValue() == null ? 0 : c.getFaceValue();
            int cap = c.getUsedDiscountAmount() != null && c.getUsedDiscountAmount() > 0
                    ? Math.min(face, c.getUsedDiscountAmount())
                    : face;
            int newOff = qualified ? Math.min(cap, remainNormal) : 0;
            if (!qualified || newOff <= 0) {
                return true;
            }
            keptByTpl.put(tplKey, already + 1);
            remainNormal -= newOff;
        }
        return false;
    }

    /** Helium P1-9：查订单当前已核销的门店代金券，供结账页持久展示与撤销 */
    public List<VoucherRedeemResult> listUsedVouchers(Long orderId) {
        if (orderId == null) {
            return List.of();
        }
        return listUsedVouchersByOrderIds(List.of(orderId)).getOrDefault(orderId, List.of());
    }

    /** 1.5.0 #1/#2：批量按订单 ID 查询已核销门店代金券（500 分片，0 N+1；严守纯优惠不计实收红线） */
    public java.util.Map<Long, List<VoucherRedeemResult>> listUsedVouchersByOrderIds(java.util.Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return java.util.Map.of();
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        if (clean.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<Long, List<VoucherRedeemResult>> out = new java.util.HashMap<>();
        final int step = 500;
        for (int i = 0; i < clean.size(); i += step) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + step));
            List<BarMemberCouponDO> list = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getUsedOrderId, chunk)
                    .eq(BarMemberCouponDO::getCouponType, BarCouponTemplateDO.TYPE_VOUCHER)
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                    .orderByAsc(BarMemberCouponDO::getId));
            for (BarMemberCouponDO c : list) {
                if (c.getUsedOrderId() == null) {
                    continue;
                }
                List<Long> usedBatchIds = parseUsedBatchIds(c.getUsedBatchIdsJson());
                out.computeIfAbsent(c.getUsedOrderId(), k -> new ArrayList<>()).add(new VoucherRedeemResult(
                        c.getId(),
                        c.getCode(),
                        c.getProductName(),
                        c.getFaceValue() == null ? 0 : c.getFaceValue(),
                        c.getUsedDiscountAmount() == null ? 0 : c.getUsedDiscountAmount(),
                        usedBatchIds
                ));
            }
        }
        return out;
    }

    /** 1.5.3 #4：采集本单当前尚未结清且含待付常规商品的批次 ID 列表，作为代金券批次归属范围 */
    private List<Long> collectUnsettledNormalBatchIds(Long orderId) {
        if (orderId == null) {
            return List.of();
        }
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO> batches = batchMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getOrderId, orderId)
                        .orderByAsc(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getId));
        if (batches.isEmpty()) {
            return List.of();
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId));
        java.util.Set<Long> batchesWithUnpaidNormal = new java.util.HashSet<>();
        for (BarOrderItemDO it : items) {
            if (it == null || it.getBatchId() == null) continue;
            if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) continue;
            if (Boolean.TRUE.equals(it.getPaidMark())) continue;
            int qty = it.getQuantity() == null ? 0 : it.getQuantity();
            int vq = it.getVoidQuantity() == null ? 0 : it.getVoidQuantity();
            int gq = it.getGiftQuantity() == null ? 0 : it.getGiftQuantity();
            if (qty - vq - gq > 0) {
                batchesWithUnpaidNormal.add(it.getBatchId());
            }
        }
        List<Long> primary = new ArrayList<>();
        List<Long> fallbackUnsettled = new ArrayList<>();
        List<Long> fallbackAll = new ArrayList<>();
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO b : batches) {
            if (b == null || b.getId() == null || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                continue;
            }
            fallbackAll.add(b.getId());
            if (!Boolean.TRUE.equals(b.getSettledMark())) {
                fallbackUnsettled.add(b.getId());
                if (batchesWithUnpaidNormal.contains(b.getId())) {
                    primary.add(b.getId());
                }
            }
        }
        if (!primary.isEmpty()) return primary;
        if (!fallbackUnsettled.isEmpty()) return fallbackUnsettled;
        return fallbackAll;
    }

    private static List<Long> parseUsedBatchIds(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Long> parsed = cn.hutool.json.JSONUtil.toList(json, Long.class);
            if (parsed == null || parsed.isEmpty()) {
                return null;
            }
            return parsed.stream().filter(java.util.Objects::nonNull).distinct().toList();
        } catch (Exception ignored) {
            return null;
        }
    }

    private void validateTemplateRules(BarOrderDO order, BarMemberCouponDO coupon, String channel, int couponType) {
        validateTemplateRules(order, coupon, channel, couponType, 1);
    }

    private void validateTemplateRules(BarOrderDO order, BarMemberCouponDO coupon, String channel, int couponType, int batchSeq) {
        BarCouponTemplateDO tpl = coupon.getTemplateId() == null ? null : templateService.get(coupon.getTemplateId());
        if (tpl != null) {
            String ch = channel == null ? "cashier" : channel.trim().toLowerCase();
            if ("scan".equals(ch) && Boolean.FALSE.equals(tpl.getAllowScan())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该礼券不允许扫码点单核销");
            }
            if ("waiter".equals(ch) && Boolean.FALSE.equals(tpl.getAllowWaiter())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该礼券不允许服务员核销");
            }
            if ("cashier".equals(ch) && Boolean.FALSE.equals(tpl.getAllowCashier())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该礼券不允许收银台核销");
            }
            if (!order.isQuickOrder() && Integer.valueOf(1).equals(tpl.getAreaMode()) && tpl.getAreaIdsJson() != null) {
                BarTableDO tbl = order.getTableId() == null ? null : tableMapper.selectById(order.getTableId());
                List<Long> allowed = cn.hutool.json.JSONUtil.toList(tpl.getAreaIdsJson(), Long.class);
                if (tbl == null || tbl.getAreaId() == null || !allowed.contains(tbl.getAreaId())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前桌台区域不在该礼券适用范围内");
                }
            }
        }
        LambdaQueryWrapperX<BarMemberCouponDO> perTableQ = new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedOrderId, order.getId())
                .eq(BarMemberCouponDO::getCouponType, couponType)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED);
        if (coupon.getTemplateId() != null) {
            perTableQ.eq(BarMemberCouponDO::getTemplateId, coupon.getTemplateId());
        } else {
            perTableQ.isNull(BarMemberCouponDO::getTemplateId)
                    .eq(BarMemberCouponDO::getFaceValue, coupon.getFaceValue() == null ? 0 : coupon.getFaceValue());
        }
        long usedOnOrder = couponMapper.selectCount(perTableQ);
        // 1.0.11 #18（3A 老板拍板）：每桌限用张数实时优先读取最新模板配置，使修改模板后已发未用老券也立刻生效
        int maxPer = (tpl != null && tpl.getMaxPerTable() != null)
                ? tpl.getMaxPerTable()
                : (coupon.getMaxPerTable() == null ? 99 : coupon.getMaxPerTable());
        if (usedOnOrder + Math.max(1, batchSeq) > maxPer) {
            long remain = Math.max(0, maxPer - usedOnOrder);
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException(
                    remain > 0 ? ("本桌该类礼券最多再用 " + remain + " 张（每桌限 " + maxPer + " 张）") : ("本桌该类礼券已达上限（最多 " + maxPer + " 张）"));
        }
    }

    private static String yuanStr(int fen) {
        return fen % 100 == 0 ? String.valueOf(fen / 100) : String.format("%.2f", fen / 100.0);
    }

    private String genUniqueCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder("1K");
            for (int i = 0; i < 8; i++) {
                sb.append(CODE_CHARS.charAt(RNG.nextInt(CODE_CHARS.length())));
            }
            String c = sb.toString();
            if (couponMapper.selectCount(BarMemberCouponDO::getCode, c) == 0) {
                return c;
            }
        }
        return "1K" + Long.toString(System.nanoTime(), 36).toUpperCase();
    }

    /** 1.0.13-rc2 P2-2：收集整批商品券涉及的全部单品与套餐子杯 SKU，按全局 sku_id ASC 一次性预锁 bar_sku_soldout 防死锁 */
    private void prelockCouponSoldoutSkusAsc(List<List<BarOrderService.PlaceItem>> plannedList) {
        if (plannedList == null || plannedList.isEmpty()) {
            return;
        }
        java.util.Set<Long> productIds = new java.util.HashSet<>();
        for (List<BarOrderService.PlaceItem> list : plannedList) {
            for (BarOrderService.PlaceItem pi : list) {
                if (pi.getProductId() != null) {
                    productIds.add(pi.getProductId());
                }
            }
        }
        if (productIds.isEmpty()) {
            return;
        }
        java.util.Map<Long, BarProductDO> prodMap = new java.util.HashMap<>();
        productMapper.selectBatchIds(productIds).forEach(p -> prodMap.put(p.getId(), p));
        java.util.TreeSet<Long> allSkuIds = new java.util.TreeSet<>();
        java.util.List<cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO> allSkus = skuMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO>()
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO::getProductId, productIds)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO::getStatus, 0));
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO sku : allSkus) {
            if (sku.getId() != null) {
                allSkuIds.add(sku.getId());
            }
        }
        for (List<BarOrderService.PlaceItem> list : plannedList) {
            for (BarOrderService.PlaceItem pi : list) {
                BarProductDO p = pi.getProductId() == null ? null : prodMap.get(pi.getProductId());
                if (p != null && Integer.valueOf(BarProductDO.TYPE_COMBO).equals(p.getProductType())) {
                    try {
                        BarComboService.ResolvedCombo rc = comboService.resolveOrderCombo(
                                p, Math.max(1, pi.getQuantity()), pi.getComboPicks(), false);
                        if (rc != null && rc.getChildren() != null) {
                            for (BarComboService.ResolvedChild ch : rc.getChildren()) {
                                if (ch.getSkuId() != null) {
                                    allSkuIds.add(ch.getSkuId());
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 套餐配置异常留给后续正式 placeOrderForCoupon 抛精准业务错误
                    }
                }
            }
        }
        if (!allSkuIds.isEmpty()) {
            soldoutService.prelockSkusAscInTx(allSkuIds);
        }
    }

    private static String cleanCode(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "").toUpperCase();
    }
}
