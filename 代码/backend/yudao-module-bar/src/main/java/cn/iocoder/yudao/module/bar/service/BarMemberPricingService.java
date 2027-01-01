package cn.iocoder.yudao.module.bar.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberLevelMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPromoMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarVoidRequestMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 1.0.5 Batch 4A（3A 动态会员价 + 4A 混单 4 桶会员卡扣款）单一真理源引擎：
 * - 3A：仅替换 SKU 基础底价（origUnitPrice -> memberUnitPrice，不打折做法加价与规格加价），
 *   与预设优惠（promoOff）同行取更低不叠加且不覆盖原 promoOff（取消绑定会员价零丢失）；
 * - 4A：将订单待付按商品限卡策略快照（0全卡 / 1仅本金 / 2仅赠金 / 3禁会员卡）经 BarShareService.allocate 整数分分配为四桶，
 *   低消补差归入 B1（仅本金），并以 Hall/多拟阵 3 条充要不等式在 O(1) 时间内求解默认“先本后赠”且零顺序误拒的最优扣款方案。
 */
@Service
public class BarMemberPricingService {

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarMemberCardMapper memberCardMapper;
    @Resource
    private BarMemberLevelMapper memberLevelMapper;
    @Resource
    private BarPromoMapper promoMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;

    /**
     * 1.6.0 #14（L3 双审全量加固）：会员卡结账折扣解析档案（单一真理源：供 recalc / preview / promo-projection 共享，0 口径漂移）。
     * - discountMode=0：固定会员等级折扣率（默认 100 不打折）+ 卡价格类型（零售/会员价）；等级停用回退 100 不复活旧折；
     * - discountMode=1：方案折扣（关联活动折扣 bar_promo），严格遵循 PROMO 模块开关、收银渠道、有效日期、星期与跨零点时段、商品/分类范围。
     */
    public record CardDiscountProfile(
            boolean activeCard,
            boolean useMemberPrice,
            String levelCode,
            String levelName,
            int discountMode,
            int fixedDiscountRate,
            Long schemePromoId,
            String schemePromoName,
            Integer schemePromoRate,
            boolean schemePromoAvailable,
            String schemePromoReason,
            List<BarPromoDO.ScopeItem> schemeScope,
            String schemeDays,
            String schemeStartTime,
            String schemeEndTime
    ) {
        public static CardDiscountProfile inactive() {
            return new CardDiscountProfile(false, false, null, null,
                    BarMemberLevelDO.DISCOUNT_MODE_RATE, 100, null, null, null, false, null, null, null, null, null);
        }

        public boolean hasSchemeTimeWindow() {
            return (schemeDays != null && !schemeDays.isBlank())
                    || (schemeStartTime != null && !schemeStartTime.isBlank() && schemeEndTime != null && !schemeEndTime.isBlank());
        }
    }

    public record CardDiscountPreview(
            CardDiscountProfile profile,
            int potentialOff,
            int matchedCount
    ) {}

    /**
     * 4 桶额度及多拟阵非卡按品占用（eAll/eP/eG）：
     * - b0 全卡可用, b1 仅本金（含低消补差）, b2 仅赠金, b3 禁会员卡；
     * - eAll/eP/eG：由非会员卡按品实付（如客人微信扫码先付了 B0 酒水）强制吃掉的整单卡付/本金/赠金上限，
     *   既堵死“微信付 B0 后赠金白嫖 B3 禁卡品”，又避免对 {B1,B2} 部分付现导致合法赠金被误拒。
     */
    public record Buckets(int b0, int b1, int b2, int b3, boolean hasForbidden, boolean hasRestricted,
                          int eAll, int eP, int eG) {
        public Buckets(int b0, int b1, int b2, int b3, boolean hasForbidden, boolean hasRestricted) {
            this(b0, b1, b2, b3, hasForbidden, hasRestricted, 0, 0, 0);
        }
        public int total() {
            return b0 + b1 + b2 + b3;
        }
        public int maxAll() {
            return Math.max(0, b0 + b1 + b2 - Math.max(0, eAll));
        }
        public int maxP() {
            return Math.max(0, b0 + b1 - Math.max(0, eP));
        }
        public int maxG() {
            return Math.max(0, b0 + b2 - Math.max(0, eG));
        }
    }

    public record CardPayPlan(
            int maxPayable,
            int capAll,
            int capPrincipal,
            int capGift,
            boolean valid,
            int fromPrincipal,
            int fromGift,
            String rejectReason,
            boolean balanceLow,
            int minPrincipal,
            int maxPrincipal
    ) {
        public CardPayPlan(
                int maxPayable,
                int capAll,
                int capPrincipal,
                int capGift,
                boolean valid,
                int fromPrincipal,
                int fromGift,
                String rejectReason,
                boolean balanceLow) {
            this(maxPayable, capAll, capPrincipal, capGift, valid, fromPrincipal, fromGift, rejectReason, balanceLow, 0, 0);
        }
    }

    public CardDiscountProfile resolveCardDiscountProfile(BarMemberCardDO card) {
        return resolveCardDiscountProfile(card, null);
    }

