package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableRuleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableRuleDO.MandatoryItem;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableRuleDO.QtyLimitItem;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableRuleMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.12 Part B2（新增#5b）：桌台级商品规则服务。
 * 统一管理三类桌台规则（严格按 tenant_id 隔离，批量写入按 table_id ASC 锁表防死锁）：
 * 1) 桌台限制可见（0 不限 / 1 仅所选可见白名单 / 2 隐藏所选黑名单）
 * 2) 开台必点（支持按桌台固定份数、按开台人数倍乘、或两者同时叠加）
 * 3) 桌台限点（单品在座最大点单份数，支持多桌多品批量保存，锁单内原子防超点）
 */
@Service
public class BarTableRuleService {

    public static final int MAX_BATCH_TABLES = 200;
    public static final int MAX_VISIBLE_PRODUCTS = 500;
    public static final int MAX_MANDATORY_ITEMS = 50;
    public static final int MAX_QTY_LIMITS = 200;

    @Resource
    private BarTableRuleMapper ruleMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarCatalogService catalogService;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarRecipeService recipeService;
    @Resource
    private BarComboService comboService;

    @Data
    public static class TableRuleVO {
        private Long tableId;
        private Integer visibleMode;
        private List<Long> visibleProductIds;
        private List<MandatoryItem> mandatoryItems;
        private List<QtyLimitItem> qtyLimits;
    }

    @Data
    public static class BatchSaveReq {
        private List<Long> tableIds;
        /** 局部覆写开关：当三个开关均为 null 时视为全部更新；否则仅更新为 true 的部分，保留未勾选的旧规则 */
        private Boolean patchVisible;
        private Boolean patchMandatory;
        private Boolean patchLimits;
        private Integer visibleMode;
        private List<Long> visibleProductIds;
        private List<MandatoryItem> mandatoryItems;
        private List<QtyLimitItem> qtyLimits;
    }

    public List<TableRuleVO> listAllRules() {
        List<BarTableRuleDO> list = ruleMapper.selectList(new LambdaQueryWrapperX<BarTableRuleDO>()
                .orderByAsc(BarTableRuleDO::getTableId));
        if (CollUtil.isEmpty(list)) return List.of();
        return list.stream().map(this::toVO).toList();
    }

    public BarTableRuleDO getRule(Long tableId) {
        if (tableId == null) return null;
        return ruleMapper.selectOne(new LambdaQueryWrapperX<BarTableRuleDO>()
                .eq(BarTableRuleDO::getTableId, tableId)
                .last("LIMIT 1"));
    }

    public boolean isProductVisible(BarTableRuleDO rule, Long productId) {
        if (rule == null || productId == null) return true;
        int mode = rule.getVisibleMode() == null ? BarTableRuleDO.VISIBLE_ALL : rule.getVisibleMode();
        if (mode == BarTableRuleDO.VISIBLE_ALL) return true;
        List<Long> ids = rule.parseVisibleProductIds();
        if (mode == BarTableRuleDO.VISIBLE_ONLY) {
            return ids.contains(productId);
        }
        if (mode == BarTableRuleDO.VISIBLE_HIDE) {
            return !ids.contains(productId);
        }
        return true;
    }

    public Map<Long, Integer> maxQtyMap(BarTableRuleDO rule) {
        if (rule == null) return Map.of();
        List<QtyLimitItem> limits = rule.parseQtyLimits();
        if (CollUtil.isEmpty(limits)) return Map.of();
        Map<Long, Integer> out = new LinkedHashMap<>();
        for (QtyLimitItem it : limits) {
            if (it != null && it.getProductId() != null && it.getMaxQty() != null && it.getMaxQty() > 0) {
                out.put(it.getProductId(), it.getMaxQty());
            }
        }
        return out;
    }

