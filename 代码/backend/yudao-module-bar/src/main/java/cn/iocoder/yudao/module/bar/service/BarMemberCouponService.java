package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCouponMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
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

    /** 按充值方案附赠配置签发商品券（调用前已在 topup 事务内） */
    public List<BarMemberCouponDO> issueForTopup(Long cardId, Long topupTxnId, String phone,
                                                 List<BarMemberPresetService.CouponDef> defs, LocalDate bizDate) {
        if (defs == null || defs.isEmpty()) {
            return List.of();
        }
        List<BarMemberCouponDO> issued = new ArrayList<>();
        for (BarMemberPresetService.CouponDef def : defs) {
            if (def == null || def.productId() == null || def.quantity() <= 0) {
                continue;
            }
            BarProductDO prod = productMapper.selectById(def.productId());
            String pName = prod != null ? prod.getName() : (def.productName() == null ? "赠送商品" : def.productName());
            LocalDate expire = def.validDays() > 0 && bizDate != null ? bizDate.plusDays(def.validDays()) : null;
            for (int i = 0; i < def.quantity(); i++) {
                BarMemberCouponDO c = new BarMemberCouponDO();
                c.setCardId(cardId);
                c.setTopupTxnId(topupTxnId);
                c.setPhone(phone);
                c.setCode(genUniqueCode());
                c.setProductId(def.productId());
                c.setProductName(pName);
                c.setQuantity(1);
                c.setStatus(BarMemberCouponDO.STATUS_UNUSED);
                c.setExpireDate(expire);
                couponMapper.insert(c);
                issued.add(c);
            }
        }
        return issued;
    }

    /** 撤回充值前校验并作废该笔充值签发的所有未用券（有任一张已核销则抛 MEMBER_TOPUP_COUPON_USED 拦截） */
    public void validateAndVoidForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        List<BarMemberCouponDO> rows = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (rows.isEmpty()) {
            return;
        }
        long usedCount = rows.stream().filter(r -> Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(r.getStatus())).count();
        if (usedCount > 0) {
            throw exception(MEMBER_TOPUP_COUPON_USED, usedCount);
        }
        List<Long> unusedIds = rows.stream()
                .filter(r -> Integer.valueOf(BarMemberCouponDO.STATUS_UNUSED).equals(r.getStatus()))
                .map(BarMemberCouponDO::getId).toList();
        if (!unusedIds.isEmpty()) {
            couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getId, unusedIds)
                    .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_VOIDED));
        }
    }

    /** 1.0.0 Batch 2（Helium R2 P1）：扫码储值三阶段撤回 Step 1——锁券、拦已核销、临时冻结未用券（通道拒退可无损恢复） */
    public void freezeForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        List<BarMemberCouponDO> rows = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                .orderByAsc(BarMemberCouponDO::getId)
                .last("FOR UPDATE"));
        if (rows.isEmpty()) {
            return;
        }
        long usedCount = rows.stream().filter(r -> Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(r.getStatus())).count();
        if (usedCount > 0) {
            throw exception(MEMBER_TOPUP_COUPON_USED, usedCount);
        }
        List<Long> unusedIds = rows.stream()
                .filter(r -> Integer.valueOf(BarMemberCouponDO.STATUS_UNUSED).equals(r.getStatus()))
                .map(BarMemberCouponDO::getId).toList();
        if (!unusedIds.isEmpty()) {
            couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                    .in(BarMemberCouponDO::getId, unusedIds)
                    .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                    .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN));
        }
    }

    /** 1.0.0 Batch 2（Helium R2 P1）：扫码储值三阶段撤回 Step 3——通道退款成功后正式作废冻结券 */
    public void finalizeVoidForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                .in(BarMemberCouponDO::getStatus, List.of(BarMemberCouponDO.STATUS_UNDO_FROZEN, BarMemberCouponDO.STATUS_UNUSED))
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_VOIDED));
    }

    /** 1.0.0 Batch 2（Helium R2 P1）：通道明确拒退时，仅恢复因本笔撤回而处于冻结态的赠券为可用 */
    public void unfreezeForUndoTopup(Long topupTxnId) {
        if (topupTxnId == null) {
            return;
        }
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getTopupTxnId, topupTxnId)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNDO_FROZEN)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED));
    }

    /** 0.9.2 #4 PM 1b：已核销商品券在桌台被退品后，恢复券为可用状态，从而解除原充值的撤销锁定 */
    public void releaseByVoidedItem(Long itemId) {
        if (itemId == null) {
            return;
        }
        couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getUsedItemId, itemId)
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getUsedOrderId, null)
                .set(BarMemberCouponDO::getUsedItemId, null)
                .set(BarMemberCouponDO::getUsedAt, null)
                .set(BarMemberCouponDO::getUsedBy, null));
    }

    /** 检查一个核销码是否是本店的系统商品券（不抛异常，供统一验券入口识别路由） */
    public boolean existsByCode(String rawCode) {
        String code = cleanCode(rawCode);
        if (code.isEmpty()) {
            return false;
        }
        return couponMapper.selectCount(BarMemberCouponDO::getCode, code) > 0;
    }

    /** 0.9.11 #6 按已核销的商品明细编号反查 1K 系统商品券码（供桌台/翻台赠送栏精准标「券」而非「赠」） */
    public java.util.Map<Long, String> codesByUsedItemIds(java.util.Collection<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return java.util.Map.of();
        }
        List<BarMemberCouponDO> list = couponMapper.selectList(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .in(BarMemberCouponDO::getUsedItemId, itemIds));
        if (list == null || list.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<Long, String> out = new java.util.HashMap<>();
        for (BarMemberCouponDO c : list) {
            if (c.getUsedItemId() != null && c.getCode() != null) {
                out.putIfAbsent(c.getUsedItemId(), c.getCode());
            }
        }
        return out;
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

    /** 核销一张系统商品券并自动以 ¥0 赠饮挂入本桌消费（P1-1：严格按 订单 -> 班次 -> 商品券 顺序加锁，杜绝与撤充死锁） */
    @Transactional(rollbackFor = Exception.class)
    public RedeemResult redeemToOrder(Long orderId, String rawCode, String requestId) {
        moduleService.require(BarModules.MEMBER);
        String code = cleanCode(rawCode);
        if (code.length() < 4) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        // P1-1 统一锁序：先锁订单 -> 再按住班次 -> 最后锁商品券，与 undoTopup（班次 -> 充值流水 -> 卡 -> 券）和 voidItem（订单 -> 班次 -> 券）零环路
        BarOrderDO order = orderId == null ? null : orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        shiftLock.hold("商品券核销");

        BarMemberCouponDO coupon = couponMapper.selectOne(new LambdaQueryWrapperX<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getCode, code).last("FOR UPDATE"));
        if (coupon == null) {
            throw exception(MEMBER_COUPON_NOT_EXISTS);
        }
        if (Integer.valueOf(BarMemberCouponDO.STATUS_USED).equals(coupon.getStatus())) {
            throw exception(MEMBER_COUPON_USED);
        }
        if (Integer.valueOf(BarMemberCouponDO.STATUS_VOIDED).equals(coupon.getStatus())
                || Integer.valueOf(BarMemberCouponDO.STATUS_UNDO_FROZEN).equals(coupon.getStatus())) {
            throw exception(MEMBER_COUPON_VOIDED);
        }
        LocalDate today = bizDayService.today();
        if (coupon.getExpireDate() != null && coupon.getExpireDate().isBefore(today)) {
            throw exception(MEMBER_COUPON_EXPIRED);
        }

        BarOrderService.PlaceItem pi = new BarOrderService.PlaceItem();
        pi.setProductId(coupon.getProductId());
        int qty = coupon.getQuantity() == null || coupon.getQuantity() <= 0 ? 1 : coupon.getQuantity();
        pi.setQuantity(qty);
        List<Long> couponRecipeIds = recipeService.defaultOrFallbackOptionIds(coupon.getProductId());
        if (!couponRecipeIds.isEmpty()) {
            pi.setRecipeOptionIds(couponRecipeIds);
        }

        String placeRid = (requestId == null || requestId.isBlank()) ? null
                : (requestId.trim().length() > 30 ? requestId.trim().substring(0, 30) : requestId.trim()) + ":cp";
        Long batchId = orderService.placeOrder(orderId, List.of(pi), "商品券核销 " + code, placeRid, false);
        BarOrderItemDO placed = itemMapper.selectOne(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getBatchId, batchId)
                .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_NORMAL)
                .orderByDesc(BarOrderItemDO::getId)
                .last("LIMIT 1"));
        if (placed == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }

        // 免额度直接转 ¥0 赠饮（不计员工赠送额度，不计入消费金额，可退品）
        adjustService.giftItemByCoupon(placed.getId(), qty, "商品券核销：" + code);

        int updated = couponMapper.update(null, new LambdaUpdateWrapper<BarMemberCouponDO>()
                .eq(BarMemberCouponDO::getId, coupon.getId())
                .eq(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_UNUSED)
                .set(BarMemberCouponDO::getStatus, BarMemberCouponDO.STATUS_USED)
                .set(BarMemberCouponDO::getUsedOrderId, placed.getOrderId())
                .set(BarMemberCouponDO::getUsedItemId, placed.getId())
                .set(BarMemberCouponDO::getUsedAt, LocalDateTime.now())
                .set(BarMemberCouponDO::getUsedBy, SecurityFrameworkUtils.getLoginUserId()));
        if (updated != 1) {
            throw exception(MEMBER_COUPON_USED);
        }
        return new RedeemResult(coupon.getId(), placed.getId(), coupon.getProductId(), placed.getProductName(), qty, code);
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

    private static String cleanCode(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "").toUpperCase();
    }
}