    /**
     * 1.6.0 #14：根据会员卡当前等级解析折扣模式（固定折扣率 vs 关联活动折扣方案），全链路单一真理源。
     * 严禁在此处新增行锁（调用方事务已按全局锁序持锁），保证 0 AB-BA 死锁。
     */
    public CardDiscountProfile resolveCardDiscountProfile(BarMemberCardDO card, LocalDate orderBizDate) {
        if (card == null || !Integer.valueOf(BarMemberCardDO.STATUS_ON).equals(card.getStatus())) {
            return CardDiscountProfile.inactive();
        }
        boolean useMemberPrice = card.getPriceType() == null || card.getPriceType() == 1;
        int fixedRate = card.getDiscountRate() != null ? Math.max(10, Math.min(100, card.getDiscountRate())) : 100;
        String normCode = (card.getLevelCode() == null || card.getLevelCode().isBlank())
                ? "V0" : card.getLevelCode().trim().toUpperCase(Locale.ROOT);
        BarMemberLevelDO lv = memberLevelMapper.selectOne(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .eq(BarMemberLevelDO::getLevelCode, normCode)
                .last("LIMIT 1"));
        String lvName = lv != null && lv.getName() != null ? lv.getName() : normCode;
        // Helium P2-1 + Carbon P0-1：等级已停用时严禁复活旧固定折扣，安全降级为 100 无折
        if (lv != null && Boolean.FALSE.equals(lv.getEnabled())) {
            return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                    BarMemberLevelDO.DISCOUNT_MODE_RATE, 100, null, null, null, false, "当前会员等级已停用", null, null, null, null);
        }
        if (lv != null && BarMemberLevelService.normalizeDiscountMode(lv.getDiscountMode()) == BarMemberLevelDO.DISCOUNT_MODE_PROMO) {
            Long promoId = lv.getDiscountPromoId();
            if (promoId == null || promoId <= 0) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, null, null, null,
                        false, "该等级尚未关联活动折扣方案", null, null, null, null);
            }
            if (!moduleService.isOn(BarModules.PROMO)) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, null, null,
                        false, "活动折扣模块已关闭", null, null, null, null);
            }
            BarPromoDO promo = promoMapper.selectById(promoId);
            if (promo == null) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, null, null,
                        false, "关联的活动折扣已删除", null, null, null, null);
            }
            if (!Integer.valueOf(BarPromoDO.TYPE_DISCOUNT).equals(promo.getType())) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), null,
                        false, "关联的活动不是打折方案", null, null, null, null);
            }
            if (!Boolean.TRUE.equals(promo.getEnabled())) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), promo.getRate(),
                        false, "关联的活动折扣已停用", promo.getScope(), promo.getDays(), promo.getStartTime(), promo.getEndTime());
            }
            if (Boolean.FALSE.equals(promo.getAllowCashier())) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), promo.getRate(),
                        false, "关联的活动折扣已关闭收银台使用", promo.getScope(), promo.getDays(), promo.getStartTime(), promo.getEndTime());
            }
            Integer rate = promo.getRate();
            if (rate == null || rate < 10 || rate > 100) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), rate,
                        false, "方案折扣率配置无效", promo.getScope(), promo.getDays(), promo.getStartTime(), promo.getEndTime());
            }
            // Helium P2-4：按订单归属营业日（无则取门店当前营业日）校验有效日期，杜绝跨凌晨切日导致在桌单突发改价
            LocalDate effDate = orderBizDate != null ? orderBizDate : bizDayService.today();
            if ((promo.getValidStartDate() != null && effDate.isBefore(promo.getValidStartDate()))
                    || (promo.getValidEndDate() != null && effDate.isAfter(promo.getValidEndDate()))) {
                return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                        BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), rate,
                        false, "方案折扣不在有效期内", promo.getScope(), promo.getDays(), promo.getStartTime(), promo.getEndTime());
            }
            return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                    BarMemberLevelDO.DISCOUNT_MODE_PROMO, 100, promoId, promo.getName(), rate,
                    true, null, promo.getScope(), promo.getDays(), promo.getStartTime(), promo.getEndTime());
        }
        return new CardDiscountProfile(true, useMemberPrice, normCode, lvName,
                BarMemberLevelDO.DISCOUNT_MODE_RATE, fixedRate, null, null, null, false, null, null, null, null, null);
    }

    private Map<Long, BarOrderBatchDO> loadItemBatches(List<BarOrderItemDO> items, CardDiscountProfile prof) {
        if (prof == null || prof.discountMode() != BarMemberLevelDO.DISCOUNT_MODE_PROMO
                || !prof.schemePromoAvailable() || !prof.hasSchemeTimeWindow()) {
            return Map.of();
        }
        Set<Long> batchIds = items.stream()
                .filter(i -> BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_NORMAL)
                .map(BarOrderItemDO::getBatchId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (batchIds.isEmpty()) {
            return Map.of();
        }
        return batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>().in(BarOrderBatchDO::getId, batchIds))
                .stream().collect(Collectors.toMap(BarOrderBatchDO::getId, b -> b, (a, b) -> a));
    }

    /** Helium P1-3 + Carbon P0-2：复用 BarPromoService.inTime 校验每一轮的星期与跨零点时段 */
    private static boolean itemMatchesSchemeTime(BarOrderItemDO it, CardDiscountProfile prof,
                                                 Map<Long, BarOrderBatchDO> batches, LocalDate orderBizDate) {
        if (prof == null || !prof.hasSchemeTimeWindow()) {
            return true;
        }
        BarOrderBatchDO batch = it.getBatchId() == null ? null : batches.get(it.getBatchId());
        LocalDate bd = batch != null && batch.getBizDate() != null
                ? batch.getBizDate()
                : (orderBizDate != null ? orderBizDate
                : BarBizDayService.naturalDate(batch != null && batch.getOrderedAt() != null ? batch.getOrderedAt() : LocalDateTime.now()));
        LocalTime tm = batch != null && batch.getOrderedAt() != null ? batch.getOrderedAt().toLocalTime() : LocalTime.now();
        return BarPromoService.inTime(prof.schemeDays(), prof.schemeStartTime(), prof.schemeEndTime(), bd, tm);
    }

    private Map<Long, Long> loadItemCategories(List<BarOrderItemDO> items, CardDiscountProfile prof) {
        if (prof == null || prof.discountMode() != BarMemberLevelDO.DISCOUNT_MODE_PROMO
                || !prof.schemePromoAvailable() || prof.schemeScope() == null || prof.schemeScope().isEmpty()) {
            return Map.of();
        }
        boolean hasCategoryScope = prof.schemeScope().stream()
                .anyMatch(s -> s != null && Objects.equals(s.getKind(), BarPromoDO.KIND_CATEGORY));
        if (!hasCategoryScope) {
            return Map.of();
        }
        Set<Long> productIds = items.stream()
                .filter(i -> BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_NORMAL)
                .map(BarOrderItemDO::getProductId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (productIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> map = new HashMap<>(productIds.size() * 2);
        productMapper.selectCategoriesWithDeleted(productIds).forEach(p -> map.put(p.getId(), p.getCategoryId()));
        return map;
    }

    /** 判定单条正常售卖商品行是否命中方案折扣范围（空范围=全单单点；非空=仅选中商品或选中分类，未选一律不参与） */
    private static boolean itemMatchesSchemeScope(BarOrderItemDO it, List<BarPromoDO.ScopeItem> scope, Map<Long, Long> catByProductId) {
        if (it == null || BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
            return false;
        }
        if (Boolean.TRUE.equals(it.getOpenGift())
                || (it.getCrossFrom() != null && !it.getCrossFrom().isBlank())) {
            return false;
        }
        int chargeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
        if (chargeQty <= 0) {
            return false;
        }
        if (scope == null || scope.isEmpty()) {
            return true;
        }
        Long prodId = it.getProductId();
        Long catId = prodId == null ? null : catByProductId.get(prodId);
        for (BarPromoDO.ScopeItem s : scope) {
            if (s == null || s.getId() == null) {
                continue;
            }
            if (Objects.equals(s.getKind(), BarPromoDO.KIND_PRODUCT) && s.getId().equals(prodId)) {
                return true;
            }
            if (Objects.equals(s.getKind(), BarPromoDO.KIND_CATEGORY) && catId != null && s.getId().equals(catId)) {
                return true;
            }
        }
        return false;
    }

    private LocalDate orderBizDateOf(BarOrderDO order) {
        if (order != null && order.getOpenedAt() != null) {
            return BarBizDayService.naturalDate(order.getOpenedAt());
        }
        return bizDayService.today();
    }

    private int calcItemOffForProfile(BarOrderDO order, BarOrderItemDO it, int promoOff,
                                      CardDiscountProfile prof, Map<Long, Long> catMap,
                                      Map<Long, BarOrderBatchDO> batchMap,
                                      Boolean overrideStack, Map<Long, List<Long>> candidatePromoItemIds) {
        if (prof == null || !prof.activeCard()) {
            return 0;
        }
        int effectiveRate;
        Long schemePromoId = null;
        if (prof.discountMode() == BarMemberLevelDO.DISCOUNT_MODE_PROMO) {
            schemePromoId = prof.schemePromoId();
            if (prof.schemePromoAvailable() && prof.schemePromoRate() != null
                    && itemMatchesSchemeScope(it, prof.schemeScope(), catMap)
                    && itemMatchesSchemeTime(it, prof, batchMap, orderBizDateOf(order))) {
                effectiveRate = prof.schemePromoRate();
            } else {
                effectiveRate = 100;
            }
        } else {
            effectiveRate = prof.fixedDiscountRate();
        }
        boolean samePromoHit = candidatePromoItemIds != null
                ? isSamePromoInCandidates(candidatePromoItemIds, it.getId(), schemePromoId)
                : isSamePromoAlreadyApplied(order, it.getId(), schemePromoId);
        boolean stackWithPromo;
        if (overrideStack != null) {
            stackWithPromo = overrideStack && !samePromoHit;
        } else {
            stackWithPromo = !samePromoHit && itemStacksWithMember(order, it.getId(), schemePromoId);
        }
        return calcItemMemberOffWithCard(it, promoOff, prof.useMemberPrice(), effectiveRate, stackWithPromo);
    }

    private static boolean isSamePromoInCandidates(Map<Long, List<Long>> candidatePromoItemIds, Long itemId, Long schemePromoId) {
        if (schemePromoId == null || candidatePromoItemIds == null || !candidatePromoItemIds.containsKey(schemePromoId)) {
            return false;
        }
        List<Long> hitIds = candidatePromoItemIds.get(schemePromoId);
        return hitIds == null || (itemId != null && hitIds.contains(itemId));
    }

    /**
     * 3A 纯重算：在已锁订单事务内，根据 order.memberPriceCardId 重算全部单点明细的 memberPriceOff 及整单 memberPriceOff。
     * 严禁增量加减防漂移；不修改原 unitPrice/amount/promoOff。
     * 1.6.0 #14：支持等级固定折扣率与等级方案折扣（严格按方案所选商品/分类与周期时段参与，未选不参与）。
     */
    public int recalcMemberPrice(BarOrderDO order) {
        if (order == null || order.getId() == null) {
            return 0;
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .orderByAsc(BarOrderItemDO::getId));
        BarMemberCardDO card = order.getMemberPriceCardId() != null
                ? memberCardMapper.selectById(order.getMemberPriceCardId()) : null;
        CardDiscountProfile prof = resolveCardDiscountProfile(card, orderBizDateOf(order));
        Map<Long, Long> catMap = loadItemCategories(items, prof);
        Map<Long, BarOrderBatchDO> batchMap = loadItemBatches(items, prof);
        int totalOff = 0;
        for (BarOrderItemDO it : items) {
            int wantOff = prof.activeCard()
                    ? calcItemOffForProfile(order, it, Math.max(0, nz(it.getPromoOff())), prof, catMap, batchMap, null, null)
                    : 0;
            if (nz(it.getMemberPriceOff()) != wantOff) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getId, it.getId())
                        .set(BarOrderItemDO::getMemberPriceOff, wantOff));
                it.setMemberPriceOff(wantOff);
            }
            totalOff = Math.addExact(totalOff, wantOff);
        }
        if (nz(order.getMemberPriceOff()) != totalOff) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, order.getId())
                    .set(BarOrderDO::getMemberPriceOff, totalOff));
            order.setMemberPriceOff(totalOff);
        }
        return totalOff;
    }

    /** 只读预览：未指定具体会员卡时，按默认会员价估算整单可省金额（不改库） */
    public int previewPotentialMemberPriceOff(BarOrderDO order) {
        if (order == null || order.getId() == null) {
            return 0;
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()));
        int sum = 0;
        for (BarOrderItemDO it : items) {
            boolean stackWithPromo = itemStacksWithMember(order, it.getId());
            sum = Math.addExact(sum, calcItemMemberOffWithCard(it, Math.max(0, nz(it.getPromoOff())), true, 100, stackWithPromo));
        }
        return sum;
    }

    /** 1.6.0 #14 只读预览：针对指定会员卡计算等级方案折扣/固定折扣/会员价可省金额及命中商品数（不改库） */
    public CardDiscountPreview previewCardDiscount(BarOrderDO order, Long cardId) {
        if (order == null || order.getId() == null || cardId == null) {
            return new CardDiscountPreview(CardDiscountProfile.inactive(), 0, 0);
        }
        BarMemberCardDO card = memberCardMapper.selectById(cardId);
        LocalDate effOrderDate = orderBizDateOf(order);
        CardDiscountProfile prof = resolveCardDiscountProfile(card, effOrderDate);
        if (!prof.activeCard()) {
            return new CardDiscountPreview(prof, 0, 0);
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .orderByAsc(BarOrderItemDO::getId));
        Map<Long, Long> catMap = loadItemCategories(items, prof);
        Map<Long, BarOrderBatchDO> batchMap = loadItemBatches(items, prof);
        int sum = 0;
        int matched = 0;
        int scopeMatched = 0;
        for (BarOrderItemDO it : items) {
            if (prof.discountMode() == BarMemberLevelDO.DISCOUNT_MODE_PROMO) {
                if (prof.schemePromoAvailable() && itemMatchesSchemeScope(it, prof.schemeScope(), catMap)) {
                    scopeMatched++;
                    if (itemMatchesSchemeTime(it, prof, batchMap, effOrderDate)) {
                        matched++;
                    }
                }
            } else if (itemMatchesSchemeScope(it, null, Map.of())) {
                matched++;
            }
            sum = Math.addExact(sum, calcItemOffForProfile(order, it, Math.max(0, nz(it.getPromoOff())), prof, catMap, batchMap, null, null));
        }
        CardDiscountProfile effProf = prof;
        if (prof.discountMode() == BarMemberLevelDO.DISCOUNT_MODE_PROMO
                && prof.schemePromoAvailable() && prof.hasSchemeTimeWindow()
                && scopeMatched > 0 && matched == 0) {
            effProf = new CardDiscountProfile(prof.activeCard(), prof.useMemberPrice(), prof.levelCode(), prof.levelName(),
                    prof.discountMode(), prof.fixedDiscountRate(), prof.schemePromoId(), prof.schemePromoName(),
                    prof.schemePromoRate(), false, "本单商品下单时间不在方案折扣时段内",
                    prof.schemeScope(), prof.schemeDays(), prof.schemeStartTime(), prof.schemeEndTime());
        }
        return new CardDiscountPreview(effProf, sum, matched);
    }

    /**
     * v1.1.2 #3 按商品行精确判定是否与会员价同享：
     * 仅当某条与会员互斥的活动确实命中了该行（或老数据未记 itemIds）时才按互斥算，
     * 杜绝“另一分类叠互斥活动导致本行无关商品会员价被连坐清零”的倒挂 Bug。
     */
    public static boolean itemStacksWithMember(BarOrderDO order, Long itemId) {
        return itemStacksWithMember(order, itemId, null);
    }

    /** 1.6.0 #14 防自我叠加红线：若订单已直接挂了同一条 bar_promo，禁止方案折扣与自身再折上折 */
    public static boolean itemStacksWithMember(BarOrderDO order, Long itemId, Long schemePromoId) {
        List<BarOrderDO.AppliedPromo> list = BarPromoService.effectiveAppliedPromos(order);
        if (list.isEmpty()) {
            return false;
        }
        for (BarOrderDO.AppliedPromo ap : list) {
            boolean hitsItem = ap.getItemIds() == null || (itemId != null && ap.getItemIds().contains(itemId));
            if (schemePromoId != null && schemePromoId.equals(ap.getPromoId()) && hitsItem) {
                return false;
            }
            if (ap.getRule() != null && Boolean.TRUE.equals(ap.getRule().getStackWithMember())) {
                continue;
            }
            if (hitsItem) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSamePromoAlreadyApplied(BarOrderDO order, Long itemId, Long schemePromoId) {
        if (schemePromoId == null || order == null) {
            return false;
        }
        for (BarOrderDO.AppliedPromo ap : BarPromoService.effectiveAppliedPromos(order)) {
            if (schemePromoId.equals(ap.getPromoId())
                    && (ap.getItemIds() == null || (itemId != null && ap.getItemIds().contains(itemId)))) {
                return true;
            }
        }
        return false;
    }

    public int previewMemberPriceOffWithPromo(Long orderId, boolean enabled, Map<Long, Integer> itemPromoMap, Set<Long> memberExclItemIds) {
        return previewMemberPriceOffWithPromo(orderId, enabled, itemPromoMap, memberExclItemIds, null);
    }

    /**
     * Helium P1-4 + Carbon P0-3：支持传入候选叠加活动命中行映射 candidatePromoItemIds，
     * 精准拦截“未落库候选活动与会员等级方案折扣同源自我折上折”虚报，同时支持替换旧活动时正确释放原同源互斥。
     */
    public int previewMemberPriceOffWithPromo(Long orderId, boolean enabled, Map<Long, Integer> itemPromoMap,
                                              Set<Long> memberExclItemIds, Map<Long, List<Long>> candidatePromoItemIds) {
        if (!enabled || orderId == null) {
            return 0;
        }
        BarOrderDO order = orderMapper.selectById(orderId);
        BarMemberCardDO card = order != null && order.getMemberPriceCardId() != null
                ? memberCardMapper.selectById(order.getMemberPriceCardId()) : null;
        CardDiscountProfile prof = resolveCardDiscountProfile(card, orderBizDateOf(order));
        if (!prof.activeCard()) {
            return 0;
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId));
        Map<Long, Long> catMap = loadItemCategories(items, prof);
        Map<Long, BarOrderBatchDO> batchMap = loadItemBatches(items, prof);
        int sum = 0;
        for (BarOrderItemDO it : items) {
            int pOff = itemPromoMap == null ? 0 : Math.max(0, nz(itemPromoMap.get(it.getId())));
            boolean stackWithPromo = pOff > 0 && (memberExclItemIds == null || !memberExclItemIds.contains(it.getId()));
            sum = Math.addExact(sum, calcItemOffForProfile(order, it, pOff, prof, catMap, batchMap, stackWithPromo, candidatePromoItemIds));
        }
        return sum;
    }

    /**
     * 只读投影：在假定各明细 promoOff = itemPromoMap（null/缺项按 0）且启用状态为 enabled 时的整单 memberPriceOff。
     * Helium P0-6：同步适配卡价格类型、等级折扣/方案折扣与同享口径，杜绝校验与落库重算不一致。
     */
    public int previewMemberPriceOffWithPromo(Long orderId, boolean enabled, Map<Long, Integer> itemPromoMap) {
        return previewMemberPriceOffWithPromo(orderId, enabled, itemPromoMap, false);
    }

    public int previewMemberPriceOffWithPromo(Long orderId, boolean enabled, Map<Long, Integer> itemPromoMap, boolean stackWithPromo) {
        if (!enabled || orderId == null) {
            return 0;
        }
        BarOrderDO order = orderMapper.selectById(orderId);
        BarMemberCardDO card = order != null && order.getMemberPriceCardId() != null
                ? memberCardMapper.selectById(order.getMemberPriceCardId()) : null;
        CardDiscountProfile prof = resolveCardDiscountProfile(card, orderBizDateOf(order));
        if (!prof.activeCard()) {
            return 0;
        }
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId));
        Map<Long, Long> catMap = loadItemCategories(items, prof);
        Map<Long, BarOrderBatchDO> batchMap = loadItemBatches(items, prof);
        int sum = 0;
        for (BarOrderItemDO it : items) {
            int pOff = itemPromoMap == null ? 0 : Math.max(0, nz(itemPromoMap.get(it.getId())));
            sum = Math.addExact(sum, calcItemOffForProfile(order, it, pOff, prof, catMap, batchMap, stackWithPromo, null));
        }
        return sum;
    }

    /** 计算单条明细在启用会员价时应生效的 memberPriceOff（分）：仅替换 SKU 底价，不打折做法加价，与 promoOff 同行取更低不叠加 */
    public static int calcItemMemberOff(BarOrderItemDO it) {
        if (it == null) {
            return 0;
        }
        return calcItemMemberOffWithPromo(it, Math.max(0, nz(it.getPromoOff())));
    }

    public static int calcItemMemberOffWithPromo(BarOrderItemDO it, int promoOff) {
        if (it == null || BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
            return 0;
        }
        if (Boolean.TRUE.equals(it.getOpenGift())
                || (it.getCrossFrom() != null && !it.getCrossFrom().isBlank())) {
            return 0;
        }
        int chargeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
        if (chargeQty <= 0) {
            return 0;
        }
        Integer mp = it.getMemberUnitPrice();
        if (mp == null || mp <= 0) {
            return 0;
        }
        int orig = it.getOrigUnitPrice() != null
                ? it.getOrigUnitPrice()
                : Math.max(0, nz(it.getUnitPrice()) - nz(it.getRecipeExtraUnit()));
        if (mp >= orig) {
            return 0;
        }
        int rawOff = Math.multiplyExact(orig - mp, chargeQty);
        int safePromo = Math.max(0, promoOff);
        int effOff = Math.max(0, rawOff - safePromo);
        int cap = Math.max(0, nz(it.getAmount()) - safePromo);
        return Math.min(effOff, cap);
    }

    /**
     * 1.0.6 #9/#10（Boss 2A 防亏本规则）：
     * - 卡享会员价时计算 SKU 会员价优惠；卡享等级折扣（<100）时计算等级折扣优惠，两者取单一最高不折上折；
     * - 与预设/限时折扣活动相比：stackWithPromo=false（默认）严格互斥取最高不叠加；仅显式开启同享才在残额上叠加且不低于 0。
     */
    public static int calcItemMemberOffWithCard(BarOrderItemDO it, int promoOff, boolean useMemberPrice, int discountRate, boolean stackWithPromo) {
        if (it == null || BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
            return 0;
        }
        if (Boolean.TRUE.equals(it.getOpenGift())
                || (it.getCrossFrom() != null && !it.getCrossFrom().isBlank())) {
            return 0;
        }
        int chargeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
        if (chargeQty <= 0) {
            return 0;
        }
        int orig = it.getOrigUnitPrice() != null
                ? it.getOrigUnitPrice()
                : Math.max(0, nz(it.getUnitPrice()) - nz(it.getRecipeExtraUnit()));
        int skuOff = 0;
        if (useMemberPrice) {
            Integer mp = it.getMemberUnitPrice();
            if (mp != null && mp > 0 && mp < orig) {
                skuOff = Math.multiplyExact(orig - mp, chargeQty);
            }
        }
        int levelOff = 0;
        if (discountRate >= 10 && discountRate < 100) {
            int baseAmt = Math.multiplyExact(orig, chargeQty);
            levelOff = baseAmt - BarGrouponMath.afterRate(baseAmt, discountRate);
        }
        int rawOff = Math.max(skuOff, levelOff);
        if (rawOff <= 0) {
            return 0;
        }
        int safePromo = Math.max(0, promoOff);
        int cap = Math.max(0, nz(it.getAmount()) - safePromo);
        if (stackWithPromo) {
            // Helium P0-6：同享时严禁把原价减免线性相加（防 5 折+5 折=0 元）；等级折扣在活动折后残额上折上折，SKU会员价按比例/差额封顶残额
            int baseAmt = Math.multiplyExact(orig, chargeQty);
            int baseAfterPromo = Math.max(0, baseAmt - safePromo);
            int stackLevelOff = (discountRate >= 10 && discountRate < 100)
                    ? baseAfterPromo - BarGrouponMath.afterRate(baseAfterPromo, discountRate)
                    : 0;
            int stackSkuOff = 0;
            if (skuOff > 0 && baseAmt > 0) {
                stackSkuOff = (int) Math.min(skuOff, Math.round((double) skuOff * baseAfterPromo / baseAmt));
            }
            return Math.min(Math.max(stackSkuOff, stackLevelOff), cap);
        }
        int effOff = Math.max(0, rawOff - safePromo);
        return Math.min(effOff, cap);
    }

    /**
     * 4A Step 1：按明细 memberPayPolicy 快照（0/1/2/3）将整单单点净应收分配至 4 个整数分桶，低消补差归入 B1（仅本金）；
     * 同时按多拟阵精准扣除“非会员卡按品实付（含客人微信扫码自付）”对可刷桶的占用，杜绝 B0 扫码付清后赠金白嫖 B3 禁卡品。
     */
    public Buckets computeOrderBuckets(BarOrderDO order, BarPayService.Quote q) {
        List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()));
        int[] weights = new int[4];
        Map<Long, BarOrderItemDO> itemById = new HashMap<>(items.size() * 2);
        Map<Long, Integer> itemBaseById = new HashMap<>(items.size() * 2);
        boolean hasForbidden = false;
        boolean hasRestricted = false;
        for (BarOrderItemDO it : items) {
            itemById.put(it.getId(), it);
            if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                continue;
            }
            if (it.getCrossFrom() != null && !it.getCrossFrom().isBlank()) {
                continue;
            }
            int chargeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
            if (chargeQty <= 0) {
                continue;
            }
            int base = Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
            if (base <= 0) {
                continue;
            }
            itemBaseById.put(it.getId(), base);
            int p = clampPolicy(it.getMemberPayPolicy());
            weights[p] = Math.addExact(weights[p], base);
            if (p == BarOrderItemDO.MEMBER_PAY_FORBIDDEN) {
                hasForbidden = true;
                hasRestricted = true;
            } else if (p != BarOrderItemDO.MEMBER_PAY_ALL) {
                hasRestricted = true;
            }
        }
        int minDiff = Math.max(0, q.getMinDiff());
        int netNormal = Math.max(0, q.getPayable() - q.getGrouponAmount() - minDiff);
        int b0 = 0, b1 = 0, b2 = 0, b3 = 0;
        long wSum = (long) weights[0] + weights[1] + weights[2] + weights[3];
        if (netNormal > 0) {
            if (wSum > 0) {
                Map<Long, Integer> wMap = new LinkedHashMap<>();
                for (int i = 0; i < 4; i++) {
                    if (weights[i] > 0) {
                        wMap.put((long) i, weights[i]);
                    }
                }
                Map<Long, Integer> alloc = BarShareService.allocate(netNormal, wMap);
                b0 = alloc.getOrDefault(0L, 0);
                b1 = alloc.getOrDefault(1L, 0);
                b2 = alloc.getOrDefault(2L, 0);
                b3 = alloc.getOrDefault(3L, 0);
            } else {
                b0 = netNormal;
            }
        }
        // Carbon P0-2：统计非会员卡按品实付（含客人微信/支付宝扫码自付）对各桶的强制占用（多拟阵秩函数）
        int eAll = 0, eP = 0, eG = 0;
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, order.getId())
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
        Map<String, Integer> nonCardByMark = new LinkedHashMap<>();
        for (BarPaymentDO p : pays) {
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod())) {
                continue;
            }
            if (p.getMarkItems() == null || p.getMarkItems().isBlank()) {
                continue;
            }
            if (BarPayService.DEPOSIT_REMARK.equals(p.getRemark())) {
                continue;
            }
            int net = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
            if (net > 0) {
                nonCardByMark.merge(p.getMarkItems(), net, Integer::sum);
            }
        }
        Map<Long, List<Long>> swapLineage = null;
        for (Map.Entry<String, Integer> entry : nonCardByMark.entrySet()) {
            int net = entry.getValue();
            int[] s = new int[4];
            Set<Long> resolvedIds = new LinkedHashSet<>();
            for (String raw : entry.getKey().split(",")) {
                if (raw == null || raw.isBlank()) continue;
                Long id;
                try {
                    id = Long.valueOf(raw.trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (itemBaseById.containsKey(id)) {
                    resolvedIds.add(id);
                } else {
                    // Carbon P0-R2-2：穿透已审批高价换品作废原品的非卡 markItems 血缘，精准归集到当前有效新品桶
                    if (swapLineage == null) {
                        swapLineage = loadApprovedSwapLineage(order.getId());
                    }
                    resolveActiveSwapTargets(id, swapLineage, itemBaseById, resolvedIds);
                }
            }
            for (Long id : resolvedIds) {
                Integer base = itemBaseById.get(id);
                BarOrderItemDO it = itemById.get(id);
                if (base == null || base <= 0 || it == null) continue;
                int pol = clampPolicy(it.getMemberPayPolicy());
                s[pol] = Math.addExact(s[pol], base);
            }
            int sSum = s[0] + s[1] + s[2] + s[3];
            if (sSum <= 0) continue;
            // 若整单存在折扣使 netNormal < wSum，按比例折算该按品集合在整单净应收里的权重
            if (wSum > 0 && netNormal < wSum) {
                int targetS = (int) Math.min(netNormal, Math.round((double) sSum * netNormal / wSum));
                Map<Long, Integer> sm = new LinkedHashMap<>();
                for (int i = 0; i < 4; i++) if (s[i] > 0) sm.put((long) i, s[i]);
                Map<Long, Integer> sa = BarShareService.allocate(targetS, sm);
                s[0] = sa.getOrDefault(0L, 0);
                s[1] = sa.getOrDefault(1L, 0);
                s[2] = sa.getOrDefault(2L, 0);
                s[3] = sa.getOrDefault(3L, 0);
            }
            eAll = Math.addExact(eAll, Math.min(s[0] + s[1] + s[2], Math.max(0, net - s[3])));
            eP = Math.addExact(eP, Math.min(s[0] + s[1], Math.max(0, net - s[3] - s[2])));
            eG = Math.addExact(eG, Math.min(s[0] + s[2], Math.max(0, net - s[3] - s[1])));
        }
        eAll = Math.min(b0 + b1 + b2, eAll);
        eP = Math.min(b0 + b1, eP);
        eG = Math.min(b0 + b2, eG);
        // 低消补差归入 B1（仅本金）：放在非卡按品扣除之后加入，防非卡买单吃掉低消补差且防赠金白嫖低消
        if (minDiff > 0) {
            b1 = Math.addExact(b1, minDiff);
            hasRestricted = true;
        }
        return new Buckets(b0, b1, b2, b3, hasForbidden, hasRestricted, eAll, eP, eG);
    }

    /** 4A Step 1b：按品扣卡选中明细集的未缩放原始 4 桶计算（绝不按已付比例缩桶，防同批分次刷卡误拒） */
    public Buckets computeItemSelectionBuckets(List<BarOrderItemDO> selectedItems) {
        int[] weights = new int[4];
        boolean hasForbidden = false;
        boolean hasRestricted = false;
        for (BarOrderItemDO it : selectedItems) {
            int chargeQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
            if (chargeQty <= 0) continue;
            int lineVal = Boolean.TRUE.equals(it.getSwapDiffPending())
                    ? nz(it.getSwapDiffAmount())
                    : Math.max(0, nz(it.getUnitPrice()) * chargeQty - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
            if (lineVal <= 0) continue;
            int p = clampPolicy(it.getMemberPayPolicy());
            weights[p] = Math.addExact(weights[p], lineVal);
            if (p == BarOrderItemDO.MEMBER_PAY_FORBIDDEN) {
                hasForbidden = true;
                hasRestricted = true;
            } else if (p != BarOrderItemDO.MEMBER_PAY_ALL) {
                hasRestricted = true;
            }
        }
        return new Buckets(weights[0], weights[1], weights[2], weights[3], hasForbidden, hasRestricted);
    }

    /** 4A Step 2 & 3：Hall/多拟阵充要不等式闭式求解，1.5.0 #3/#4 支持等级扣款顺序与手填拆扣校验 */
    public static CardPayPlan solveCardPay(Buckets b, int pUsed, int gUsed, int availP, int availG, int due, Integer requestedAmount) {
        return solveCardPay(b, pUsed, gUsed, availP, availG, due, requestedAmount, 1, null, null);
    }

    public static CardPayPlan solveCardPay(
            Buckets b, int pUsed, int gUsed, int availP, int availG, int due, Integer requestedAmount,
            int deductMode, Integer reqFromPrincipal, Integer reqFromGift) {
        if (!checkBucketInvariants(b, pUsed, gUsed)) {
            return new CardPayPlan(0, 0, 0, 0, false, 0, 0,
                    "本单已扣会员卡金额超出当前可刷品项上限，请先退卡", false);
        }
        int capP = Math.max(0, b.maxP() - Math.max(0, pUsed));
        int capG = Math.max(0, b.maxG() - Math.max(0, gUsed));
        int capAll = Math.max(0, b.maxAll() - Math.max(0, pUsed) - Math.max(0, gUsed));
        return solveWithCaps(capAll, capP, capG, b.hasForbidden(), availP, availG, due, requestedAmount,
                deductMode, reqFromPrincipal, reqFromGift);
    }

    /**
     * 4A Step 3b（Carbon P1-2 + Helium P1-2）：按品扣卡联合求解选集与整单两组多拟阵约束，彻底消除顺序误拒与分次刷卡死锁。
     * - selB 为未缩放原始选集桶；selPUsed/selGUsed 为本批已扣会员卡；selNonCard 为本批已收现金/扫码（可灵活覆盖任意桶）
     * - ordB 为整单桶（已含非卡按品占用）；ordPUsed/ordGUsed 为整单已扣会员卡
     */
    public static CardPayPlan solveJointCardPay(
            Buckets selB, int selPUsed, int selGUsed, int selNonCard,
            Buckets ordB, int ordPUsed, int ordGUsed,
            int availP, int availG, int due, Integer requestedAmount) {
        return solveJointCardPay(selB, selPUsed, selGUsed, selNonCard, ordB, ordPUsed, ordGUsed,
                availP, availG, due, requestedAmount, 1, null, null);
    }

    public static CardPayPlan solveJointCardPay(
            Buckets selB, int selPUsed, int selGUsed, int selNonCard,
            Buckets ordB, int ordPUsed, int ordGUsed,
            int availP, int availG, int due, Integer requestedAmount,
            int deductMode, Integer reqFromPrincipal, Integer reqFromGift) {
        if (!checkBucketInvariants(ordB, ordPUsed, ordGUsed) || !checkBucketInvariants(selB, selPUsed, selGUsed)) {
            return new CardPayPlan(0, 0, 0, 0, false, 0, 0,
                    "本单已扣会员卡金额超出当前可刷品项上限，请先退卡", false);
        }
        int nonCard = Math.max(0, selNonCard);
        int selEAll = Math.min(selB.b0() + selB.b1() + selB.b2(), Math.max(0, nonCard - selB.b3()));
        int selEP = Math.min(selB.b0() + selB.b1(), Math.max(0, nonCard - selB.b3() - selB.b2()));
        int selEG = Math.min(selB.b0() + selB.b2(), Math.max(0, nonCard - selB.b3() - selB.b1()));
        int selCapP = Math.max(0, selB.b0() + selB.b1() - selEP - Math.max(0, selPUsed));
        int selCapG = Math.max(0, selB.b0() + selB.b2() - selEG - Math.max(0, selGUsed));
        int selCapAll = Math.max(0, selB.b0() + selB.b1() + selB.b2() - selEAll - Math.max(0, selPUsed) - Math.max(0, selGUsed));

        int ordCapP = Math.max(0, ordB.maxP() - Math.max(0, ordPUsed));
        int ordCapG = Math.max(0, ordB.maxG() - Math.max(0, ordGUsed));
        int ordCapAll = Math.max(0, ordB.maxAll() - Math.max(0, ordPUsed) - Math.max(0, ordGUsed));

        int capP = Math.min(selCapP, ordCapP);
        int capG = Math.min(selCapG, ordCapG);
        int capAll = Math.min(selCapAll, ordCapAll);
        return solveWithCaps(capAll, capP, capG, selB.hasForbidden() || ordB.hasForbidden(), availP, availG, due, requestedAmount,
                deductMode, reqFromPrincipal, reqFromGift);
    }

    /** 1.5.0 #3 无四桶限制场景（manualConsume）按等级扣款顺序求解 {fromPrincipal, fromGift} */
    public static int[] solveSimpleSplit(int amount, int availP, int availG, int deductMode) {
        CardPayPlan plan = solveWithCaps(amount, amount, amount, false, availP, availG, amount, amount, deductMode, null, null);
        if (!plan.valid()) {
            throw new IllegalStateException(plan.rejectReason() == null ? "余额不足" : plan.rejectReason());
        }
        return new int[]{plan.fromPrincipal(), plan.fromGift()};
    }

    /** 整数精确四舍五入乘除：round(a * b / den)，全程防 long 溢出（a>=0, b>=0, den>0） */
    public static long roundMulDiv(long a, long b, long den) {
        if (a <= 0L || b <= 0L || den <= 0L) {
            return 0L;
        }
        if (b > Long.MAX_VALUE / a) {
            java.math.BigInteger num = java.math.BigInteger.valueOf(a).multiply(java.math.BigInteger.valueOf(b));
            java.math.BigInteger d = java.math.BigInteger.valueOf(den);
            java.math.BigInteger[] qr = num.divideAndRemainder(d);
            java.math.BigInteger half = d.add(java.math.BigInteger.ONE).shiftRight(1);
            return qr[1].compareTo(half) >= 0 ? qr[0].add(java.math.BigInteger.ONE).longValueExact() : qr[0].longValueExact();
        }
        long num = a * b;
        long q = num / den;
        long r = num % den;
        return r >= (den + 1L) / 2L ? q + 1L : q;
    }

    private static CardPayPlan solveWithCaps(
            int capAll, int capP, int capG, boolean hasForbidden,
            int availP, int availG, int due, Integer requestedAmount,
            int deductMode, Integer reqFromPrincipal, Integer reqFromGift) {
        long safeDue = Math.max(0L, due);
        long safeP = Math.max(0L, availP);
        long safeG = Math.max(0L, availG);
        long safeCapAll = Math.max(0L, capAll);
        long safeCapP = Math.max(0L, capP);
        long safeCapG = Math.max(0L, capG);
        long maxPayLong = Math.min(safeDue, Math.min(safeCapAll, Math.min(safeP, safeCapP) + Math.min(safeG, safeCapG)));
        int maxPayable = (int) Math.min(Integer.MAX_VALUE, maxPayLong);

        long target = requestedAmount == null ? maxPayLong : requestedAmount.longValue();
        if (requestedAmount != null && target <= 0L) {
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                    "扣款金额须大于 0", false);
        }
        if (target <= 0L) {
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                    hasForbidden && capAll == 0 ? "本单商品全部禁止使用会员卡支付" : "当前无可用会员卡扣款额度", false);
        }
        if (target > safeDue) {
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                    "扣款金额不能超过本笔待付 ¥" + yuanLong(safeDue), false);
        }
        if (safeP + safeG < target) {
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                    "卡里余额不够，还有 " + yuanLong(safeP + safeG) + " 元", true);
        }
        if (target > safeCapAll) {
            long allow = Math.min(safeDue, safeCapAll);
            String msg = allow <= 0L
                    ? "本单商品禁止使用会员卡支付，请改用微信/支付宝/现金"
                    : "本单含禁会员卡商品，会员卡最多可付 ¥" + yuanLong(allow) + "，余款请用其他方式";
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0, msg, false);
        }
        long pMinL = Math.max(0L, Math.max(target - safeG, target - safeCapG));
        long pMaxL = Math.min(target, Math.min(safeP, safeCapP));
        if (pMinL > pMaxL) {
            String msg = safeP < target - Math.min(safeG, safeCapG)
                    ? "本单含仅限本金商品，卡内本金不足（本单最多可刷会员卡 ¥" + yuan(maxPayable) + "）"
                    : "本单含仅限赠金商品，卡内赠金不足（本单最多可刷会员卡 ¥" + yuan(maxPayable) + "）";
            return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0, msg, false);
        }
        int pMin = (int) pMinL;
        int pMax = (int) pMaxL;

        // 1.5.0 #4：手填本金/赠金拆分（支持双传或单传自动补全，强验合法区间 [pMin, pMax]）
        if (reqFromPrincipal != null || reqFromGift != null) {
            long fp;
            long fg;
            if (reqFromPrincipal != null && reqFromGift != null) {
                fp = reqFromPrincipal.longValue();
                fg = reqFromGift.longValue();
            } else if (reqFromPrincipal != null) {
                fp = reqFromPrincipal.longValue();
                fg = target - fp;
            } else {
                fg = reqFromGift.longValue();
                fp = target - fg;
            }
            if (fp < 0L || fg < 0L) {
                return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                        "扣本金与扣赠金金额不能为负数", false, pMin, pMax);
            }
            if (fp + fg != target) {
                return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                        "扣本金与扣赠金之和须等于本次扣款金额 ¥" + yuanLong(target), false, pMin, pMax);
            }
            if (fp > safeP) {
                return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                        "扣本金超出卡内本金余额（可用 ¥" + yuanLong(safeP) + "）", false, pMin, pMax);
            }
            if (fg > safeG) {
                return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                        "扣赠金超出卡内赠金余额（可用 ¥" + yuanLong(safeG) + "）", false, pMin, pMax);
            }
            if (fp < pMinL || fp > pMaxL) {
                return new CardPayPlan(maxPayable, capAll, capP, capG, false, 0, 0,
                        "按本单限卡规则，扣本金须在 ¥" + yuan(pMin) + " ~ ¥" + yuan(pMax) + " 之间", false, pMin, pMax);
            }
            return new CardPayPlan(maxPayable, capAll, capP, capG, true, (int) fp, (int) fg, null, false, pMin, pMax);
        }

        // 1.5.0 #3：按会员等级扣款顺序在多拟阵合法区间 [pMin, pMax] 内求解
        long fromPL;
        if (deductMode == 2) {
            fromPL = pMinL;
        } else if (deductMode == 3) {
            long totalBal = safeP + safeG;
            // 1.5.3 #3（Carbon P2-3）：会员按比例扣余额默认直接向上进位到整元（精确整数向上除法，消除先舍入到分再进位在 <0.5 分边界回落），再截断至合法区间 [pMinL, pMaxL]
            long ceilYuanP;
            if (totalBal <= 0L) {
                ceilYuanP = pMaxL;
            } else if (target <= 0L || safeP <= 0L) {
                ceilYuanP = 0L;
            } else {
                java.math.BigInteger num = java.math.BigInteger.valueOf(target).multiply(java.math.BigInteger.valueOf(safeP));
                java.math.BigInteger den = java.math.BigInteger.valueOf(totalBal).multiply(java.math.BigInteger.valueOf(100L));
                java.math.BigInteger yuanCeil = num.add(den.subtract(java.math.BigInteger.ONE)).divide(den);
                ceilYuanP = yuanCeil.multiply(java.math.BigInteger.valueOf(100L)).longValueExact();
            }
            fromPL = Math.max(pMinL, Math.min(pMaxL, ceilYuanP));
        } else {
            fromPL = pMaxL;
        }
        int fromP = (int) fromPL;
        int fromG = (int) (target - fromPL);
        return new CardPayPlan(maxPayable, capAll, capP, capG, true, fromP, fromG, null, false, pMin, pMax);
    }

    /** 4A Step 4：校验历史已扣 (pUsed, gUsed) 是否仍严格满足当前订单 4 桶的 3 条充要不等式（防退品/改价击穿限卡红线） */
    public static boolean checkBucketInvariants(Buckets b, int pUsed, int gUsed) {
        int p = Math.max(0, pUsed);
        int g = Math.max(0, gUsed);
        if (p == 0 && g == 0) {
            return true;
        }
        return p <= b.maxP()
                && g <= b.maxG()
                && p + g <= b.maxAll();
    }

    public static int clampPolicy(Integer policy) {
        if (policy == null) return BarOrderItemDO.MEMBER_PAY_ALL;
        return (policy >= 0 && policy <= 3) ? policy : BarOrderItemDO.MEMBER_PAY_ALL;
    }

    private Map<Long, List<Long>> loadApprovedSwapLineage(Long orderId) {
        Map<Long, List<Long>> edges = new HashMap<>();
        List<BarVoidRequestDO> swaps = voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getOrderId, orderId)
                .eq(BarVoidRequestDO::getReqType, BarVoidRequestDO.TYPE_SWAP)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_APPROVED)
                .orderByAsc(BarVoidRequestDO::getId));
        for (BarVoidRequestDO req : swaps) {
            List<Long> oldIds = new ArrayList<>();
            List<Long> newIds = new ArrayList<>();
            if (req.getExtraJson() != null && !req.getExtraJson().isBlank()) {
                try {
                    JSONObject obj = JSONUtil.parseObj(req.getExtraJson());
                    JSONArray olds = obj.getJSONArray("oldItems");
                    if (olds != null) {
                        for (int i = 0; i < olds.size(); i++) {
                            JSONObject o = olds.getJSONObject(i);
                            if (o != null && o.getLong("itemId") != null) oldIds.add(o.getLong("itemId"));
                        }
                    }
                    JSONArray news = obj.getJSONArray("newItems");
                    if (news != null) {
                        for (int i = 0; i < news.size(); i++) {
                            JSONObject n = news.getJSONObject(i);
                            if (n != null && n.getLong("newItemId") != null) newIds.add(n.getLong("newItemId"));
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (oldIds.isEmpty() && req.getItemId() != null) {
                oldIds.add(req.getItemId());
            }
            if (newIds.isEmpty() && req.getSwapNewItemId() != null) {
                newIds.add(req.getSwapNewItemId());
            }
            for (Long oid : oldIds) {
                edges.computeIfAbsent(oid, k -> new ArrayList<>()).addAll(newIds);
            }
        }
        return edges;
    }

    private static void resolveActiveSwapTargets(Long startId, Map<Long, List<Long>> edges,
                                                 Map<Long, Integer> activeBaseById, Set<Long> out) {
        if (edges == null || edges.isEmpty() || startId == null) {
            return;
        }
        Queue<Long> q = new ArrayDeque<>();
        Set<Long> visited = new HashSet<>();
        q.add(startId);
        visited.add(startId);
        while (!q.isEmpty()) {
            Long cur = q.poll();
            List<Long> nexts = edges.get(cur);
            if (nexts == null) continue;
            for (Long nxt : nexts) {
                if (nxt == null || !visited.add(nxt)) continue;
                if (activeBaseById.containsKey(nxt)) {
                    out.add(nxt);
                } else {
                    q.add(nxt);
                }
            }
        }
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static String yuan(int fen) {
        return yuanLong(fen);
    }

    private static String yuanLong(long fen) {
        return fen % 100L == 0L ? String.valueOf(fen / 100L) : String.format("%.2f", fen / 100.0);
    }
}