    /**
     * 批量保存桌台商品规则：
     * 1) 严格校验全部 tableIds 与 productIds 归属当前租户；
     * 2) 按 table_id ASC 对 bar_table 加 FOR UPDATE，确保同桌并发保存有序串行且不死锁；
     * 3) 支持局部覆写（例如批量给 10 张桌设桌台限点时，不清空各桌原有的可见限制或开台必点）。
     */
    @Transactional(rollbackFor = Exception.class)
    public int batchSaveRules(BatchSaveReq req) {
        if (req == null || CollUtil.isEmpty(req.getTableIds())) {
            throw exception(TABLE_RULE_INVALID, "请至少选择一张桌台");
        }
        TreeSet<Long> sortedTableIds = new TreeSet<>();
        for (Long tid : req.getTableIds()) {
            if (tid == null || tid <= 0) {
                throw exception(TABLE_RULE_INVALID, "桌台编号无效");
            }
            sortedTableIds.add(tid);
        }
        if (sortedTableIds.size() > MAX_BATCH_TABLES) {
            throw exception(TABLE_RULE_INVALID, "单次批量设置最多选择 " + MAX_BATCH_TABLES + " 张桌台");
        }
        boolean allNull = req.getPatchVisible() == null && req.getPatchMandatory() == null && req.getPatchLimits() == null;
        boolean doVisible = allNull || Boolean.TRUE.equals(req.getPatchVisible());
        boolean doMandatory = allNull || Boolean.TRUE.equals(req.getPatchMandatory());
        boolean doLimits = allNull || Boolean.TRUE.equals(req.getPatchLimits());
        if (!doVisible && !doMandatory && !doLimits) {
            throw exception(TABLE_RULE_INVALID, "请至少选择一项要保存的桌台规则");
        }

        // 1. 按 id ASC 锁定当前租户下的全部目标桌台，既验权又串行化并发 upsert
        List<BarTableDO> lockedTables = tableMapper.selectList(new LambdaQueryWrapperX<BarTableDO>()
                .in(BarTableDO::getId, sortedTableIds)
                .orderByAsc(BarTableDO::getId)
                .last("FOR UPDATE"));
        if (lockedTables.size() != sortedTableIds.size()) {
            throw exception(TABLE_NOT_EXISTS);
        }

        // 2. 校验与归一化各段入参，并收集全部涉及的 productId 做租户归属核验
        Set<Long> referencedProductIds = new LinkedHashSet<>();

        int normVisibleMode = BarTableRuleDO.VISIBLE_ALL;
        List<Long> normVisibleIds = List.of();
        if (doVisible) {
            normVisibleMode = req.getVisibleMode() == null ? BarTableRuleDO.VISIBLE_ALL : req.getVisibleMode();
            if (normVisibleMode != BarTableRuleDO.VISIBLE_ALL
                    && normVisibleMode != BarTableRuleDO.VISIBLE_ONLY
                    && normVisibleMode != BarTableRuleDO.VISIBLE_HIDE) {
                throw exception(TABLE_RULE_INVALID, "桌台可见模式不对");
            }
            if (normVisibleMode != BarTableRuleDO.VISIBLE_ALL && CollUtil.isNotEmpty(req.getVisibleProductIds())) {
                LinkedHashSet<Long> uniq = new LinkedHashSet<>();
                for (Long pid : req.getVisibleProductIds()) {
                    if (pid == null || pid <= 0) {
                        throw exception(TABLE_RULE_INVALID, "所选商品编号无效");
                    }
                    uniq.add(pid);
                }
                if (uniq.size() > MAX_VISIBLE_PRODUCTS) {
                    throw exception(TABLE_RULE_INVALID, "单桌最多配置 " + MAX_VISIBLE_PRODUCTS + " 款可见/隐藏商品");
                }
                normVisibleIds = new ArrayList<>(uniq);
                referencedProductIds.addAll(normVisibleIds);
            }
        }

        List<MandatoryItem> normMandatory = List.of();
        if (doMandatory && CollUtil.isNotEmpty(req.getMandatoryItems())) {
            if (req.getMandatoryItems().size() > MAX_MANDATORY_ITEMS) {
                throw exception(TABLE_RULE_INVALID, "开台必点最多配置 " + MAX_MANDATORY_ITEMS + " 款商品");
            }
            Set<Long> seen = new LinkedHashSet<>();
            List<MandatoryItem> clean = new ArrayList<>();
            for (MandatoryItem raw : req.getMandatoryItems()) {
                if (raw == null || raw.getProductId() == null || raw.getProductId() <= 0) {
                    throw exception(TABLE_RULE_INVALID, "开台必点商品编号无效");
                }
                if (!seen.add(raw.getProductId())) {
                    throw exception(TABLE_RULE_INVALID, "开台必点存在重复商品，请合并后再保存");
                }
                boolean byTable = Boolean.TRUE.equals(raw.getByTable());
                boolean byGuest = Boolean.TRUE.equals(raw.getByGuest());
                if (!byTable && !byGuest) {
                    throw exception(TABLE_RULE_INVALID, "开台必点须至少勾选「按桌台」或「按人数」");
                }
                int tq = byTable ? (raw.getTableQty() == null ? 0 : raw.getTableQty()) : 0;
                int gq = byGuest ? (raw.getGuestQty() == null ? 0 : raw.getGuestQty()) : 0;
                if (byTable && (tq < 1 || tq > 99)) {
                    throw exception(TABLE_RULE_INVALID, "按桌台必点份数须在 1 到 99 之间");
                }
                if (byGuest && (gq < 1 || gq > 99)) {
                    throw exception(TABLE_RULE_INVALID, "按人数必点份数须在 1 到 99 之间");
                }
                MandatoryItem m = new MandatoryItem();
                m.setProductId(raw.getProductId());
                m.setByTable(byTable);
                m.setTableQty(byTable ? tq : 0);
                m.setByGuest(byGuest);
                m.setGuestQty(byGuest ? gq : 0);
                clean.add(m);
                referencedProductIds.add(raw.getProductId());
            }
            normMandatory = clean;
        }

        List<QtyLimitItem> normLimits = List.of();
        if (doLimits && CollUtil.isNotEmpty(req.getQtyLimits())) {
            if (req.getQtyLimits().size() > MAX_QTY_LIMITS) {
                throw exception(TABLE_RULE_INVALID, "桌台限点最多配置 " + MAX_QTY_LIMITS + " 款商品");
            }
            Set<Long> seen = new LinkedHashSet<>();
            List<QtyLimitItem> clean = new ArrayList<>();
            for (QtyLimitItem raw : req.getQtyLimits()) {
                if (raw == null || raw.getProductId() == null || raw.getProductId() <= 0) {
                    throw exception(TABLE_RULE_INVALID, "桌台限点商品编号无效");
                }
                if (!seen.add(raw.getProductId())) {
                    throw exception(TABLE_RULE_INVALID, "桌台限点存在重复商品，请合并后再保存");
                }
                int maxQty = raw.getMaxQty() == null ? 0 : raw.getMaxQty();
                if (maxQty < 1 || maxQty > 999) {
                    throw exception(TABLE_RULE_INVALID, "桌台限点份数须在 1 到 999 之间");
                }
                QtyLimitItem q = new QtyLimitItem();
                q.setProductId(raw.getProductId());
                q.setMaxQty(maxQty);
                clean.add(q);
                referencedProductIds.add(raw.getProductId());
            }
            normLimits = clean;
        }

        if (!referencedProductIds.isEmpty()) {
            List<BarProductDO> foundProducts = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .in(BarProductDO::getId, referencedProductIds));
            if (foundProducts.size() != referencedProductIds.size()) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
        }

        // 3. 查询已有规则行并按表逐条 upsert（已按 table_id ASC 持 bar_table 锁，不会撞唯一键）
        Map<Long, BarTableRuleDO> existingByTable = ruleMapper.selectList(new LambdaQueryWrapperX<BarTableRuleDO>()
                        .in(BarTableRuleDO::getTableId, sortedTableIds)
                        .orderByAsc(BarTableRuleDO::getTableId)
                        .last("FOR UPDATE"))
                .stream()
                .collect(Collectors.toMap(BarTableRuleDO::getTableId, r -> r, (a, b) -> a));

        String visibleJson = normVisibleIds.isEmpty() ? null : JSONUtil.toJsonStr(normVisibleIds);
        String mandatoryJson = normMandatory.isEmpty() ? null : JSONUtil.toJsonStr(normMandatory);
        String limitsJson = normLimits.isEmpty() ? null : JSONUtil.toJsonStr(normLimits);

        for (Long tid : sortedTableIds) {
            BarTableRuleDO existing = existingByTable.get(tid);
            if (existing == null) {
                BarTableRuleDO row = new BarTableRuleDO();
                row.setTableId(tid);
                row.setVisibleMode(doVisible ? normVisibleMode : BarTableRuleDO.VISIBLE_ALL);
                row.setVisibleProductIds(doVisible ? visibleJson : null);
                row.setMandatoryItems(doMandatory ? mandatoryJson : null);
                row.setQtyLimits(doLimits ? limitsJson : null);
                ruleMapper.insert(row);
            } else {
                BarTableRuleDO upd = new BarTableRuleDO();
                upd.setId(existing.getId());
                upd.setVisibleMode(doVisible ? normVisibleMode : existing.getVisibleMode());
                upd.setVisibleProductIds(doVisible ? visibleJson : existing.getVisibleProductIds());
                upd.setMandatoryItems(doMandatory ? mandatoryJson : existing.getMandatoryItems());
                upd.setQtyLimits(doLimits ? limitsJson : existing.getQtyLimits());
                // 使用 LambdaUpdateWrapper 显式写入可清空的 JSON 字段（避免 NOT_NULL 更新策略忽略 null）
                ruleMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarTableRuleDO>()
                        .eq(BarTableRuleDO::getId, existing.getId())
                        .set(BarTableRuleDO::getVisibleMode, upd.getVisibleMode())
                        .set(BarTableRuleDO::getVisibleProductIds, upd.getVisibleProductIds())
                        .set(BarTableRuleDO::getMandatoryItems, upd.getMandatoryItems())
                        .set(BarTableRuleDO::getQtyLimits, upd.getQtyLimits()));
            }
        }
        return sortedTableIds.size();
    }

    /**
     * 在 BarOrderService.placeOrder / BarVoidApprovalService 锁单（bar_order FOR UPDATE）内原子校验：
     * 1) 桌台可见限制（白名单/黑名单）；
     * 2) 桌台限点数量（已点自费有效未退份数 + 本轮份数 <= maxQty；排除开台例送、跨桌受赠与赠饮/商品券核销份数）。
     */
    public void validateOrderItemsInTx(BarOrderDO order, Map<Long, Integer> batchQtyByProduct, Map<Long, BarProductDO> prodCache) {
        validateOrderItemsInTx(order, batchQtyByProduct, prodCache, null);
    }

    public void validateOrderItemsInTx(BarOrderDO order, Map<Long, Integer> batchQtyByProduct,
                                       Map<Long, BarProductDO> prodCache, Map<Long, Integer> releasedQtyByProduct) {
        if (order == null || order.getTableId() == null || order.getTableId() <= 0L || CollUtil.isEmpty(batchQtyByProduct)) {
            return;
        }
        BarTableRuleDO rule = getRule(order.getTableId());
        if (rule == null) {
            return;
        }
        // 1. 桌台限制可见校验
        int visMode = rule.getVisibleMode() == null ? BarTableRuleDO.VISIBLE_ALL : rule.getVisibleMode();
        if (visMode == BarTableRuleDO.VISIBLE_ONLY || visMode == BarTableRuleDO.VISIBLE_HIDE) {
            Set<Long> visSet = new HashSet<>(rule.parseVisibleProductIds());
            for (Long pid : batchQtyByProduct.keySet()) {
                boolean ok = visMode == BarTableRuleDO.VISIBLE_ONLY ? visSet.contains(pid) : !visSet.contains(pid);
                if (!ok) {
                    throw exception(TABLE_PRODUCT_HIDDEN, resolveProductName(pid, prodCache));
                }
            }
        }
        // 2. 桌台限点校验（在 bar_order FOR UPDATE 锁内统计当前单自费有效份数，天然并发安全）
        Map<Long, Integer> limitMap = maxQtyMap(rule);
        if (limitMap.isEmpty()) {
            return;
        }
        List<Long> hitPids = batchQtyByProduct.keySet().stream().filter(limitMap::containsKey).toList();
        if (hitPids.isEmpty()) {
            return;
        }
        Map<Long, Integer> alreadyByProd = new HashMap<>();
        List<BarOrderItemDO> existingItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .in(BarOrderItemDO::getProductId, hitPids)
                .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_NORMAL));
        for (BarOrderItemDO it : existingItems) {
            // 1.0.12-rc2 P2-1：排除开台例送、邻桌跨桌赠酒与店员赠饮/商品券核销份数，不让赠品挤占客人正常购买限额
            if (Boolean.TRUE.equals(it.getOpenGift()) || cn.hutool.core.util.StrUtil.isNotBlank(it.getCrossFrom())) {
                continue;
            }
            int live = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity())
                    - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity())
                    - (it.getGiftQuantity() == null ? 0 : it.getGiftQuantity()));
            if (live > 0) {
                alreadyByProd.merge(it.getProductId(), live, BarOrderService::safeAddQty);
            }
        }
        for (Long pid : hitPids) {
            int maxQty = limitMap.get(pid);
            int released = releasedQtyByProduct == null ? 0 : Math.max(0, releasedQtyByProduct.getOrDefault(pid, 0));
            int already = Math.max(0, alreadyByProd.getOrDefault(pid, 0) - released);
            int adding = batchQtyByProduct.getOrDefault(pid, 0);
            if ((long) already + adding > maxQty) {
                int canMore = Math.max(0, maxQty - already);
                throw exception(TABLE_PRODUCT_LIMIT_EXCEEDED, resolveProductName(pid, prodCache), maxQty, already, canMore);
            }
        }
    }

    /**
     * 计算开台必点下单清单（仅在店员正式开台时调用，自动过滤已下架/估清/不可售商品，不因单品异常阻断正常开台）。
     * 份数公式：(byTable ? tableQty : 0) + (byGuest ? guestQty * Math.max(1, guests) : 0)
     */
    public List<BarOrderService.PlaceItem> buildMandatoryPlaceItems(BarTableDO table, Integer guests) {
        if (table == null || table.getId() == null) return List.of();
        BarTableRuleDO rule = getRule(table.getId());
        if (rule == null) return List.of();
        List<MandatoryItem> mandList = rule.parseMandatoryItems();
        if (CollUtil.isEmpty(mandList)) return List.of();
        int effGuests = Math.max(1, guests == null ? 1 : guests);

        Set<Long> pids = mandList.stream()
                .map(MandatoryItem::getProductId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (pids.isEmpty()) return List.of();

        Map<Long, BarProductDO> prodMap = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                        .in(BarProductDO::getId, pids))
                .stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        if (prodMap.isEmpty()) return List.of();

        Map<Long, List<BarProductSkuDO>> skuMap = catalogService.listSkusByProductIds(prodMap.keySet());
        List<BarProductSkuDO> allSkus = skuMap.values().stream().flatMap(List::stream).toList();
        Map<Long, BarSoldoutService.EffectiveState> soldMap = soldoutService.effectiveMap(allSkus, prodMap);
        Map<Long, List<BarRecipeService.RecipeGroupVO>> recipeMap = recipeService.mapGroupsByProductIds(prodMap.keySet());
        List<BarProductDO> combos = prodMap.values().stream()
                .filter(p -> Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO))
                .toList();
        Map<Long, BarComboService.ComboMeta> comboMap = combos.isEmpty() ? Map.of() : comboService.hydrateCombos(combos);

        List<BarOrderService.PlaceItem> out = new ArrayList<>();
        for (MandatoryItem m : mandList) {
            if (m == null || m.getProductId() == null) continue;
            int tq = Boolean.TRUE.equals(m.getByTable()) ? Math.max(0, m.getTableQty() == null ? 0 : m.getTableQty()) : 0;
            int gq = Boolean.TRUE.equals(m.getByGuest()) ? Math.max(0, m.getGuestQty() == null ? 0 : m.getGuestQty()) * effGuests : 0;
            int qty = Math.min(999, tq + gq);
            if (qty <= 0) continue;

            BarProductDO p = prodMap.get(m.getProductId());
            if (p == null || Objects.equals(p.getStatus(), BarProductDO.STATUS_OFF)
                    || Boolean.FALSE.equals(p.getAllowSale())) {
                continue;
            }
            Long pickedSkuId = null;
            if (Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
                BarComboService.ComboMeta cm = comboMap.get(p.getId());
                if (cm == null || !cm.isAvailable() || cm.isDefaultSoldOut()) {
                    continue;
                }
            } else {
                List<BarProductSkuDO> skus = skuMap.getOrDefault(p.getId(), List.of());
                if (!skus.isEmpty()) {
                    BarProductSkuDO cand = skus.stream()
                            .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF)
                                    && !Boolean.FALSE.equals(s.getSellable()))
                            .filter(s -> {
                                BarSoldoutService.EffectiveState st = soldMap.getOrDefault(s.getId(), BarSoldoutService.EffectiveState.NORMAL);
                                return !st.isSoldOut() && (st.getRemainQty() == null || st.getRemainQty() >= qty);
                            })
                            .findFirst()
                            .orElse(null);
                    if (cand == null) continue;
                    pickedSkuId = cand.getId();
                } else if (!Objects.equals(p.getStatus(), BarProductDO.STATUS_ON_SALE)) {
                    continue;
                }
            }

            BarOrderService.PlaceItem pi = new BarOrderService.PlaceItem();
            pi.setProductId(p.getId());
            pi.setSkuId(pickedSkuId);
            pi.setQuantity(qty);
            // 若该必点商品挂载了必选做法组，自动补选默认做法（无默认选第一项），防止必点落单被必选做法拦截
            List<BarRecipeService.RecipeGroupVO> rgs = recipeMap.getOrDefault(p.getId(), List.of());
            if (!rgs.isEmpty()) {
                List<Long> optIds = new ArrayList<>();
                for (BarRecipeService.RecipeGroupVO rg : rgs) {
                    if (Boolean.TRUE.equals(rg.getRequired()) && CollUtil.isNotEmpty(rg.getOptions())) {
                        BarRecipeService.RecipeOptionVO chosen = rg.getOptions().stream()
                                .filter(o -> Boolean.TRUE.equals(o.getIsDefault()))
                                .findFirst()
                                .orElse(rg.getOptions().get(0));
                        if (chosen != null && chosen.getId() != null) {
                            optIds.add(chosen.getId());
                        }
                    }
                }
                if (!optIds.isEmpty()) {
                    pi.setRecipeOptionIds(optIds);
                }
            }
            out.add(pi);
        }
        // 1.0.12-rc2 P1-2：按主 skuId ASC（nullsLast）排序，确保整批与逐项降级循环均严格对齐全局 bar_sku_soldout(sku_id ASC) 锁序
        out.sort(Comparator.comparing(BarOrderService.PlaceItem::getSkuId, Comparator.nullsLast(Long::compareTo))
                .thenComparing(BarOrderService.PlaceItem::getProductId, Comparator.nullsLast(Long::compareTo)));
        return out;
    }

    /**
     * 1.0.12-rc2 P1-2：汇总开台必点清单涉及的全部 SKU ID（含单品 skuId 与店内套餐父/默认子杯 skuId），
     * 供 BarOrderService.open 在调用例送与必点前按全局 sku_id ASC 一次性预锁 bar_sku_soldout。
     */
    public Set<Long> collectMandatorySkuIds(List<BarOrderService.PlaceItem> mandItems) {
        if (CollUtil.isEmpty(mandItems)) return Set.of();
        TreeSet<Long> out = new TreeSet<>();
        Set<Long> pids = new LinkedHashSet<>();
        for (BarOrderService.PlaceItem pi : mandItems) {
            if (pi == null) continue;
            if (pi.getSkuId() != null && pi.getSkuId() > 0) {
                out.add(pi.getSkuId());
            }
            if (pi.getProductId() != null && pi.getProductId() > 0) {
                pids.add(pi.getProductId());
            }
        }
        if (pids.isEmpty()) return out;
        List<BarProductDO> prods = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, pids));
        List<BarProductDO> combos = prods.stream()
                .filter(p -> Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO))
                .toList();
        if (!combos.isEmpty()) {
            Map<Long, List<BarProductSkuDO>> comboSkus = catalogService.listSkusByProductIds(
                    combos.stream().map(BarProductDO::getId).collect(Collectors.toSet()));
            comboSkus.values().stream().flatMap(List::stream)
                    .filter(s -> s != null && s.getId() != null && s.getId() > 0)
                    .forEach(s -> out.add(s.getId()));
            Map<Long, BarComboService.ComboMeta> metaMap = comboService.hydrateCombos(combos);
            for (BarComboService.ComboMeta cm : metaMap.values()) {
                if (cm == null || cm.getGroups() == null) continue;
                for (BarComboService.ComboGroupResp g : cm.getGroups()) {
                    if (g == null || g.getItems() == null) continue;
                    for (BarComboService.ComboItemResp ci : g.getItems()) {
                        if (ci != null && ci.getSkuId() != null && ci.getSkuId() > 0) {
                            out.add(ci.getSkuId());
                        }
                    }
                }
            }
        }
        return out;
    }

    private String resolveProductName(Long productId, Map<Long, BarProductDO> prodCache) {
        if (prodCache != null && prodCache.containsKey(productId)) {
            BarProductDO p = prodCache.get(productId);
            if (p != null && p.getName() != null) return p.getName();
        }
        BarProductDO p = productMapper.selectById(productId);
        return p != null && p.getName() != null ? p.getName() : ("商品#" + productId);
    }

    private TableRuleVO toVO(BarTableRuleDO r) {
        TableRuleVO vo = new TableRuleVO();
        vo.setTableId(r.getTableId());
        vo.setVisibleMode(r.getVisibleMode() == null ? BarTableRuleDO.VISIBLE_ALL : r.getVisibleMode());
        vo.setVisibleProductIds(r.parseVisibleProductIds());
        vo.setMandatoryItems(r.parseMandatoryItems());
        vo.setQtyLimits(r.parseQtyLimits());
        return vo;
    }

}
